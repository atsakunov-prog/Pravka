package ru.zf.slushalka.ui

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.data.BookState
import ru.zf.slushalka.data.PositionSync
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.library.Durations
import ru.zf.slushalka.library.LibraryScanner
import ru.zf.slushalka.library.OneShelf
import ru.zf.slushalka.library.documentUri
import ru.zf.slushalka.player.AudioChunk
import ru.zf.slushalka.text.Alignment
import ru.zf.slushalka.text.Anchor
import ru.zf.slushalka.text.BookText
import ru.zf.slushalka.text.Locator

/**
 * Состояние приложения между экранами: библиотека, открытая книга, её текст и
 * карта «аудио - текст». Экраны из этого только читают.
 */
class AppState(private val app: SlushalkaApp) {

    val settings = app.settings
    val prefs: StateFlow<Settings.Prefs> = settings.flow

    /**
     * Книги с телефона по одной на ключ: узнанные сервером - под его ключом,
     * с его названием, автором, серией и обложкой ([OneShelf]); остальные -
     * как их нашёл сканер.
     */
    private val _books = MutableStateFlow<List<Book>>(emptyList())
    val books: StateFlow<List<Book>> = _books

    /** Книги прочитаны с диска (или их нет): виджету и «Продолжить» есть из чего выбирать. */
    private val _booksLoaded = MutableStateFlow(false)
    val booksLoaded: StateFlow<Boolean> = _booksLoaded

    /**
     * Книги телефона, как их нашёл сканер: ключ - путь папки. На диске лежат
     * они (`library.json`), а полка - их же под ключами сервера.
     */
    @Volatile
    private var raw: List<Book> = emptyList()

    @Volatile
    private var adopted = OneShelf.Adopted(emptyList(), emptyList(), emptyMap())

    /** Последняя пересборка полки: главные копии, лишние, ключи телефона → ключи книг. */
    fun adopted(): OneShelf.Adopted = adopted

    /** Все свои папки книг - главные и лишние копии: это и уходит в полку для сверки. */
    fun phoneCopies(): List<Book> = adopted.books.filter { it.onPhone } + adopted.extras

    /** Непустое - значит внизу экрана висит полоска «чем занят». */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    private val _current = MutableStateFlow<Book?>(null)
    val current: StateFlow<Book?> = _current

    private val _text = MutableStateFlow<BookText?>(null)
    val text: StateFlow<BookText?> = _text

    /**
     * Как идёт текст открытой книги, пока его нет: качается (с долей), разбирается или не
     * вышел - с причиной ([failed]). Читалка без текста показывает это вместо пустого экрана:
     * 06.12.2026 у сына книга не докачалась, и читалка молча стояла «текста нет или он ещё
     * разбирается», а повторное «Читать» ничего не перезапускало.
     */
    data class TextLoad(val bookId: String, val line: String, val failed: Boolean = false)

    private val _textLoad = MutableStateFlow<TextLoad?>(null)
    val textLoad: StateFlow<TextLoad?> = _textLoad
    private var textJob: kotlinx.coroutines.Job? = null

    private val _alignment = MutableStateFlow<Alignment?>(null)
    val alignment: StateFlow<Alignment?> = _alignment


    /**
     * Место книги приехало с другого своего устройства и заметно отличается от
     * здешнего. Не спрашиваем, как раньше («продолжить там?» - и не тот ответ
     * сбивал место), а берём самое свежее и говорим об этом строкой с «Вернуть».
     */
    data class Moved(
        val bookId: String,
        val title: String,
        val device: String,
        /** Что поменялось: место в записи, место чтения. */
        val listen: Boolean,
        val read: Boolean,
        val now: BookState,
        /** Как было здесь - для «Вернуть». */
        val before: BookState,
    )

    private val _moved = MutableStateFlow<Moved?>(null)
    val moved: StateFlow<Moved?> = _moved

    /**
     * Место из читалки в вебе «Книг» новее здешнего и далеко от него ([ru.zf.slushalka.data.WebPlace]). Его не
     * берём молча, как место своего устройства, а спрашиваем строкой «продолжить?»: в вебе книгу открывают
     * «чуть посмотреть», и молча перескочить туда - сбить место.
     */
    data class WebOffer(val bookId: String, val title: String, val char: Int, val textChars: Int, val at: Long)

    private val _webOffer = MutableStateFlow<WebOffer?>(null)
    val webOffer: StateFlow<WebOffer?> = _webOffer

    /** На какое место веба по книге уже ответили (время места): второй раз про него не спрашиваем. */
    private val webSeen by lazy { app.getSharedPreferences("web-place", android.content.Context.MODE_PRIVATE) }

    /**
     * Место чтения открытой книги приехало с другого устройства, пока читалка
     * открыта: она переходит туда. Иначе следующая же страница записала бы
     * здешнюю со свежим временем - и приехавшее место пропало бы.
     */
    private val _readJump = MutableStateFlow<Int?>(null)
    val readJump: StateFlow<Int?> = _readJump

    fun takeReadJump() {
        _readJump.value = null
    }

    /** Открыть читалку на этом знаке - заметка из карточки книги ведёт к своему месту. */
    fun jumpTo(char: Int) {
        _readJump.value = char
    }

    // ------------------------------------------------ удалить из библиотеки

    /**
     * Книги, удалённые из библиотеки с этого телефона (16.11.2026): ключ
     * папки - когда заказали. Сервер уносит папку в корзину в своём проходе
     * (раз в 20 секунд), а полка прячет книгу сразу. Пропала из оглавления -
     * сервер сделал своё, запись больше не нужна; висит дольше трёх суток -
     * сервер её так и не взял, книга возвращается на полку, чтобы это было видно.
     */
    private val removedFile by lazy { java.io.File(app.filesDir, "removed.json") }
    private val _removed by lazy {
        MutableStateFlow(
            ru.zf.slushalka.data.Store.readOrQuarantine(removedFile) { t ->
                val o = org.json.JSONObject(t)
                o.keys().asSequence().associateWith { o.optLong(it) }
            } ?: emptyMap(),
        )
    }

    private fun saveRemoved(map: Map<String, Long>) {
        _removed.value = map
        val o = org.json.JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        val text = o.toString()
        ru.zf.slushalka.data.Store.post { ru.zf.slushalka.data.Store.writeAtomic(removedFile, text) }
    }

    /**
     * Удалить книгу из библиотеки на сервере: заказ файлом в её папке, как у
     * разбора и озвучки, - сервер переносит папку в `_Исходники\Удалённые`,
     * не стирает. [alsoPhone] - и копию на этом телефоне: иначе книга так и
     * осталась бы на полке «только на телефоне».
     */
    fun removeFromLibrary(book: Book, local: Book?, alsoPhone: Boolean) {
        val index = app.server.index.value
        val sb = index?.byFolder(book.folderName)
        if (index == null || sb == null) {
            _notice.value = "Этой книги нет в библиотеке на сервере"
            return
        }
        app.scope.launch {
            val p = prefs.value
            val body = org.json.JSONObject()
                .put("by", p.profile)
                .put("device", p.device)
                .put("at", System.currentTimeMillis())
                .put("title", book.title)
                .toString()
            val ok = withContext(Dispatchers.IO) {
                app.cloud.putTextAtomic("${index.dirOf(sb)}/$REMOVE_ORDER", body).isSuccess
            }
            if (!ok) {
                _notice.value = "Не вышло: библиотека не ответила - попробуй, когда будет связь"
                return@launch
            }
            saveRemoved(_removed.value + (ru.zf.slushalka.data.ServerLibrary.folderKey(sb.folder) to System.currentTimeMillis()))
            if (_current.value?.id == book.id && local?.onPhone != true) {
                if (app.player.isOpen(book.id)) app.player.close()
                _current.value = null
                _text.value = null
                _alignment.value = null
            }
            rebuildServerBooks()
            readopt()
            if (alsoPhone && local?.onPhone == true) deleteFromPhone(local)
            _notice.value = "«${book.title}» удалена из библиотеки"
        }
    }

    /** Что из удалённого ещё не ушло с сервера: полка это прячет. */
    private fun pendingRemovals(index: ru.zf.slushalka.data.ServerLibrary.Index?): Set<String> {
        val now = System.currentTimeMillis()
        val all = _removed.value
        if (all.isEmpty()) return emptySet()
        val present = index?.books?.mapTo(HashSet()) { ru.zf.slushalka.data.ServerLibrary.folderKey(it.folder) }
        val keep = all.filter { (k, at) -> now - at < 3 * 24 * 3600_000L && (present == null || k in present) }
        if (keep.size != all.size && index != null) saveRemoved(keep)
        return keep.keys
    }

    /** Читалка на экране: только ей и прыгать на приехавшее место. */
    @Volatile
    private var readerVisible = false

    fun readerOpened() {
        readerVisible = true
    }

    private val _recapOffer = MutableStateFlow(false)
    val recapOffer: StateFlow<Boolean> = _recapOffer

    private val _positionsRev = MutableStateFlow(0)
    /** Дёргается при каждой записи позиции: карточки библиотеки перерисовываются. */
    val positionsRev: StateFlow<Int> = _positionsRev

    /**
     * Книги библиотеки на сервере - в виде книг полки, с ключом, который у
     * них будет после скачивания. Пусто - облака нет или это не домашняя
     * библиотека (нет `index.json`).
     */
    private val _serverBooks = MutableStateFlow<List<Book>>(emptyList())
    val serverBooks: StateFlow<List<Book>> = _serverBooks

    /** Короткая строка внизу экрана о том, что сделалось: «удалено», «не вышло». */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    fun dismissNotice() {
        _notice.value = null
    }

    /** Сказать строкой внизу экрана: «нет связи с библиотекой». */
    fun say(text: String) {
        _notice.value = text
    }

    /**
     * Запуск - из конца `SlushalkaApp.onCreate`, когда всё хозяйство заведено:
     * пересборка полки зовёт сверку, а та смотрит сюда же.
     */
    fun start() {
        // Читалка, жившая подменой вида (до 16.11.2026), один раз записывает
        // то, что показывала: после обновления на экране ничего не меняется.
        app.scope.launch { runCatching { settings.migrateDevicePreset() } }
        app.scope.launch {
            // Первое значение из DataStore приезжает асинхронно: спросить
            // раньше - получить заводскую пустоту и решить, что книг нет.
            val p = settings.flow.first { it.loaded }
            if (p.libraryUri.isNotBlank()) {
                raw = app.library.books(p.libraryUris)
                readopt()
                _booksLoaded.value = true
                if (raw.isEmpty()) rescan() else {
                    syncPull()
                    // Полка из прежней версии - без серий: дочитать их в фоне.
                    fillSeries()
                }
                // Полка для сверки - при каждом запуске; ответ на прежнюю - сразу.
                app.shelf.changed()
                launch { app.shelf.readAnswer() }
            } else {
                _booksLoaded.value = true
            }
        }
        // Оглавление сервера пришло или сменилось, сверка узнала папку - полка
        // пересобирается: книги сервера и свои под их ключами.
        app.scope.launch {
            kotlinx.coroutines.flow.combine(app.server.index, app.shelf.aliases) { i, a -> i to a }.collect {
                rebuildServerBooks()
                readopt()
            }
        }
        app.shelf.watchNetwork()
        watchAwards()
    }

    /**
     * Свои книги - под ключи сервера ([OneShelf.adopt]): по псевдонимам
     * сверки, по имени папки, по прежнему имени в оглавлении. Открытая
     * книга, сменившая ключ, остаётся открытой со старым - она переедет при
     * следующем открытии; данные переезжают уборкой сверки.
     */
    private fun readopt() {
        val index = app.server.index.value
        val root = rootName?.second ?: mainRootFromBooks()
        val a = OneShelf.adopt(raw, index, root, app.shelf.aliases.value)
        adopted = a
        _books.value = a.books
        noteAdded()
        app.shelf.tidy()
    }

    /**
     * Новые книги полки - в [ru.zf.slushalka.data.AddedStore]: книга сервера с
     * его `modified` на этот день, своя без сервера - «сейчас». Пока облако
     * есть, а оглавления ещё нет, свои книги ждут: иначе копия книги сервера
     * получила бы «сейчас» и встала бы наверх «добавленных».
     */
    private fun noteAdded() {
        val index = app.server.index.value
        if (index == null && prefs.value.cloudReady) return
        val now = System.currentTimeMillis()
        val guesses = HashMap<String, Long>()
        fun guess(b: Book) = index?.byFolder(b.folderName)?.modified?.takeIf { it > 0 }?.times(1000) ?: now
        for (b in _serverBooks.value) guesses[b.id] = guess(b)
        for (b in _books.value) guesses.getOrPut(b.id) { guess(b) }
        app.added.note(guesses)
    }

    /** Имя главной папки - из ключей её же книг, без запроса к SAF. */
    private fun mainRootFromBooks(): String? {
        val main = treeUri()?.toString() ?: return null
        return raw.firstOrNull { it.tree == main }?.phoneKey?.substringBefore('/')
    }

    /**
     * Ключ книги для чужого файла: места, вопросы и пометки другого своего
     * устройства могут лежать под старым именем папки - здесь они под ключом
     * сервера.
     */
    fun canonicalOf(id: String): String = OneShelf.canonical(
        id, adopted.keyOf, app.server.index.value, rootName?.second ?: mainRootFromBooks(), app.shelf.aliases.value,
    )

    /** Книга в работе: открыта, играет или читается вслух - её папку и ключ не трогаем. */
    fun isBusy(key: String): Boolean =
        _current.value?.id == key || app.player.state.value.bookId == key ||
            (app.readAloud.state.value.active && app.readAloud.state.value.bookId == key)

    /** Данные книг переехали на ключи сервера: полка перерисуется, места уедут на сервер. */
    fun dataMoved() {
        bump()
        schedulePush(app.positions.lastBook().orEmpty(), 0)
    }

    /** Имя главной папки и для какого дерева оно узнано: папку могут сменить. */
    private var rootName: Pair<String, String>? = null

    private suspend fun rootName(): String? {
        val tree = treeUri() ?: return null
        rootName?.takeIf { it.first == tree.toString() }?.let { return it.second }
        val name = withContext(Dispatchers.IO) { LibraryScanner(app).rootName(tree) } ?: return null
        rootName = tree.toString() to name
        return name
    }

    private suspend fun rebuildServerBooks() {
        val index = app.server.index.value
        val root = if (index != null) rootName() else null
        val tree = treeUri()?.toString().orEmpty()
        // Удалённые с этого телефона прячутся сразу, не дожидаясь сервера.
        val gone = pendingRemovals(index)
        _serverBooks.value = if (index == null || root == null) emptyList()
        else withContext(Dispatchers.Default) {
            index.books
                .filter { ru.zf.slushalka.data.ServerLibrary.folderKey(it.folder) !in gone }
                .map { ru.zf.slushalka.data.ServerLibrary.toBook(index, it, root, tree) }
        }
    }

    /** Книга по ключу: сперва с полки, потом с сервера - последняя могла быть оттуда. */
    fun bookById(id: String?): Book? {
        if (id == null) return null
        fun find(k: String) = _books.value.firstOrNull { it.id == k } ?: _serverBooks.value.firstOrNull { it.id == k }
        return find(id) ?: canonicalOf(id).takeIf { it != id }?.let(::find)
    }

    /**
     * Книга по имени папки в `Книги/` - для ссылки «Открыть в Слушалке» из веба ([ru.zf.slushalka.DeepLink]):
     * ключ сервера (по имени и по прежним именам - `canonicalOf`), а без оглавления сервера - своя папка с тем
     * же именем (без регистра, как `folderKey`). null - такой книги нет ни на полке, ни на сервере.
     */
    fun bookByFolder(folder: String): Book? {
        bookById(canonicalOf(folder))?.let { return it }
        val k = ru.zf.slushalka.data.ServerLibrary.folderKey(folder)
        fun same(b: Book) = ru.zf.slushalka.data.ServerLibrary.folderKey(b.folderName) == k ||
            ru.zf.slushalka.data.ServerLibrary.folderKey(b.phoneFolder) == k
        return _books.value.firstOrNull(::same) ?: _serverBooks.value.firstOrNull(::same)
    }

    /** Главная папка библиотеки: сюда качает каталог и здесь лежит `_Слушалка`. */
    fun treeUri(): Uri? = prefs.value.libraryUri.takeIf { it.isNotBlank() }?.let(Uri::parse)

    /** Дерево, в котором лежит книга: папок несколько, и файлы книги ищутся в своей. */
    fun treeOf(book: Book): Uri? = book.treeUri ?: treeUri()

    // ------------------------------------------------------------ библиотека

    fun onTreePicked(uri: Uri) {
        keepPermission(uri)
        app.scope.launch {
            settings.setLibraryUri(uri.toString())
            rescan()
        }
    }

    /** Ещё одна папка с книгами - к главной, а не вместо неё. */
    fun onExtraTreePicked(uri: Uri) {
        keepPermission(uri)
        app.scope.launch {
            settings.addLibraryExtra(uri.toString())
            rescan()
        }
    }

    fun removeExtraTree(uri: String) {
        app.scope.launch {
            settings.removeLibraryExtra(uri)
            rescan()
        }
    }

    private fun keepPermission(uri: Uri) {
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    fun rescan() {
        app.scope.launch { rescanNow() }
    }

    /** То же, но дождаться: каталог после скачивания хочет знать, появилась ли книга. */
    /** [quiet] - после фоновой закачки серии: без строки «Читаю папку…» поверх читалки. */
    suspend fun rescanNow(quiet: Boolean = false) {
        val tree = treeUri() ?: return
        val trees = prefs.value.libraryUris
        if (!quiet) _busy.value = "Читаю папку…"
        val known = raw.associateBy { it.phoneKey }
        // Переименованная папка - книга под новым путём: её длительности ищутся по прежнему.
        val knownFiles = raw.flatMap { it.files }.filter { it.durationMs > 0 }.associateBy { it.relPath to it.size }
        val before = shelfSignature(raw)
        val found = withContext(Dispatchers.IO) {
            val scanner = LibraryScanner(app)
            // Ключ книги - путь от имени папки; две папки с одним именем и одной
            // книгой внутри дали бы двойника, а полка на двойных ключах падает.
            trees.flatMap { scanner.scan(Uri.parse(it)) }.distinctBy { it.id }
        }
        // Уже измеренные длительности переносим: мерить заново долго и незачем.
        val merged = found.map { b ->
            val old = known[b.id]
            if (old == null) {
                return@map b.copy(files = b.files.map { f ->
                    val prev = knownFiles[f.relPath to f.size]
                    if (f.durationMs <= 0 && prev != null && !f.isRemote) f.copy(durationMs = prev.durationMs) else f
                })
            }
            val byDoc = old.files.associateBy { it.key }
            b.copy(
                files = b.files.map { f ->
                    val prev = byDoc[f.key] ?: knownFiles[f.relPath to f.size]
                    if (f.durationMs <= 0 && prev != null && prev.size == f.size) f.copy(durationMs = prev.durationMs) else f
                },
                title = b.title.ifBlank { old.title },
                author = b.author.ifBlank { old.author },
                // Серия читалась из того же файла текста - второй раз незачем.
                series = if (b.textDocId == old.textDocId) old.series else null,
                seriesNum = if (b.textDocId == old.textDocId) old.seriesNum else null,
                authorKey = if (b.textDocId == old.textDocId) old.authorKey else null,
            )
        }
        app.library.replace(tree.toString(), merged)
        raw = merged
        // Имя главной папки узнаётся заново: её могли сменить, а книги сервера
        // получают ключ от него.
        rootName = null
        rootName()
        readopt()
        if (!quiet) _busy.value = null
        // Полка поменялась - сверка узнает об этом (не чаще раза в десять минут).
        if (shelfSignature(merged) != before) app.shelf.changed()
        // Открытая книга сменилась на полке - докачала звук, взята текстом.
        // Плеер на паузе переезжает на новые файлы сам: иначе книга, уже
        // лежащая на телефоне, так и играла бы с сервера до перезапуска.
        val cur = _current.value
        val fresh = cur?.let { c -> _books.value.firstOrNull { it.id == c.id } }
        if (cur != null && fresh != null && fresh != cur) {
            _current.value = fresh
            if (cur.streams && !fresh.streams && app.player.isOpen(fresh.id) && !app.player.state.value.playing) {
                treeOf(fresh)?.let { app.player.open(it, fresh) }
            }
        }
        rebuildServerBooks()
        syncPull()
        fillSeries()
    }

    /** Что на полке по папкам: поменялось - полка уходит на сверку. */
    private fun shelfSignature(list: List<Book>): Set<String> =
        list.mapTo(HashSet()) { "${it.phoneKey}|${it.files.size}|${it.files.sumOf { f -> f.size }}|${it.textName}" }

    private var seriesJob: kotlinx.coroutines.Job? = null

    /**
     * Серии и фамилии авторов книг полки - из головы файла текста, по одному
     * разу на книгу: прочитанное переносится через перечитывание папки, а
     * «нет» помнится пустой строкой. Пачками, чтобы полка показывала их по
     * мере того, как они находятся, а не после всех ста книг.
     */
    private fun fillSeries() {
        if (seriesJob?.isActive == true) return
        seriesJob = app.scope.launch {
            while (true) {
                val todo = raw
                    .filter { it.textDocId != null && (it.series == null || it.authorKey == null) }
                    .take(SERIES_BATCH)
                if (todo.isEmpty()) break
                val found = withContext(Dispatchers.IO) {
                    todo.associate { b ->
                        val tree = treeOf(b)
                        val docId = b.textDocId
                        b.id to if (tree != null && docId != null) {
                            ru.zf.slushalka.text.BookMeta.read(app, documentUri(tree, docId), b.textName.orEmpty())
                        } else null
                    }
                }
                val updated = raw.map { b ->
                    if (b.id in found && (b.series == null || b.authorKey == null)) {
                        val m = found[b.id]
                        b.copy(
                            series = m?.series?.name ?: "",
                            seriesNum = m?.series?.number,
                            authorKey = m?.surname ?: "",
                        )
                    } else b
                }
                raw = updated
                treeUri()?.let { app.library.replace(it.toString(), updated) }
                readopt()
            }
        }
    }

    /**
     * Удалить папку книги с телефона. Книга, которая есть на сервере, с ним и
     * остаётся: место, вопросы и пометки живут в `_Слушалка/` и в приложении,
     * а не в папке книги. Книга только с телефона уходит насовсем - экран
     * предупреждает об этом до того, как спросить.
     */
    fun deleteFromPhone(book: Book) {
        val tree = treeOf(book) ?: return
        if (!book.onPhone) return
        app.scope.launch {
            // Открытая книга играла бы из удалённых файлов: сперва её закрыть.
            if (app.player.isOpen(book.id)) app.player.close()
            if (app.readAloud.state.value.bookId == book.id) app.readAloud.stop()
            if (_current.value?.id == book.id) {
                _current.value = null
                _text.value = null
                _alignment.value = null
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    android.provider.DocumentsContract.deleteDocument(
                        app.contentResolver, documentUri(tree, book.folderDocId),
                    )
                }.getOrDefault(false)
            }
            _notice.value = when {
                !ok -> "Папку книги удалить не вышло"
                // Книга сервера с полки не уходит: пропадает только значок телефона.
                book.remoteDir.isNotBlank() -> "Копия «${book.title}» удалена с телефона - книга осталась в библиотеке"
                else -> "«${book.title}» удалена с телефона"
            }
            rescanNow()
        }
    }

    /**
     * Звук книги, взятой только текстом, - по свежему оглавлению сервера, если
     * оно есть: метка в папке писалась в день скачивания, а сервер мог с тех
     * пор переложить файлы. Без оглавления - как в метке.
     */
    /**
     * Своя копия книги со звуком на сервере - звук оттуда потоком: и у взятой
     * «только текстом» (метка звука), и у копии вовсе без звука, если звук на
     * сервере появился позже - озвучили нейросетью ночью или пришла живая
     * запись. Иначе заказал озвучку из карточки своей книги, а утром она всё
     * так же открывается одной читалкой. Свой звук на телефоне главнее.
     */
    fun withServerAudio(book: Book): Book {
        if (!book.onPhone || (book.hasAudio && !book.streams)) return book
        val index = app.server.index.value ?: return book
        val sb = index.byFolder(book.folderName) ?: return book
        val files = ru.zf.slushalka.data.ServerLibrary.toBook(index, sb, "", "").files
        if (files.isEmpty() || files == book.files) return book
        return book.copy(files = files, remoteDir = index.dirOf(sb))
    }

    /** Длительности нужны раньше звука: без них не посчитать место в книге. */
    private suspend fun ensureDurations(book: Book): Book {
        if (book.durationsReady || !book.hasAudio) return book
        val tree = treeOf(book) ?: return book
        val measured = withContext(Dispatchers.IO) {
            Durations.probe(app, tree, book, remote = { app.streaming.mediaSource(it) }) { done, total ->
                _busy.value = "Меряю длительности: $done из $total"
            }
        }
        _busy.value = null
        // На диске - книга, как её нашёл сканер: под своим путём и со своим
        // названием; длительности - только своим файлам (звук с сервера потоком
        // в папку не пишется).
        val own = raw.firstOrNull { it.phoneKey == measured.phoneKey && measured.onPhone }
        if (own != null && own.files.map { it.key } == measured.files.map { it.key }) {
            val updated = own.copy(files = measured.files)
            raw = raw.map { if (it.phoneKey == own.phoneKey) updated else it }
            app.library.update(updated)
        }
        _books.value = _books.value.map { if (it.id == measured.id) measured else it }
        return measured
    }

    // ----------------------------------------------------------------- книга

    /** Открывает книгу на месте, где остановились. Звук не трогает: пуск - рукой. */
    fun open(book: Book) {
        val tree = treeOf(book) ?: return
        app.scope.launch {
            // Озвучка другой книги вместе с этой - каша: выключаем.
            if (app.readAloud.state.value.active && app.readAloud.state.value.bookId != book.id) {
                app.readAloud.stop()
            }
            // Свежее место - с сервера, но книга его не ждёт: открывается по
            // здешнему сразу, а приехавшее место подхватят плеер на паузе
            // (adopt) и открытая читалка (readJump). Обычно оно уже здесь -
            // приём идёт при открытии приложения.
            syncPull()
            app.positions.touchLast(book.id)
            val ready = ensureDurations(withServerAudio(book))
            _current.value = ready
            _text.value = null
            _alignment.value = null
            if (ready.hasAudio) {
                // Служба поднимается вместе с книгой: она и держит воспроизведение
                // живым, когда экран погаснет, и рисует плеер на локскрине.
                runCatching {
                    app.startService(Intent(app, ru.zf.slushalka.player.PlaybackService::class.java))
                }
                if (!app.player.isOpen(ready.id)) app.player.open(tree, ready)
            } else {
                // Книга без записи: плеер не трогаем, а если в нём играет другая
                // книга - ставим на паузу, как при любом переходе к чтению.
                app.player.pauseForAsking()
            }
            offerRecapIfDue(ready)
            loadText(ready)
            // Книга серии - остальные её книги тихо лягут на устройство (SeriesFetch).
            app.seriesFetch.opened(ready)
            // Открытая книга - теперь последняя: виджет показывает её.
            ru.zf.slushalka.widget.ContinueWidget.refresh(app)
        }
    }

    private fun loadText(book: Book) {
        val tree = treeOf(book) ?: return
        textJob = app.scope.launch {
            if (!book.hasText) return@launch
            _busy.value = "Разбираю текст книги…"
            _textLoad.value = TextLoad(book.id, "Разбираю текст книги…")
            // Доля - шагом в 5%: электронная бумага перерисовывает каждую цифру вспышкой.
            var step = -1
            val t = app.texts.textFor(tree, book) { pct ->
                _busy.value = "Качаю текст с сервера: $pct%"
                if (pct / 5 != step) {
                    step = pct / 5
                    _textLoad.value = TextLoad(book.id, "Качаю текст с сервера: ${step * 5}%")
                }
            }
            _busy.value = null
            if (_current.value?.id != book.id) return@launch
            _textLoad.value = if (t != null) null else TextLoad(
                book.id,
                app.texts.failureOf(book.id) ?: "Текст книги не открылся",
                failed = true,
            )
            _text.value = t
            // Разбор сервера - когда текст разобран: без текста не сверить, к
            // нему ли он. Заказ ещё считается - движок последит за ним сам.
            if (t != null) {
                app.scope.launch {
                    // Разбор не прочитался (нет сети и копии, другое издание) -
                    // просьба с полки гаснет, а не стреляет при следующем открытии.
                    if (app.razbor.sync(book, t) == null && _razborRequest.value == book.id) {
                        _razborRequest.value = null
                    }
                    app.razbor.checkOrder(book, t)
                }
            }
            // Книге без записи карта «звук ↔ текст» не нужна: без неё читалка
            // открывается на сохранённой странице и ничего не сверяет по звуку.
            if (t != null && book.hasAudio) {
                _alignment.value = Alignment.build(book, t, app.positions.get(book.id).anchors)
                loadMarkup(book, t)
                // Читали позже, чем слушали (здесь или на другом устройстве), -
                // запись встаёт к странице: пуск звука продолжит с прочитанного.
                followLaterReading(book)
                // Текст разобран - теперь шторке есть что показать вместо обложки.
                app.player.refreshArtwork(force = true)
            }
        }
    }

    private fun offerRecapIfDue(book: Book) {
        val s = app.positions.get(book.id)
        val hours = prefs.value.recapAfterHours
        // Есть что напоминать: послушали хоть пять минут или прочли хоть три
        // страницы. Книгу без записи раньше не спрашивали вовсе - у неё
        // секунд записи нет, есть только страницы.
        val progressed = s.absMs > 5 * 60_000 || s.readChar > 3 * Settings.PAGE_CHARS
        _recapOffer.value = progressed &&
            s.updatedAt > 0 &&
            System.currentTimeMillis() - s.updatedAt > hours * 3600_000L &&
            book.hasText
    }

    /**
     * Текст открытой книги не поднялся (обрыв сети) - открыть её снова значит попробовать
     * ещё раз. Пока текст качается или уже есть - ничего не делает.
     */
    fun retryText() {
        val book = _current.value ?: return
        if (_text.value != null || textJob?.isActive == true) return
        loadText(book)
    }

    /** Разобрать книгу заново - когда с картинками или главами что-то не так. */
    fun reparseText() {
        val book = _current.value ?: return
        app.texts.forget(book.id)
        _text.value = null
        _alignment.value = null
        artKey = null
        loadText(book)
    }

    fun parseReport(): ru.zf.slushalka.text.ParseReport? =
        _current.value?.let { app.texts.reportFor(it.id) }

    /**
     * Картинка этого места книги - для шторки и экрана блокировки. Считается
     * ровно так же, как на экране плеера: одна книга, одна картинка, где бы на
     * неё ни смотрели.
     */
    fun pictureUriAt(bookId: String, absMs: Long): Uri? {
        val book = _current.value?.takeIf { it.id == bookId } ?: return null
        val align = _alignment.value ?: return null
        val text = _text.value ?: return null
        val picture = text.pictureAt(align.charAt(absMs))?.takeIf { it.file.isNotBlank() } ?: return null
        // Спрашивают раз в три секунды из тика плеера, а картинка держится
        // несколько страниц: ходить на диск каждый раз незачем. Ключ с номером
        // книги обязателен - имена картинок внутри fb2 сплошь «0.jpg», и на
        // одном имени соседняя книга получила бы чужую иллюстрацию.
        val key = book.id + "/" + picture.file
        if (key == artKey) return artUri
        val file = app.texts.pictureFile(book.id, picture.file)
        artKey = key
        artUri = if (file.exists()) Uri.fromFile(file) else null
        return artUri
    }

    private var artKey: String? = null
    private var artUri: Uri? = null

    fun picturesOnDisk(): Int = _current.value?.let { app.texts.allPictures(it.id).size } ?: 0

    fun dismissRecap() {
        _recapOffer.value = false
    }

    // Пересказ, заказанный с полки: книга открывается, и экран, на который
    // она попала, - плеер или читалка - сам показывает «Напомнить».
    private val _recapRequest = MutableStateFlow<String?>(null)
    val recapRequest: StateFlow<String?> = _recapRequest

    fun requestRecap(bookId: String) {
        _recapRequest.value = bookId
    }

    /** Заказ этой книги взят - второй экран его уже не покажет. */
    fun takeRecapRequest(bookId: String): Boolean {
        if (_recapRequest.value != bookId) return false
        _recapRequest.value = null
        _recapOffer.value = false
        return true
    }

    // Разбор, открытый с полки: книга открывается, и экран, на который она
    // попала, показывает лист «Разбор», как только разбор прочитан.
    private val _razborRequest = MutableStateFlow<String?>(null)
    val razborRequest: StateFlow<String?> = _razborRequest

    fun requestRazbor(bookId: String) {
        _razborRequest.value = bookId
    }

    fun takeRazborRequest(bookId: String): Boolean {
        if (_razborRequest.value != bookId) return false
        _razborRequest.value = null
        return true
    }

    // Книга по имени папки изнутри приложения - «Что читать дальше» в разборе (17.10.2026): её открывает
    // MainActivity тем же путём, что ссылку из веба «Книг» (folderAsked), с ожиданием полки и строкой «нет такой».
    private val _folderRequest = MutableStateFlow<String?>(null)
    val folderRequest: StateFlow<String?> = _folderRequest

    fun requestFolder(folder: String?) {
        _folderRequest.value = folder
    }

    fun closeBook() {
        app.player.saveNow()
        _current.value = null
        bump()
    }

    /** Отметка «я тут»: с неё карта аудио-текст становится точной. */
    fun addAnchor(audioMs: Long, charOffset: Int) {
        val book = _current.value ?: return
        val text = _text.value ?: return
        val anchors = (app.positions.get(book.id).anchors + Anchor(audioMs, charOffset, manual = true))
            .distinctBy { it.audioMs / 1000 }
            .sortedBy { it.audioMs }
        app.positions.setAnchors(book.id, anchors)
        _alignment.value = Alignment.build(book, text, anchors)
        bump()
        // Отметка тут же уезжает в файл рядом с книгой - другим устройствам
        // не придётся выяснять то же самое заново.
        if (markupJob?.isActive != true) app.scope.launch { saveMarkup() }
    }

    fun dropAnchors() {
        val book = _current.value ?: return
        val text = _text.value ?: return
        cancelMarkup()
        app.positions.setAnchors(book.id, emptyList())
        _alignment.value = Alignment.build(book, text, emptyList())
        _markupProgress.value = null
        bump()
        // Вместе с отметками уходит и файл разметки: иначе та же карта
        // вернулась бы при следующем открытии книги.
        app.scope.launch { app.markup.delete(book) }
    }

    fun bump() {
        _positionsRev.value = _positionsRev.value + 1
    }

    fun stateOf(bookId: String): BookState = app.positions.get(bookId)

    /** «Прочитано» рукой - и снять (29.11.2026). Едет на другие устройства с местами. */
    fun setFinished(bookId: String, on: Boolean) {
        app.positions.setFinished(bookId, on)
        bump()
        schedulePush(bookId)
        checkAwardsSoon()
    }

    /** «Отложить» (true) и «Вернуть в читаю» (false). */
    fun setShelved(bookId: String, on: Boolean) {
        app.positions.setShelved(bookId, on)
        bump()
        schedulePush(bookId)
    }

    /**
     * «Вернуть в «Читаю сейчас»» (06.12.2026): снять «отложено» и тронуть
     * книгу - «Читаю» берёт и открытое в эти двое суток. Не почитал за них -
     * уйдёт снова: место в «Читаю» держит время чтения, а не кнопка.
     */
    fun returnToNow(bookId: String) = setShelved(bookId, false)

    /**
     * «Читаю детям» (05.12.2026) - и снять: дальше всё чтение книги идёт в
     * детскую статистику. [retag] - перенести туда и то, что уже прочитано
     * (свои подходы этого устройства).
     */
    fun setKids(bookId: String, on: Boolean, retag: Boolean = false) {
        app.positions.setKids(bookId, on, move = if (retag) 1 else 2)
        if (retag) app.journal.retag(bookId, on)
        bump()
        schedulePush(bookId)
        checkAwardsSoon()
    }

    // ------------------------------------------------------------- награды

    /** Награды человека: свои и детские, и дочитанные книги, из которых они считаны. */
    data class AwardsNow(
        val own: List<ru.zf.slushalka.stats.Awards.Award>,
        val kids: List<ru.zf.slushalka.stats.Awards.Award>,
        val finished: List<ru.zf.slushalka.stats.Awards.Finished>,
    )

    private val _awards = MutableStateFlow<AwardsNow?>(null)
    val awards: StateFlow<AwardsNow?> = _awards

    /** Новые ступени к поздравлению - плашкой сверху, по одной. */
    private val _awardQueue = MutableStateFlow<List<ru.zf.slushalka.stats.Awards.Award>>(emptyList())
    val awardQueue: StateFlow<List<ru.zf.slushalka.stats.Awards.Award>> = _awardQueue

    private val awardPoke = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** Пересчитать награды сейчас, а не на следующем круге: дочитал, отметил «прочитано». */
    fun checkAwardsSoon() {
        awardPoke.trySend(Unit)
    }

    /**
     * Дочитанные книги: на 90% (звуком или глазами) или отмечены рукой
     * (05.12.2026, владелец). Когда - конец последнего подхода к книге, а
     * если журнал её не видел - время места.
     */
    fun finishedBooks(sessions: List<ru.zf.slushalka.stats.Session>): List<ru.zf.slushalka.stats.Awards.Finished> {
        val lastAt = HashMap<String, Long>()
        sessions.forEach { s -> if (s.endAt > (lastAt[s.bookId] ?: 0L)) lastAt[s.bookId] = s.endAt }
        val out = LinkedHashMap<String, ru.zf.slushalka.stats.Awards.Finished>()
        app.positions.all().forEach { (id, st) ->
            val book = bookById(id)
            val audio = if (book != null && book.hasAudio && book.totalMs > 0) st.absMs.toDouble() / book.totalMs else 0.0
            val share = maxOf(audio, st.readShare.toDouble())
            if (!st.finished && share < ru.zf.slushalka.stats.Awards.FINISHED_SHARE) return@forEach
            // Копии одной книги под разными ключами - одна книга.
            val key = canonicalOf(id)
            if (key in out) return@forEach
            out[key] = ru.zf.slushalka.stats.Awards.Finished(
                bookId = key,
                at = lastAt[id] ?: lastAt[key] ?: st.updatedAt,
                chars = st.textChars.toLong(),
                audioMs = book?.totalMs ?: 0L,
                kids = st.kids,
            )
        }
        return out.values.toList()
    }

    /**
     * Награды пересчитываются из журнала, когда он сдвинулся: раз в полминуты
     * проверка (дёшево - число событий журнала и мест) и сразу по просьбе.
     * Полка должна успеть подняться: без длины записи дослушанная книга
     * выглядела бы недослушанной.
     */
    private fun watchAwards() {
        app.scope.launch {
            _booksLoaded.first { it }
            var last = Long.MIN_VALUE
            while (true) {
                val mark = app.journal.touchRev * 1_000_003L + app.journal.rev.value * 997L + _positionsRev.value
                if (mark != last) {
                    last = mark
                    runCatching { reconcileKids() }
                    runCatching { recomputeAwards() }
                }
                kotlinx.coroutines.withTimeoutOrNull(30_000L) { awardPoke.receive() }
            }
        }
    }

    /**
     * Отметка «Читаю детям» с другого устройства - и его выбор, что делать с
     * прошлым (06.12.2026). Перенос подходов в детскую делался только там, где
     * нажали: книгу отметили на телефоне, а вечера, читанные детям с планшета,
     * так и остались своим чтением планшета - и тянули свой темп вниз. Теперь
     * каждое устройство само переносит свои подходы так же. Для отметок,
     * поставленных до 06.12.2026, выбор не записан: если прошлые подходы
     * других устройств уже с отметкой - там перенесли, переносим и здесь.
     * Повторный проход ничего не меняет: переносятся только несовпадающие.
     */
    private suspend fun reconcileKids() = withContext(Dispatchers.Default) {
        val marked = app.positions.all().values.filter { it.kidsAt > 0 }
        if (marked.isEmpty()) return@withContext
        val others = app.journal.othersAll()
        for (st in marked) {
            val moved = when (st.kidsMove) {
                1 -> true
                2 -> false
                else -> others.any { it.bookId == st.bookId && it.startAt < st.kidsAt && it.kids == st.kids }
            }
            app.journal.retag(st.bookId, st.kids, since = if (moved) 0L else st.kidsAt)
        }
    }

    private suspend fun recomputeAwards() = withContext(Dispatchers.Default) {
        val all = app.journal.everywhere()
        val finished = finishedBooks(all)
        val own = ru.zf.slushalka.stats.Awards.compute(all.filter { !it.kids }, finished.filter { !it.kids }, kids = false)
        val kids = ru.zf.slushalka.stats.Awards.compute(all.filter { it.kids }, finished.filter { it.kids }, kids = true)
        _awards.value = AwardsNow(own, kids, finished)
        val who = app.settings.flow.value.profile
        val fresh = app.awardsSeen.fresh(who, own + kids)
        if (fresh.isNotEmpty()) {
            val queued = _awardQueue.value
            _awardQueue.value = queued.filterNot { q -> fresh.any { it.family.id == q.family.id } } + fresh
        }
    }

    /** Плашку закрыли («Ура» или «Закрыть») - эту ступень больше не показывать. */
    fun awardShown(award: ru.zf.slushalka.stats.Awards.Award) {
        app.awardsSeen.markSeen(app.settings.flow.value.profile, award)
        _awardQueue.value = _awardQueue.value.filterNot { it.family.id == award.family.id }
    }

    /** Попросить читалку начать озвучку с места чтения, как только текст книги поднимется. */
    private val _voiceRequest = MutableStateFlow<String?>(null)
    val voiceRequest: StateFlow<String?> = _voiceRequest

    fun requestVoice(bookId: String) {
        _voiceRequest.value = bookId
    }

    fun takeVoiceRequest(bookId: String): Boolean {
        if (_voiceRequest.value != bookId) return false
        _voiceRequest.value = null
        return true
    }

    // ------------------------------------------------- звук <-> текст

    /** Чем кончилась сверка места по звуку. */
    sealed interface Refine {
        /** Нашли: вот оно, место в тексте. */
        data class Found(val charOffset: Int) : Refine

        /** Рядом выверенная точка карты - слушать нечего, месту и так верим. */
        data object Trusted : Refine

        /** Сверка выключена или недоступна. */
        data object Off : Refine

        /** Распознаватель ничего не разобрал. */
        data object NoSpeech : Refine

        /** Расслышали, но в тексте не нашли. */
        data object NotFound : Refine
    }

    /**
     * Сверка места при переходе «слушаю → читаю».
     *
     * Читалка к этому времени уже открыта на месте по карте. Здесь слушаются
     * последние секунды записи и ищутся в ближайших абзацах - и только
     * найденное показывается человеку как точное. Не нашли - так и говорим,
     * а не делаем вид, будто нашли.
     */
    suspend fun refineReading(): Refine {
        val book = _current.value ?: return Refine.Off
        val text = _text.value ?: return Refine.Off
        val align = _alignment.value ?: return Refine.Off
        val absMs = app.player.state.value.absMs
        if (absMs <= 0) return Refine.Off
        if (align.distanceToAnchor(absMs) < TRUST_MAP_MS) return Refine.Trusted
        if (!prefs.value.refineOnSwitch || !app.recognizer.supported) return Refine.Off
        // Распознаватель один: пока идёт разметка, переход его не отнимает.
        if (markupJob?.isActive == true) return Refine.Off

        val r = probe(book, text, align, absMs)
        val hit = r.charOffset
        return when {
            hit != null -> {
                addAnchor(absMs, hit)
                Refine.Found(hit)
            }
            r.miss == Miss.NOT_FOUND -> Refine.NotFound
            else -> Refine.NoSpeech
        }
    }

    /** Чем кончилась проба - нужно, чтобы понимать, где рвётся, а не гадать. */
    private enum class Miss { OK, NO_AUDIO, NO_SPEECH, NOT_FOUND }

    private class Probe(
        val charOffset: Int?,
        val transcript: String?,
        val decodedMs: Long,
        val miss: Miss,
        /** Время записи, которому соответствует найденное место. */
        val anchorMs: Long = 0,
    )

    /**
     * Одна проба: кусок записи расшифровывается **на телефоне** и ищется в
     * тексте. Ни сети, ни моделей, ни денег - системный распознаватель
     * Андроида плюс обычный поиск по книге.
     *
     * [forward] - взять кусок ПОСЛЕ [atMs], а не перед ним. Так проверяется
     * переход из читалки в звук: перемотали по карте - и слушаем, туда ли
     * попали.
     */
    private suspend fun probe(
        book: Book,
        text: BookText,
        align: Alignment,
        atMs: Long,
        forward: Boolean = false,
        minVotes: Int = Locator.MIN_VOTES,
        staged: Boolean = true,
        radius: Int = Locator.DEFAULT_RADIUS,
    ): Probe {
        val tree = treeOf(book) ?: return Probe(null, null, 0, Miss.NO_AUDIO)
        val (index, inFile) = book.locate(atMs)
        val file = book.files.getOrNull(index) ?: return Probe(null, null, 0, Miss.NO_AUDIO)
        val from: Long
        val span: Long
        if (forward) {
            from = inFile
            span = minOf(CHUNK_MS, (file.durationMs - inFile).coerceAtLeast(0L))
        } else {
            from = (inFile - CHUNK_MS).coerceAtLeast(0L)
            span = (inFile - from).coerceAtMost(CHUNK_MS)
        }
        if (span < 4000) return Probe(null, null, 0, Miss.NO_AUDIO)
        // Место, которому отвечает услышанное, - конец куска.
        val anchorMs = if (forward) atMs + span else atMs

        val pcm = withContext(Dispatchers.IO) {
            // С сервера - через кэш плеера: только что игравшие секунды уже на
            // телефоне, недостающее докачивается куском по Range.
            if (file.isRemote) AudioChunk.decode(app.streaming.mediaSource(file), from, span)
            else AudioChunk.decode(app, documentUri(tree, file.docId), from, span)
        } ?: return Probe(null, null, 0, Miss.NO_AUDIO, anchorMs)

        val transcript = app.recognizer.recognize(pcm)
            ?: return Probe(null, null, pcm.durationMs, Miss.NO_SPEECH, anchorMs)

        val estimate = align.charAt(anchorMs)
        val bounds = boundsFor(align, text, anchorMs)
        val hit = if (staged) {
            Locator.findStaged(text, transcript, estimate, bounds, minVotes)
        } else {
            Locator.find(text, transcript, estimate, radius, minVotes, bounds)
        }
        return Probe(
            charOffset = hit?.charOffset,
            transcript = transcript,
            decodedMs = pcm.durationMs,
            miss = if (hit == null) Miss.NOT_FOUND else Miss.OK,
            anchorMs = anchorMs,
        )
    }

    /**
     * Между двумя выверенными точками карты место лежать не может - дальше них
     * искать незачем. Это и ускоряет поиск, и не даёт уехать в чужую главу.
     */
    private fun boundsFor(align: Alignment, text: BookText, atMs: Long): IntRange {
        val manual = align.anchors.filter { it.manual }
        val lo = manual.lastOrNull { it.audioMs < atMs }?.charOffset ?: 0
        val hi = manual.firstOrNull { it.audioMs > atMs }?.charOffset ?: text.length
        return lo..hi.coerceAtLeast(lo)
    }

    /**
     * Одиночная проба напоказ: сколько звука вынули, что услышали, нашлось ли
     * это в книге. Когда разметка не находит ничего, только это и отвечает на
     * вопрос «а что, собственно, сломалось».
     */
    fun testProbe() {
        val book = _current.value ?: return
        val text = _text.value ?: return
        if (markupJob?.isActive == true) return
        app.scope.launch {
            _markupProgress.value = MarkupProgress(0, 1, 0, true, "Пробую…")
            val align = _alignment.value ?: return@launch
            val at = app.player.state.value.absMs.takeIf { it > 20_000 } ?: (book.totalMs / 3)
            val r = probe(book, text, align, at)
            val note = when (r.miss) {
                Miss.NO_AUDIO -> "Звук не декодировался. Формат файла плеер играет, а декодер " +
                    "не осилил - напиши, какой это формат."
                Miss.NO_SPEECH -> "Звук вынут (${r.decodedMs / 1000} с, 16 кГц), но распознаватель " +
                    "не вернул ни слова. Похоже, офлайн-распознавание русского на телефоне не " +
                    "поставлено: Настройки → Система → Языки → Голосовой ввод → Распознавание речи."
                Miss.NOT_FOUND -> "Услышано: «${r.transcript?.take(120)}». В тексте книги это место " +
                    "не нашлось - либо текст не от этой записи, либо кусок пришёлся на музыку."
                Miss.OK -> "Услышано: «${r.transcript?.take(120)}». Нашлось на странице " +
                    "${text.pageOf(r.charOffset ?: 0)} - всё работает."
            }
            _markupProgress.value = MarkupProgress(1, 1, if (r.miss == Miss.OK) 1 else 0, false, note)
        }
    }

    // --------------------------------------------------------------- разметка

    data class MarkupProgress(
        val done: Int,
        val total: Int,
        val hits: Int,
        val running: Boolean,
        val note: String = "",
    )

    private val _markupProgress = MutableStateFlow<MarkupProgress?>(null)
    val markupProgress: StateFlow<MarkupProgress?> = _markupProgress

    private var markupJob: kotlinx.coroutines.Job? = null

    /** Есть ли у книги готовая разметка (своя или приехавшая из файла). */
    fun isMarkedUp(): Boolean = (_alignment.value?.manualCount ?: 0) >= MARKUP_ENOUGH

    fun cancelMarkup() {
        markupJob?.cancel()
        markupJob = null
    }

    /**
     * Разметка книги: [perHour] проб на каждый час записи, вразнобой внутри
     * часа. Идёт по порядку - каждая следующая проба опирается на уже
     * найденные точки, поэтому окно поиска сужается, а попаданий становится
     * больше.
     *
     * Прерванную разметку можно запустить снова: места, рядом с которыми точка
     * уже есть, пропускаются.
     */
    fun markupBook(perHour: Int = 3) {
        val book = _current.value ?: return
        val text = _text.value ?: return
        if (markupJob?.isActive == true) return
        if (!app.recognizer.supported) {
            _markupProgress.value = MarkupProgress(
                0, 0, 0, false,
                "Распознавание на этом устройстве недоступно - разметку не сделать",
            )
            return
        }
        val hours = (book.totalMs / 3600_000.0).coerceAtLeast(0.5)
        val total = (hours * perHour).toInt().coerceIn(4, 200)
        val rnd = java.util.Random(book.id.hashCode().toLong())

        markupJob = app.scope.launch {
            var done = 0
            var hits = 0
            var noAudio = 0
            var noSpeech = 0
            var notFound = 0
            _markupProgress.value = MarkupProgress(0, total, 0, true)
            try {
                for (i in 0 until total) {
                    val step = book.totalMs.toDouble() / total
                    // Вразнобой внутри своего отрезка: строгая сетка норовит
                    // попадать на стыки файлов, заставки и музыку.
                    val at = (step * (i + 0.2 + rnd.nextDouble() * 0.6))
                        .toLong()
                        .coerceIn(20_000L, (book.totalMs - 20_000L).coerceAtLeast(20_000L))

                    val align = _alignment.value ?: break
                    done++
                    if (align.distanceToAnchor(at) < ALREADY_NEAR_MS) {
                        _markupProgress.value = MarkupProgress(done, total, hits, true)
                        continue
                    }
                    _markupProgress.value = MarkupProgress(done, total, hits, true)

                    val radius = radiusFor(align, at)
                    val r = probe(
                        book, text, align, at,
                        minVotes = MARKUP_MIN_VOTES, staged = false, radius = radius,
                    )
                    when (r.miss) {
                        Miss.NO_AUDIO -> noAudio++
                        Miss.NO_SPEECH -> noSpeech++
                        Miss.NOT_FOUND -> notFound++
                        Miss.OK -> {}
                    }
                    val hit = r.charOffset
                    if (hit != null && monotonic(align, at, hit)) {
                        addAnchor(at, hit)
                        hits++
                        _markupProgress.value = MarkupProgress(done, total, hits, true)
                    }
                    // Если распознаватель молчит с самого начала, дальше молоть
                    // тридцать проб незачем - лучше сказать об этом сразу.
                    if (done >= EARLY_GIVE_UP && hits == 0 && noSpeech + noAudio >= done) break
                }
                val saved = saveMarkup()
                _markupProgress.value = MarkupProgress(
                    done, total, hits, false,
                    when {
                        hits == 0 && noSpeech > noAudio + notFound ->
                            "Распознаватель не вернул ни слова ни на одной пробе. Проверь, что " +
                                "стоит офлайн-распознавание русского: Настройки → Система → " +
                                "Языки → Голосовой ввод → Распознавание речи."
                        hits == 0 && noAudio > 0 ->
                            "Звук не декодировался ($noAudio из $done проб). Напиши, в каком " +
                                "формате файлы книги."
                        hits == 0 ->
                            "Услышанное не нашлось в тексте ни разу. Похоже, текст не от этой " +
                                "записи - другое издание или другая начитка."
                        // Папка книги может оказаться доступной только на чтение -
                        // об этом лучше сказать, чем молча оставить карту здесь.
                        !saved -> "Готово: выверено $hits из $done, но записать карту в папку " +
                            "книги не вышло - она осталась только на этом телефоне"
                        else -> "Готово: выверено $hits из $done, карта лежит рядом с книгой"
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Найденное до отмены - уже польза, его и сохраняем.
                saveMarkup()
                _markupProgress.value = MarkupProgress(done, total, hits, false, "Остановлено")
                throw e
            }
        }
    }

    private fun plural(n: Int): String = when {
        n % 10 == 1 && n % 100 != 11 -> "месту"
        n % 10 in 2..4 && n % 100 !in 12..14 -> "местам"
        else -> "местам"
    }

    /**
     * Окно поиска. Пока точек нет, карта - одна пропорция на всю книгу, и
     * ошибаться она может страниц на тридцать. Когда точка есть с обеих
     * сторон, промахнуться уже почти негде.
     */
    private fun radiusFor(align: Alignment, at: Long): Int {
        val near = align.distanceToAnchor(at)
        return when {
            near < 45 * 60_000L -> 12_000
            align.manualCount > 0 -> 30_000
            else -> 60_000
        }
    }

    /**
     * Время идёт вперёд, текст тоже. Проба, которая просит поставить точку
     * назад относительно соседей, - это промах распознавания, а не открытие.
     */
    private fun monotonic(align: Alignment, at: Long, charOffset: Int): Boolean {
        val manual = align.anchors.filter { it.manual }
        val prev = manual.lastOrNull { it.audioMs < at }
        val next = manual.firstOrNull { it.audioMs > at }
        if (prev != null && charOffset <= prev.charOffset) return false
        if (next != null && charOffset >= next.charOffset) return false
        return true
    }

    fun dismissMarkupNote() {
        if (_markupProgress.value?.running != true) _markupProgress.value = null
    }

    /** Карта уезжает файлом в папку книги - оттуда её возьмут другие устройства. */
    private suspend fun saveMarkup(): Boolean {
        val book = _current.value ?: return false
        val text = _text.value ?: return false
        val anchors = app.positions.get(book.id).anchors.filter { it.manual }
        if (anchors.isEmpty()) return false
        return app.markup.write(book, text, prefs.value.profile.ifBlank { "без имени" }, anchors)
    }

    /** Разметка, приехавшая вместе с книгой: считать заново ничего не надо. */
    private suspend fun loadMarkup(book: Book, text: BookText) {
        val map = app.markup.read(book) ?: return
        if (!map.matches(book, text)) return
        val mine = app.positions.get(book.id).anchors
        // Свои отметки главнее: их ставили руками и здесь.
        val merged = (mine + map.anchors.filter { remote ->
            mine.none { kotlin.math.abs(it.audioMs - remote.audioMs) < 30_000 }
        }).sortedBy { it.audioMs }
        if (merged.size == mine.size) return
        app.positions.setAnchors(book.id, merged)
        _alignment.value = Alignment.build(book, text, merged)
        bump()
    }

    /**
     * Обратный переход: читал глазами - продолжаю слушать отсюда.
     *
     * Перемотка по карте - мгновенная, но карта может ошибаться. Поэтому,
     * если рядом нет выверенной точки, приложение слушает несколько секунд с
     * того места, куда попало, находит их в тексте и **поправляет перемотку** -
     * заодно оставляя на карте новую отметку.
     */
    fun listenFrom(charOffset: Int) {
        val align = _alignment.value ?: return
        val book = _current.value ?: return
        val text = _text.value ?: return
        val first = align.audioAt(charOffset)
        app.player.seekTo(first)

        val trusted = align.distanceToAnchor(first) < TRUST_MAP_MS
        if (trusted || !prefs.value.refineOnSwitch || !app.recognizer.supported ||
            markupJob?.isActive == true
        ) {
            if (!app.player.state.value.playing) app.player.playPause()
            return
        }
        app.scope.launch {
            _busy.value = "Ищу это место в записи…"
            val r = probe(book, text, align, first, forward = true)
            _busy.value = null
            r.charOffset?.let { found ->
                addAnchor(r.anchorMs, found)
                val corrected = (_alignment.value ?: align).audioAt(charOffset)
                // Поправляем, только если промах слышимый.
                if (kotlin.math.abs(corrected - first) > 3_000) app.player.seekTo(corrected)
            }
            if (!app.player.state.value.playing) app.player.playPause()
        }
    }

    /**
     * Место чтения. Пишется не само по себе: место в книге одно, и пока
     * читаешь глазами, запись подтягивается к странице - на диск они ложатся
     * вместе, с каждой перелистнутой страницей. Вернулся к плееру или открыл
     * приложение через день - звук стоит там, где остановились глаза.
     */
    fun saveReadChar(offset: Int, page: Int = offset) {
        val book = _current.value ?: return
        // Сначала место, потом запись к нему: стоит закладка «остановился здесь» -
        // хранилище оставит место на ней, и запись встанет туда же.
        app.positions.setReadChar(book.id, offset, _text.value?.length ?: 0)
        followReading(book, app.positions.get(book.id).readChar.takeIf { it >= 0 } ?: offset)
        // В журнал подходов - страница, а не место: темп считается по страницам.
        noteReading(book, page)
        // На сервер - когда листание успокоилось: каждая страница уезжает через
        // несколько секунд, а не раз в две минуты, как раньше, - второе
        // устройство знает место чтения почти сразу.
        schedulePush(book.id)
    }

    /**
     * Закладка «остановился здесь» (06.12.2026): место чтения встаёт на неё,
     * запись подтягивается, на другие устройства - тем же порядком, что страницы.
     */
    fun setStop(at: Int) {
        val book = _current.value ?: return
        app.positions.setStop(book.id, at, _text.value?.length ?: 0)
        followReading(book, at)
        schedulePush(book.id)
    }

    /** Снять закладку рукой: место остаётся, где было. */
    fun clearStop() {
        val book = _current.value ?: return
        app.positions.clearStop(book.id)
        schedulePush(book.id)
    }

    /** Закладка книги; null - нет. */
    fun stopOf(bookId: String): Int? = app.positions.get(bookId).stopChar.takeIf { it >= 0 }

    private var pushJob: kotlinx.coroutines.Job? = null

    /** Отправить места чуть погодя: подряд идущие страницы уезжают одной отправкой. */
    fun schedulePush(bookId: String, delayMs: Long = PUSH_DEBOUNCE_MS) {
        pushJob?.cancel()
        pushJob = app.scope.launch {
            kotlinx.coroutines.delay(delayMs)
            syncPush(bookId)
        }
    }

    /**
     * Запись - к прочитанному, если читали позже, чем слушали: место чтения
     * приехало с другого устройства или книгу закрыли из читалки, а плеер
     * открылся на месте звука.
     */
    private fun followLaterReading(book: Book) {
        val st = app.positions.get(book.id)
        val align = _alignment.value ?: return
        // Строго позже: равное время - место из версии до 03.10, кто последним, неизвестно.
        if (st.readChar < 0 || st.readAt <= st.listenAt) return
        if (app.player.isOpen(book.id)) app.player.followReading(align.audioAt(st.readChar))
    }

    /**
     * Страница в журнал подходов - но только когда её читают глазами. Пока
     * говорит озвучка, страницы листаются за ней, и абзацы в журнал кладёт она
     * сама; пока идёт запись, читалка идёт за чтецом - это слушание, и его
     * считает плеер. Иначе один и тот же час записался бы дважды.
     */
    private fun noteReading(book: Book, offset: Int) {
        val speech = app.readAloud.state.value
        if (speech.active && speech.bookId == book.id) return
        if (app.player.isOpen(book.id) && app.player.state.value.playing) return
        app.journal.reading(book.id, offset)
    }

    /** Читалку закрыли: чтение глазами остановилось, время до возвращения не в зачёт. */
    fun readerClosed() {
        readerVisible = false
        _readJump.value = null
        val book = _current.value ?: return
        val speech = app.readAloud.state.value
        // Озвучка продолжает и с закрытой читалкой - её подход не трогаем.
        if (speech.active && speech.bookId == book.id) return
        if (app.player.isOpen(book.id) && app.player.state.value.playing) return
        app.journal.stopped()
    }

    /** Запись подтягивается к странице. Стоит ли она, решает плеер: идущий звук главнее. */
    private fun followReading(book: Book, offset: Int) {
        val align = _alignment.value ?: return
        val audioMs = align.audioAt(offset)
        if (app.player.isOpen(book.id)) {
            app.player.followReading(audioMs)
        } else {
            // Плеер этой книги не поднят - пишем прямо в позиции, тем же порядком.
            val (index, inFile) = book.locate(audioMs)
            app.positions.save(
                app.positions.get(book.id).copy(fileIndex = index, posMs = inFile, absMs = audioMs),
            )
        }
    }

    /** Откуда открыть читалку. [fromAudio] - место взято из записи, его стоит сверить. */
    data class ReadStart(val offset: Int, val fromAudio: Boolean)

    /**
     * С какого места открыть читалку: где остановился последним - глазами или
     * ушами. У каждого места своё время, и решает оно, а не догадка «запись
     * ушла от страницы дальше минуты»: читал, потом дослушал главу - читалка
     * открывается после прослушанного; слушал, потом дочитал - на своей
     * странице.
     */
    fun readingStart(): ReadStart {
        val book = _current.value ?: return ReadStart(0, false)
        val st = app.positions.get(book.id)
        val saved = st.readChar
        val align = _alignment.value ?: return ReadStart(saved.coerceAtLeast(0), false)
        val absMs = if (app.player.isOpen(book.id)) app.player.state.value.absMs else st.absMs
        return when {
            // Читалку не открывали - с места звука.
            saved < 0 -> ReadStart(align.charAt(absMs), true)
            // Читали после того, как слушали, - своя страница, сверять нечего.
            st.readAt > st.listenAt -> ReadStart(saved, false)
            // Слушали позже (или время одно - место из версии до 03.10), но звук
            // стоит у той же страницы: своя страница точнее карты.
            kotlin.math.abs(align.audioAt(saved) - absMs) <= READ_FRESH_MS -> ReadStart(saved, false)
            else -> ReadStart(align.charAt(absMs), true)
        }
    }


    // ---------------------------------------------------- синхронизация мест

    /**
     * Отправить свои места: в папку библиотеки (её возит сторонняя
     * синхронизация) и в облако. Файл мест - свой у этого устройства, другие
     * его не пишут; прежний файл на человека - для копий, которые ещё не
     * обновились. Не вышло (нет сети) - отправится со следующей переменой или
     * при следующем открытии приложения.
     */
    suspend fun syncPush(bookId: String) {
        val tree = treeUri()
        val p = prefs.value
        if (!p.syncPositions || p.profile.isBlank()) return
        app.player.saveNow()
        val all = app.positions.all()
        // Вопросы - только когда что-то спросили или слилось: файл с ответами
        // потолще позиций, и переписывать его каждые две минуты незачем.
        val asksRev = app.askLog.revision
        val asks = if (asksRev != pushedAsksRev) app.askLog.all() else null
        val notesRev = app.notes.revision.value
        val notes = if (notesRev != pushedNotesRev) app.notes.all() else null
        // Журнал подходов - когда в нём новое: из журналов всех своих устройств
        // складывается общая статистика (29.11.2026).
        app.journal.saveNow()
        val journalRev = app.journal.ownRev
        val journal = if (journalRev != pushedJournalRev) app.journal.all() else null
        if (tree != null) {
            withContext(Dispatchers.IO) {
                app.sync.pushPlaces(tree, p.profile, p.device, all)
                if (journal != null) app.sync.pushJournal(tree, p.profile, p.device, journal)
                app.sync.push(tree, p.profile, all)
                if (asks != null) app.sync.pushAsks(tree, p.profile, asks)
                if (notes != null) app.sync.pushNotes(tree, p.profile, notes)
            }
        }
        // Те же файлы - в облако, если оно настроено: тогда синхронизация
        // идёт без сторонней программы, которая возит папку библиотеки. Файл
        // мест - через .partial: читающий не увидит половину.
        var ok = true
        if (p.cloudReady && p.cloudSync) {
            val dir = ru.zf.slushalka.data.Cloud.SYNC_DIR
            fun path(prefix: String) = dir + "/" + PositionSync.fileName(prefix, p.profile)
            ok = app.cloud.putTextAtomic(
                dir + "/" + PositionSync.placesFileName(p.profile, p.device),
                PositionSync.placesJson(p.profile, p.device, all),
            ).isSuccess
            app.cloud.putText(path(PositionSync.PREFIX), PositionSync.positionsJson(p.profile, all))
            if (asks != null) app.cloud.putText(path(PositionSync.ASKS_PREFIX), PositionSync.asksJson(p.profile, asks))
            if (notes != null) app.cloud.putText(path(PositionSync.NOTES_PREFIX), PositionSync.notesJson(p.profile, notes))
            if (journal != null) {
                val sent = app.cloud.putTextAtomic(
                    dir + "/" + PositionSync.journalFileName(p.profile, p.device),
                    PositionSync.journalJson(p.profile, p.device, journal),
                ).isSuccess
                if (sent) pushedJournalRev = journalRev
            }
        } else if (journal != null && tree != null) pushedJournalRev = journalRev
        pushPending = !ok
        if (asks != null) pushedAsksRev = asksRev
        if (notes != null) pushedNotesRev = notesRev
        bump()
    }

    private var pushedJournalRev = -1
    private var pushedAsksRev = -1
    private var pushedNotesRev = -1

    /** Последняя отправка не дошла: дошлём при следующем приёме. */
    private var pushPending = false

    private val pullLock = kotlinx.coroutines.sync.Mutex()
    private var pullJob: kotlinx.coroutines.Job? = null

    fun syncPull() {
        syncPullJob()
    }

    /** Приём мест: идущий не дублируется - второй вызов ждёт тот же. */
    private fun syncPullJob(): kotlinx.coroutines.Job {
        pullJob?.takeIf { it.isActive }?.let { return it }
        return app.scope.launch { pullLock.withLockSafe { syncPullNow() } }.also { pullJob = it }
    }

    private suspend fun <T> kotlinx.coroutines.sync.Mutex.withLockSafe(block: suspend () -> T): T {
        lock()
        try {
            return block()
        } finally {
            unlock()
        }
    }

    /**
     * Принять свои места с других своих устройств (телефон и читалка Саши).
     * Сливаются по книге и по каждому месту отдельно (см.
     * [ru.zf.slushalka.data.PositionStore.merge]): самое свежее слушание и
     * самое свежее чтение, с какого бы устройства они ни были. Заметно
     * сдвинулось место книги - строка «место с Boox» с «Вернуть»; открытый
     * плеер на паузе встаёт туда же. Чужие места - личные: их здесь нет.
     */
    private suspend fun syncPullNow() {
        val p = prefs.value
        if (!p.syncPositions) return
        val tree = treeUri()
        if (p.profile.isBlank()) return
        // Только свои файлы: места у каждого личные - чужие не качаются и не
        // показываются, на одном сервере у каждого своя дорожка.
        val mine = ((if (tree != null) withContext(Dispatchers.IO) { app.sync.pull(tree, p.profile) } else emptyList()) +
            cloudRemotes(p))
            .filter { it.profile.equals(p.profile, true) }

        // Свои: от старых к свежим - последнее слово за самым свежим.
        var moved: Moved? = null
        for (r in mine.sortedBy { it.at }) {
            for ((remoteId, state) in r.states) {
                // С другого устройства - и под старым именем папки: здесь книга под ключом сервера.
                val id = canonicalOf(remoteId)
                val remote = state.copy(bookId = id)
                val m = app.positions.merge(id, remote)
                if (!m.any) continue
                val now = app.positions.get(id)
                if (m.listen) app.player.adopt(id, now.absMs)
                if (m.read && readerVisible && _current.value?.id == id && now.readChar >= 0) _readJump.value = now.readChar
                // Своё же устройство (файл, записанный отсюда) - не новость.
                if (r.device.isNotBlank() && r.device == p.device) continue
                if (far(id, m.before, now)) {
                    val title = bookById(id)?.title ?: id.substringAfterLast('/')
                    moved = Moved(id, title, r.device.ifBlank { "другого устройства" }, m.listen, m.read, now, m.before)
                }
            }
        }
        if (moved != null) _moved.value = moved

        // Место веба - после своих: сравнивается уже со слитым свежим своим.
        pullWebPlace(p)

        bump()
        // Вопросы и пометки - отдельно и после: места нужны сразу, а эти файлы
        // потолще и ждать их незачем.
        app.scope.launch { pullAsksAndNotes(p, tree) }
        // Прошлая отправка не дошла - сеть, похоже, есть: дошлём.
        if (pushPending) app.positions.lastBook()?.let { schedulePush(it, 0) }
    }

    /**
     * Журналы подходов других своих устройств - в общую статистику. Свой файл
     * (то же устройство) пропускается: своё и так здесь, свежее файла.
     */
    private suspend fun pullJournals(p: Settings.Prefs, tree: Uri?) {
        val found = ArrayList<Pair<String, List<ru.zf.slushalka.stats.Session>>>()
        if (tree != null) found += withContext(Dispatchers.IO) { app.sync.pullJournals(tree, p.profile) }
        if (p.cloudReady && p.cloudSync && p.profile.isNotBlank()) {
            val dir = ru.zf.slushalka.data.Cloud.SYNC_DIR
            app.cloud.list(dir).getOrNull().orEmpty()
                .filter { !it.dir && PositionSync.isJournalOf(it.name, p.profile) }
                .forEach { item ->
                    app.cloud.getText("$dir/${item.name}").getOrNull()?.let(PositionSync::parseJournal)?.let { found += it }
                }
        }
        val own = PositionSync.journalFileName(p.profile, p.device)
        found
            .filter { (device, _) -> PositionSync.journalFileName(p.profile, device) != own }
            .groupBy { it.first }
            // Один файл на устройство, но папка и облако могут дать оба - берём длиннейший.
            .forEach { (device, copies) ->
                val list = copies.maxByOrNull { it.second.size }?.second.orEmpty()
                app.journal.adoptOthers(device, list.map { it.copy(bookId = canonicalOf(it.bookId)) })
            }
    }

    private suspend fun pullAsksAndNotes(p: Settings.Prefs, tree: Uri?) {
        runCatching { pullJournals(p, tree) }
        // Вопросы, заданные с другого устройства, - в свою историю.
        if (tree != null) {
            val asks = withContext(Dispatchers.IO) { app.sync.pullAsks(tree, p.profile) }
            asks?.forEach { (id, list) -> app.askLog.merge(canonicalOf(id), list) }
            // И пометки на полях: одна книга - одни поля на всех устройствах.
            val notes = withContext(Dispatchers.IO) { app.sync.pullNotes(tree, p.profile) }
            notes?.forEach { (id, list) -> app.notes.merge(canonicalOf(id), list) }
        }
        if (p.cloudReady && p.cloudSync && p.profile.isNotBlank()) {
            val dir = ru.zf.slushalka.data.Cloud.SYNC_DIR
            app.cloud.getText(dir + "/" + PositionSync.fileName(PositionSync.ASKS_PREFIX, p.profile)).getOrNull()
                ?.let(PositionSync::parseAsks)?.forEach { (id, list) -> app.askLog.merge(canonicalOf(id), list) }
            app.cloud.getText(dir + "/" + PositionSync.fileName(PositionSync.NOTES_PREFIX, p.profile)).getOrNull()
                ?.let(PositionSync::parseNotes)?.forEach { (id, list) -> app.notes.merge(canonicalOf(id), list) }
        }
        bump()
    }

    /** Сдвиг, о котором стоит сказать: больше полминуты записи или страницы текста. */
    private fun far(id: String, before: BookState, now: BookState): Boolean {
        val listen = kotlin.math.abs(now.absMs - before.absMs) > 30_000 && before.listenAt > 0
        val read = before.readChar >= 0 && kotlin.math.abs(now.readChar - before.readChar) > Settings.PAGE_CHARS
        return listen || read
    }

    /**
     * Свои места из облака - файлы мест всех своих устройств и прежний файл
     * позиций; чужие не качаются. Пусто - облака нет или оно молчит.
     */
    private suspend fun cloudRemotes(p: Settings.Prefs): List<PositionSync.Remote> {
        if (!p.cloudReady || !p.cloudSync) return emptyList()
        val dir = ru.zf.slushalka.data.Cloud.SYNC_DIR
        val names = app.cloud.list(dir).getOrNull().orEmpty()
            .filter { !it.dir && PositionSync.isMine(it.name, p.profile) }
        return names.mapNotNull { item ->
            app.cloud.getText("$dir/${item.name}").getOrNull()?.let {
                if (PositionSync.isPlaces(item.name)) PositionSync.parsePlaces(it) else PositionSync.parseRemote(it)
            }
        }
    }

    fun dismissMoved() {
        _moved.value = null
    }

    /**
     * Место из читалки в вебе «Книг»: файл `_Веб/места-<имя>.json` в корне домашней библиотеки (пишет сервер,
     * здесь только читается). Есть место новее здешнего, далеко от него и без ответа - строка «продолжить?».
     * Только у домашней библиотеки (есть оглавление сервера) и только когда места и так ездят через облако.
     */
    private suspend fun pullWebPlace(p: Settings.Prefs) {
        if (!p.cloudReady || !p.cloudSync || p.profile.isBlank() || app.server.index.value == null) return
        val text = app.cloud.getText(ru.zf.slushalka.data.WebPlace.path(p.profile)).getOrNull() ?: return
        val remote = PositionSync.parsePlaces(text) ?: return
        if (!remote.profile.equals(p.profile, ignoreCase = true)) return
        val o = ru.zf.slushalka.data.WebPlace.pick(
            web = remote.states,
            canonical = ::canonicalOf,
            local = { app.positions.get(it) },
            seen = { webSeen.getLong(it, 0L) },
            exists = { bookById(it) != null },
            current = _current.value?.id,
        ) ?: return
        val shown = _webOffer.value
        if (shown != null && shown.bookId == o.bookId && shown.at == o.at) return
        _webOffer.value = WebOffer(o.bookId, bookById(o.bookId)?.title ?: o.bookId.substringAfterLast('/'), o.char, o.textChars, o.at)
    }

    /**
     * «Продолжить»: место веба становится местом чтения - со свежим временем, оно и уедет на другие свои
     * устройства. Открытая читалка переходит туда, плеер этой книги подтягивается к странице. Возвращает книгу -
     * экран откроет её читалкой, если открыта другая.
     */
    fun acceptWebOffer(): String? {
        val o = _webOffer.value ?: return null
        _webOffer.value = null
        webSeen.edit().putLong(o.bookId, o.at).apply()
        // Место выбрано рукой - закладка «остановился здесь» его не держит.
        app.positions.setReadChar(o.bookId, o.char, o.textChars, overStop = true)
        if (_current.value?.id == o.bookId) {
            if (readerVisible) _readJump.value = o.char
            val align = _alignment.value
            if (align != null && app.player.isOpen(o.bookId)) app.player.followReading(align.audioAt(o.char))
        }
        bump()
        schedulePush(o.bookId, 0)
        return o.bookId
    }

    /** «Нет»: здешнее место верное. Про это место веба больше не спрашиваем, своё не трогаем. */
    fun declineWebOffer() {
        val o = _webOffer.value ?: return
        _webOffer.value = null
        webSeen.edit().putLong(o.bookId, o.at).apply()
    }

    /**
     * «Вернуть»: здешнее место было правильным. Оно становится самым свежим и
     * уезжает - иначе следующий приём снова принёс бы приехавшее.
     */
    fun undoMoved() {
        val m = _moved.value ?: return
        _moved.value = null
        app.positions.restore(m.before)
        app.player.adopt(m.bookId, m.before.absMs)
        bump()
        app.scope.launch { syncPush(m.bookId) }
    }

    companion object {
        /** Заказ «удалить из библиотеки» в папке книги на сервере (booksorter\removejob.py). */
        const val REMOVE_ORDER = "слушалка-удалить.заказ.json"

        /** Сколько записи расшифровывать для сверки: шести секунд хватает на
         * полтора десятка слов, а распознаётся такой кусок за секунду-другую. */
        private const val CHUNK_MS = 6_000L
        /** Ближе этого к выверенной точке карте можно верить как есть. Полминуты
         * записи - это абзац-другой, дальше карта уже промахивается заметно. */
        private const val TRUST_MAP_MS = 45_000L
        /** Разметка не переделывает то, что уже размечено. */
        private const val ALREADY_NEAR_MS = 4 * 60_000L
        /** Проба идёт без человека - планка попадания выше, чем при ручном переходе. */
        private const val MARKUP_MIN_VOTES = 5
        /** Столько выверенных точек - и книга считается размеченной. */
        private const val MARKUP_ENOUGH = 6
        /** Столько пустых проб подряд - и дальше молоть незачем. */
        private const val EARLY_GIVE_UP = 5
        /** Запись не дальше минуты от места чтения - значит, с тех пор не слушали.
         * Полминуты из этой минуты съедает откат при открытии книги. */
        private const val READ_FRESH_MS = 60_000L
        /** Серии читаются пачками по столько книг: полка обновляется между пачками. */
        private const val SERIES_BATCH = 12
        /** Перелистнул - места уезжают через столько, если листание успокоилось. */
        private const val PUSH_DEBOUNCE_MS = 5_000L
    }
}
