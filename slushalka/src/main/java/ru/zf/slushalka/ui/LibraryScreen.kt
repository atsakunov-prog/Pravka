package ru.zf.slushalka.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.data.NightVoice
import ru.zf.slushalka.data.ServerLibrary
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.library.SeriesNext
import ru.zf.slushalka.library.groupShelf
import ru.zf.slushalka.library.matchesShelfQuery
import ru.zf.slushalka.stats.BookTime
import ru.zf.slushalka.stats.Recent
import ru.zf.slushalka.text.BookMeta

/**
 * Полка (29.11.2026, вариант А ревизии, владелец: «библиотека мне не очень
 * нравится»; «делай всё»).
 *
 * На телефоне - витрина, как в Apple Books и Kindle: сверху все начатые книги
 * («Читаю сейчас»: последняя крупно с «Читать» и «Слушать», остальные рядом),
 * дальше ряды - новое, серии стопками, категории сервера, прочитанное - и
 * «Вся библиотека» сеткой с порядком и группами. На электронной бумаге та же
 * полка собирается стопкой Б: книга, которую читаешь, вкладки и сетка
 * страницами, без прокрутки (П8).
 *
 * Поиск - лупой в шапке, один на полку и Флибусту (П5); связь с библиотекой -
 * тонкой строкой (П6); тап по книге - карточка, долгое нажатие - быстрое меню
 * (Л1); внизу мини-плеер, пока что-то звучит (З2).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    app: SlushalkaApp,
    onPickTree: () -> Unit,
    onOpen: (Book) -> Unit,
    onSettings: () -> Unit,
    onCatalog: () -> Unit,
    onStats: () -> Unit,
    /** Облако: книги там и синхронизация без сторонней программы. */
    onCloud: () -> Unit,
    /** Разговор о дочитанной книге - из карточки. */
    onTalk: (Book) -> Unit,
    /** Читать - читалкой, даже у книги со звуком. */
    onRead: (Book) -> Unit = onOpen,
    /** Слушать: запись - плеером и сразу пуск, без записи - голос сервера в читалке (З1). */
    onListen: (Book) -> Unit = onOpen,
    /** Флибуста сразу с поиском (П5). */
    onCatalogSearch: (String) -> Unit = { onCatalog() },
    /** Тап по мини-плееру: книга там, где она звучит. */
    onMini: (ru.zf.slushalka.player.Listening.Now) -> Unit = {},
    /** Справочник книги (вместе с разбором): книга открывается, лист встаёт сам. */
    onGuide: (Book) -> Unit = {},
    /** Открыть карточку этой книги сразу - «О книге» из меню читалки. */
    cardRequest: String? = null,
    onCardShown: () -> Unit = {},
) {
    val state = app.state
    val books by state.books.collectAsState()
    val serverBooks by state.serverBooks.collectAsState()
    val index by app.server.index.collectAsState()
    val serverStatus by app.server.status.collectAsState()
    val transfer by app.cloudBooks.transfer.collectAsState()
    val answer by app.shelf.answer.collectAsState()
    val uploads by app.shelf.progress.collectAsState()
    val busy by state.busy.collectAsState()
    val notice by state.notice.collectAsState()
    val rev by state.positionsRev.collectAsState()
    // Журнал подходов: «Читаю» идёт по времени чтения (06.12.2026).
    val journalRev by app.journal.rev.collectAsState()
    val prefs by state.prefs.collectAsState()
    val update by app.updater.status.collectAsState()
    val addedDates by app.added.dates.collectAsState()
    val scope = rememberCoroutineScope()
    val eink = prefs.readerEink
    val listView = prefs.shelfLayout == Settings.LAYOUT_LIST

    // Куда зашли с витрины: «все» у ряда, серия, категория. Стопкой: из списка
    // серий в серию и обратно.
    var stack by rememberSaveable { mutableStateOf(listOf<String>()) }
    val page = stack.lastOrNull()
    fun push(p: String) { stack = stack + p }
    fun pop() { stack = stack.dropLast(1) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var catPick by rememberSaveable { mutableStateOf<String?>(null) }
    var einkTab by rememberSaveable { mutableStateOf(PAGE_ALL) }
    var menuFor by remember { mutableStateOf<ShelfEntry?>(null) }
    var quickFor by remember { mutableStateOf<ShelfEntry?>(null) }
    var deleteAsk by remember { mutableStateOf<ShelfEntry?>(null) }
    var serverDetails by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = searching || page != null) {
        if (searching) { searching = false; query = "" } else pop()
    }

    // Библиотека - оглавление сервера: свежее при открытии полки, минуту назад
    // уже брали - хватит. В области приложения, а не экрана: ушёл с полки -
    // запрос доходит.
    LaunchedEffect(prefs.cloudReady) {
        if (prefs.cloudReady) app.scope.launch { app.server.refreshIfStale() }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            kotlinx.coroutines.delay(4_000)
            state.dismissNotice()
        }
    }

    // Одна полка: книги библиотеки на сервере, у каждой - своя копия, если она
    // на телефоне, и книги телефона, которых на сервере ещё нет. Своя копия
    // уже живёт под ключом сервера (OneShelf), поэтому пары находятся по ключу.
    val entries = remember(books, serverBooks, index) {
        val local = books.associateBy { it.id }
        val fromServer = serverBooks.map { sb ->
            ShelfEntry(local[sb.id] ?: sb, index?.byFolder(sb.folderName), local[sb.id])
        }
        val known = serverBooks.mapTo(HashSet()) { it.id }
        fromServer + books.filter { it.id !in known }.map { b ->
            ShelfEntry(b, index?.byFolder(b.folderName)?.takeIf { b.remoteDir.isNotBlank() }, b)
        }
    }
    val entryOf = remember(entries) { entries.associateBy { it.book.id } }
    fun entry(book: Book) = entryOf[book.id] ?: ShelfEntry(book, null, book.takeIf { it.onPhone })

    /** Когда книга легла на полку: дата сервера, если он её знает, иначе первая встреча; 0 - неизвестно. */
    fun addedOf(book: Book): Long =
        entryOf[book.id]?.server?.added?.takeIf { it > 0 }?.times(1000) ?: addedDates[book.id] ?: 0L
    val library = index != null

    /** Без сети нескачанной книге неоткуда взяться. */
    fun guard(book: Book, go: () -> Unit) {
        if (!book.onPhone && !app.shelf.online()) {
            state.say("Нет связи с библиотекой: книга не скачана - её можно открыть, когда появится сеть")
        } else go()
    }
    val open: (Book) -> Unit = { book -> guard(book) { onOpen(book) } }
    val remind: (Book) -> Unit = { book ->
        state.requestRecap(book.id)
        open(book)
    }

    /** Серия книги: у книги библиотеки - серверная (её уже дала одежда сервера), иначе своя из файла. */
    fun seriesOf(book: Book): BookMeta.Series? =
        book.series?.takeIf { it.isNotBlank() }?.let { BookMeta.Series(it, book.seriesNum) }

    /**
     * Фамилия автора для порядка «по автору». Из разметки fb2/epub, если она
     * там есть; иначе по имени: сервер раскладывает папки «Имя Фамилия», а
     * Флибуста и прежние папки на телефоне - «Фамилия Имя».
     */
    fun surnameOf(book: Book): String {
        book.authorKey?.takeIf { it.isNotBlank() }?.let { return it }
        val first = book.author.split(',', ';').first().trim()
        val words = first.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= 1) return first
        return if (book.remoteDir.isNotBlank()) words.last() else words.first()
    }

    /** Категория и теги сервера: у своей копии - из записи сервера. */
    fun categoryOf(book: Book): String? = book.category ?: entryOf[book.id]?.server?.category
    fun tagsOf(book: Book): List<String> = book.tags.ifEmpty { entryOf[book.id]?.server?.tags.orEmpty() }

    /** Идёт скачивание этой книги: доля; null - не качается. */
    fun downloading(e: ShelfEntry): Float? {
        val tr = transfer ?: return null
        val sb = e.server ?: return null
        return if (!tr.finished && !tr.upload && ServerLibrary.folderKey(tr.name) == ServerLibrary.folderKey(sb.folder)) tr.share
        else null
    }

    /** Что сказала о своей папке сверка: по ключу телефона. */
    fun verdictOf(e: ShelfEntry): ru.zf.slushalka.data.ShelfSync.Verdict? =
        e.local?.takeIf { it.onPhone }?.let { answer?.books?.get(it.phoneKey) }

    /** Что в книге есть: текст, звук (живой или нейросети), разбор - на телефоне или на сервере. */
    fun contentsOf(e: ShelfEntry): Contents {
        val book = e.book
        val sb = e.server
        val text = book.hasText || sb?.mainText != null
        val audio = book.hasAudio || sb?.audio?.isNotEmpty() == true
        return Contents(
            text = text,
            audio = audio,
            machine = audio && app.nightVoice.isMachine(book),
            razbor = text && app.razbor.known(book, sb),
        )
    }
    val razbors by app.razbor.states.collectAsState()
    val contents = remember(entries, razbors) { entries.associate { it.book.id to contentsOf(it) } }
    fun has(book: Book) = contents[book.id] ?: contentsOf(entry(book))

    // ------------------------------------------------------------ что где
    val allBooks: List<Book> = remember(entries) { entries.map { it.book } }
    val recent = remember(rev, journalRev) { app.journal.recent() }
    val progress = remember(allBooks, rev, recent) {
        Progress.withSeries(allBooks, allBooks.associate { it.id to progressOf(app, it, recent) })
    }
    fun pr(book: Book) = progress[book.id] ?: progressOf(app, book, recent)

    // Своя полка устройства (П7): у Бори - детское и подростковое; фильтр, а не замок.
    val onlyKeys = remember(prefs.shelfOnly) {
        prefs.shelfOnly.split('|').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    }
    val onlyActive = onlyKeys.isNotEmpty() && prefs.shelfOnlyOn
    fun inOnly(b: Book): Boolean =
        categoryOf(b)?.lowercase() in onlyKeys || tagsOf(b).any { it.lowercase() in onlyKeys }
    val base = remember(allBooks, onlyActive, onlyKeys, index) {
        if (onlyActive) allBooks.filter(::inOnly) else allBooks
    }
    val order = shelfOrder(prefs.shelfSort, progress, ::seriesOf, ::surnameOf, ::addedOf)
    val byAdded = shelfOrder(Settings.SORT_ADDED, progress, ::seriesOf, ::surnameOf, ::addedOf)

    // Вечер детской книги (с 21:00 до 5 утра) - «Читаю» перестраивается само,
    // даже если полка так и стоит открытой. Сверка раз в минуту, а не одним
    // сном до 21:00: часы задержки в глубоком сне устройства стоят, и читалка,
    // проспавшая вечер в ящике, проснулась бы с дневным порядком. Пока вечер не
    // сменился, значение то же - полка не перерисовывается (e-ink не моргает).
    val evening by androidx.compose.runtime.produceState(Recent.isEvening()) {
        while (true) {
            kotlinx.coroutines.delay(minOf(Recent.msToSwitch(), 60_000L))
            value = Recent.isEvening()
        }
    }
    val nowBooks = remember(base, progress, evening) { Progress.nowOrder(base.filter { pr(it).now }, ::pr, evening) }
    val laterBooks = remember(base, progress) { base.filter { pr(it).later }.sortedByDescending { pr(it).touchedAt } }
    val newBooks = remember(base, progress, addedDates) {
        base.filter { !pr(it).started && !pr(it).done }.sortedWith(byAdded)
    }
    val doneBooks = remember(base, progress) { base.filter { pr(it).done }.sortedByDescending { pr(it).touchedAt } }
    // Серии - по ключу имени (варианты написания вместе), внутри - по номерам.
    val seriesList: List<Pair<String, List<Book>>> = remember(base, addedDates) {
        base.groupBy { seriesOf(it)?.name?.let(BookMeta::key)?.takeIf { k -> k.isNotEmpty() } }
            .filterKeys { it != null }
            .values
            .filter { it.size >= 2 }
            .map { list ->
                seriesOf(list.first())!!.name to list.sortedWith(
                    compareBy<Book>({ BookMeta.order(seriesOf(it)?.number) }).then(TitleOrder),
                )
            }
            .sortedByDescending { (_, list) -> list.maxOf { addedOf(it) } }
    }
    // Категории сервера (П3): разметка уже оплачена и лежит в index.json - ряд на каждую.
    val categories: List<Pair<String, List<Book>>> = remember(base, addedDates, progress) {
        base.groupBy { categoryOf(it)?.trim()?.takeIf { c -> c.isNotEmpty() } }
            .filterKeys { it != null }
            .map { (k, v) -> k!! to v.sortedWith(compareBy<Book> { pr(it).done }.then(byAdded)) }
            .filter { it.second.size >= 3 }
            .sortedByDescending { it.second.size }
    }

    /**
     * Следующую книгу серии начали с полки - «Читаю детям» переходит к ней от
     * дочитанной (06.12.2026): серию с детьми и дальше читают с детьми.
     */
    fun carryKids(book: Book) {
        val p = pr(book)
        if (p.after != null && p.kids && !state.stateOf(book.id).kids) state.setKids(book.id, true)
    }

    /** Продолжить тем, чем занимались последним: читал - читалкой, слушал - плеером. */
    fun continueBook(book: Book) {
        carryKids(book)
        val target = entry(book).local ?: book
        val st = state.stateOf(book.id)
        val reading = book.hasText && (!book.hasAudio || st.readAt > st.listenAt)
        guard(target) { if (reading) onRead(target) else onOpen(target) }
    }

    /**
     * Страниц в книге - для толщины на полке: знаки текста (читалки, иначе оглавления сервера),
     * запись или размер текста на сервере.
     */
    fun pagesFor(book: Book): Int {
        val sb = entry(book).server
        return pagesGuess(
            state.stateOf(book.id).textChars.takeIf { it > 0 } ?: (sb?.textChars ?: 0L).toInt(),
            book.totalMs,
            sb?.textBytes ?: 0L,
            sb?.mainText?.path?.endsWith(".epub", true) == true,
        )
    }

    fun canListen(book: Book) = has(book).audio || has(book).text
    fun canRead(book: Book) = has(book).text
    fun listen(book: Book) {
        carryKids(book)
        val target = entry(book).local ?: book
        guard(target) { onListen(target) }
    }
    fun read(book: Book) {
        carryKids(book)
        val target = entry(book).local ?: book
        guard(target) { onRead(target) }
    }

    /** Быстрое меню книги (Л1). */
    fun quickOf(e: ShelfEntry): List<Quick> {
        val book = e.book
        val p = pr(book)
        val sb = e.server
        val idx = index
        return buildList {
            if (canRead(book)) add(Quick(Glyphs.AutoStories, "Читать") { read(book) })
            if (canListen(book)) add(Quick(Glyphs.Headphones, "Слушать") { listen(book) })
            when {
                p.now -> add(Quick(Glyphs.Bedtime, "Отложить") { state.setShelved(book.id, true) })
                p.later -> add(Quick(Glyphs.History, "Вернуть в «Читаю сейчас»") { state.returnToNow(book.id) })
            }
            if (p.done) add(Quick(Icons.Default.Close, "Снять «прочитано»") { state.setFinished(book.id, false) })
            else add(Quick(Icons.Default.Check, "Прочитано") { state.setFinished(book.id, true) })
            if (e.copy == Copy.NONE && sb != null && idx != null && downloading(e) == null) {
                add(Quick(Glyphs.CloudDownload, "Скачать · ${formatBytes(sb.audioBytes + sb.textBytes)}") {
                    app.cloudBooks.download(sb.folder, idx.booksDir)
                })
            }
            add(Quick(Glyphs.LibraryBooks, "О книге") { menuFor = e })
        }
    }

    /** Книги в клетки полки: серии - стопкой (П9), если так стоит группировка. */
    fun cellsOf(list: List<Book>, grouping: String): List<ShelfCell> {
        if (grouping == Settings.GROUP_SERIES) {
            val bySeries = list.groupBy { seriesOf(it)?.name?.let(BookMeta::key)?.takeIf { k -> k.isNotEmpty() } }
            val placed = HashSet<String>()
            return list.mapNotNull { b ->
                val k = seriesOf(b)?.name?.let(BookMeta::key)?.takeIf { it.isNotEmpty() }
                val members = k?.let { bySeries[it] }
                when {
                    members == null || members.size < 2 -> ShelfCell.One(b)
                    !placed.add(k) -> null
                    else -> ShelfCell.Stack(
                        seriesOf(b)!!.name,
                        members.sortedWith(compareBy<Book>({ BookMeta.order(seriesOf(it)?.number) }).then(TitleOrder)),
                    )
                }
            }
        }
        if (grouping == Settings.GROUP_NONE) return list.map { ShelfCell.One(it) }
        return groupShelf(list, grouping, ::seriesOf, ::surnameOf) { groupNote(it, progress) }.flatMap { g ->
            if (g.title == null) g.books.map { ShelfCell.One(it) }
            else listOf(ShelfCell.Head(g.title, g.note)) + g.books.map { ShelfCell.One(it) }
        }
    }

    /** Что на странице: заголовок и клетки. */
    fun pageOf(p: String): Pair<String, List<ShelfCell>> = when {
        p == PAGE_NOW -> "Читаю сейчас" to nowBooks.map { ShelfCell.One(it) }
        p == PAGE_LATER -> "Отложено" to laterBooks.map { ShelfCell.One(it) }
        p == PAGE_NEW -> "Новое в библиотеке" to newBooks.map { ShelfCell.One(it) }
        p == PAGE_DONE -> "Прочитано" to doneBooks.map { ShelfCell.One(it) }
        p == PAGE_SERIES -> "Серии" to seriesList.sortedBy { it.first.lowercase() }.map { (n, l) -> ShelfCell.Stack(n, l) }
        p.startsWith("ser:") -> {
            val key = BookMeta.key(p.removePrefix("ser:"))
            val list = allBooks.filter { seriesOf(it)?.name?.let(BookMeta::key) == key }
                .sortedWith(compareBy<Book>({ BookMeta.order(seriesOf(it)?.number) }).then(TitleOrder))
            p.removePrefix("ser:") to list.map { ShelfCell.One(it) }
        }
        p.startsWith("cat:") -> {
            val name = p.removePrefix("cat:")
            val list = base.filter { categoryOf(it).equals(name, true) || tagsOf(it).any { t -> t.equals(name, true) } }
                .sortedWith(order)
            name to cellsOf(list, if (prefs.shelfGroup == Settings.GROUP_CATEGORY) Settings.GROUP_SERIES else prefs.shelfGroup)
        }
        else -> {
            val pool = if (catPick != null) base.filter { categoryOf(it).equals(catPick, true) } else base
            "Вся библиотека" to cellsOf(pool.sortedWith(order), prefs.shelfGroup)
        }
    }

    // ---------------------------------------------------------- клетка
    // Деревянные полки (29.11.2026): только плитками и не на электронной бумаге.
    val spines = prefs.shelfSpines && !eink && !listView
    val ctxDecor = androidx.compose.ui.platform.LocalContext.current
    val decorKinds = remember { Sprites.kinds(ctxDecor) }
    val wood = (prefs.shelfWood || spines) && !eink && !listView
    val cellView: @Composable (ShelfCell, Modifier) -> Unit = { cell, mod ->
        when {
            spines && cell is ShelfCell.One -> {
                val e = entry(cell.book)
                SpineBook(
                    app, cell.book, pr(cell.book), pagesFor(cell.book), has(cell.book).audio,
                    onClick = { menuFor = e }, onLongClick = { quickFor = e }, modifier = mod,
                )
            }
            wood && cell is ShelfCell.Thing -> Box(mod, contentAlignment = Alignment.BottomCenter) {
                DecorItem(
                    cell.kind, cell.seed,
                    bookH = if (spines) SPINE_H else coverHeight(WOOD_BOOK),
                    foot = if (spines) SPINE_FOOT else bookFoot(WOOD_BOOK),
                )
            }
            spines && cell is ShelfCell.Stack -> SpineSet(
                app, cell.books, ::pr, ::pagesFor, { has(it).audio }, onOpen = { push("ser:" + cell.name) }, modifier = mod,
            )
            wood && cell is ShelfCell.One -> {
                val e = entry(cell.book)
                WoodBook(
                    app, cell.book, pr(cell.book), pagesFor(cell.book), has(cell.book).audio, downloading(e),
                    onClick = { menuFor = e }, onLongClick = { quickFor = e }, modifier = mod,
                )
            }
            wood && cell is ShelfCell.Stack -> SeriesPile(app, cell.books, ::pagesFor, ::pr, { has(it).audio }, mod.clickable { push("ser:" + cell.name) })
            wood && cell is ShelfCell.Head -> WoodLabel(cell.title, cell.note.takeIf { it.isNotBlank() }, null, mod)
            else -> when (cell) {
            is ShelfCell.One -> {
                val e = entry(cell.book)
                val p = pr(cell.book)
                if (listView) ShelfRow(
                    app, cell.book, p, has(cell.book).audio, downloading(e), eink,
                    onClick = { menuFor = e }, onLongClick = { quickFor = e }, modifier = mod,
                ) else ShelfTile(
                    app, cell.book, p, has(cell.book).audio, downloading(e), eink,
                    onClick = { menuFor = e }, onLongClick = { quickFor = e }, modifier = mod,
                    pages = pagesFor(cell.book),
                )
            }
            is ShelfCell.Stack -> if (listView) {
                Row(
                    mod.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { push("ser:" + cell.name) }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StackTile(app, cell.name, cell.books, eink, onClick = { push("ser:" + cell.name) }, modifier = Modifier.width(56.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cell.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("серия · " + booksCount(cell.books.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else StackTile(app, cell.name, cell.books, eink, onClick = { push("ser:" + cell.name) }, modifier = mod)
            // Вещи стоят только на деревянных полках.
            is ShelfCell.Thing -> Unit
            is ShelfCell.Head -> Row(mod.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
                Text(cell.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(cell.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            }
        }
    }

    val focus = remember { FocusRequester() }
    val pageTitle = page?.let { pageOf(it).first }

    // На деревянных полках верх - карниз шкафа, а не чёрная панель (30.11.2026).
    val barMod = if (wood) Modifier.woodCrown() else Modifier
    // На главной в карнизе висит люстра: от верхнего края экрана, позади
    // названия и кнопок, ниже карниза - поверх полок (30.11.2026).
    val homeBarMod = if (wood) Modifier.woodCrown(lamp = prefs.shelfLamp) else Modifier
    val barColors = if (wood) {
        androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
            titleContentColor = WoodScheme.onSurface,
            navigationIconContentColor = WoodScheme.onSurface,
            actionIconContentColor = WoodScheme.onSurface,
        )
    } else {
        androidx.compose.material3.TopAppBarDefaults.topAppBarColors()
    }
    Scaffold(
        topBar = {
            when {
                searching -> TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { searching = false; query = "" }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Закрыть поиск")
                        }
                    },
                    title = {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Название, автор, серия", maxLines = 1) },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    },
                    actions = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Очистить")
                        }
                    },
                )
                page != null -> TopAppBar(
                    modifier = barMod,
                    colors = barColors,
                    navigationIcon = {
                        IconButton(onClick = { pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
                    },
                    title = { Text(pageTitle.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    actions = {
                        if (page == PAGE_ALL || page.startsWith("cat:")) {
                            SortButton(
                                prefs.shelfSort,
                                prefs.shelfGroup,
                                onSort = { v -> scope.launch { app.settings.setShelfSort(v) } },
                                onGroup = { v -> scope.launch { app.settings.setShelfGroup(v) } },
                            )
                        }
                        LayoutButton(listView) {
                            scope.launch { app.settings.setShelfLayout(if (listView) Settings.LAYOUT_GRID else Settings.LAYOUT_LIST) }
                        }
                    },
                )
                else -> TopAppBar(
                    modifier = homeBarMod,
                    colors = barColors,
                    // На дереве у названия тень - светлые буквы на орехе, местами на люстре.
                    title = { Text("Слушалка", style = if (wood) androidx.compose.material3.LocalTextStyle.current.copy(shadow = WoodTextShadow) else androidx.compose.material3.LocalTextStyle.current) },
                    actions = {
                        // Под люстрой кнопки уже и вплотную к ней, а не на ней (30.11.2026,
                        // владелец: «уплотнить справа кнопки, чтобы они были не на люстре,
                        // а рядом»): ширина - сколько осталось справа от люстры.
                        val winW = with(androidx.compose.ui.platform.LocalDensity.current) {
                            androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp()
                        }
                        val bw = if (wood && prefs.shelfLamp) barButtonWidth(winW) else 48.dp
                        BarButton(bw, wood, "Найти книгу", onClick = { searching = true }) { c, m -> Icon(Icons.Default.Search, null, tint = c, modifier = m) }
                        BarButton(bw, wood, "Флибуста", onClick = onCatalog) { c, m -> Icon(Glyphs.TravelExplore, null, tint = c, modifier = m) }
                        // Статистика на дереве - того же кремового, что соседние значки (была серой).
                        BarButton(bw, wood, "Статистика", onClick = onStats) { c, m -> Box(m) { StatsGlyph(color = if (wood) c else null) } }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            BarButton(bw, wood, "Ещё", onClick = { menu = true }) { c, m -> Icon(Icons.Default.MoreVert, null, tint = c, modifier = m) }
                            androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Обновить полку") },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        if (prefs.cloudReady) app.scope.launch { app.server.refresh() }
                                        state.rescan()
                                    },
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (listView) "Обложками" else "Списком") },
                                    leadingIcon = { Icon(if (listView) Glyphs.GridView else Glyphs.ViewList, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        scope.launch { app.settings.setShelfLayout(if (listView) Settings.LAYOUT_GRID else Settings.LAYOUT_LIST) }
                                    },
                                )
                                if (!eink && !listView) androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (prefs.shelfSpines) "Обложками на полках" else "Корешками на полках") },
                                    leadingIcon = { Icon(Glyphs.ViewList, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        scope.launch { app.settings.setShelfSpines(!prefs.shelfSpines) }
                                    },
                                )
                                if (!eink) androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (prefs.shelfMarks) "Без закладок на книгах" else "Закладки на книгах") },
                                    leadingIcon = { Icon(Glyphs.Bookmark, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        scope.launch { app.settings.setShelfMarks(!prefs.shelfMarks) }
                                    },
                                )
                                if (wood) androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (prefs.shelfLamp) "Без люстры" else "Люстра над полками") },
                                    leadingIcon = { Icon(Glyphs.AutoAwesome, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        scope.launch { app.settings.setShelfLamp(!prefs.shelfLamp) }
                                    },
                                )
                                if (!eink && !listView && !prefs.shelfSpines) androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (prefs.shelfWood) "Без деревянных полок" else "Деревянные полки") },
                                    leadingIcon = { Icon(Glyphs.LibraryBooks, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        scope.launch { app.settings.setShelfWood(!prefs.shelfWood) }
                                    },
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Облако") },
                                    leadingIcon = { Icon(Glyphs.Cloud, contentDescription = null) },
                                    onClick = { menu = false; onCloud() },
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Настройки") },
                                    leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    onClick = { menu = false; onSettings() },
                                )
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding()) {
                when {
                    busy != null -> BusyBar(busy!!)
                    notice != null -> NoticeBar(notice!!) { state.dismissNotice() }
                }
                MiniPlayer(app, onOpen = onMini)
            }
        },
    ) { padding ->
        if (!prefs.loaded) return@Scaffold
        if (prefs.libraryUri.isBlank()) {
            Welcome(onPickTree, Modifier.padding(padding))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Связь с библиотекой - строкой (П6).
            if (prefs.cloudReady && !searching) {
                serverLine(index, serverStatus)?.let { (text, trouble) ->
                    ServerLine(
                        text = text,
                        trouble = trouble,
                        loading = serverStatus == ServerLibrary.Status.Loading && index == null,
                        onRetry = if (trouble) { { app.scope.launch { app.server.refresh() } } } else null,
                        onDetails = { serverDetails = true },
                    )
                }
            }

            when {
                searching -> SearchResults(
                    app = app,
                    query = query,
                    found = remember(allBooks, query, prefs.shelfSort) {
                        if (query.isBlank()) emptyList()
                        else allBooks.filter { matchesShelfQuery(it, seriesOf(it)?.name, query) }.sortedWith(order)
                    },
                    progress = ::pr,
                    audio = { has(it).audio },
                    eink = eink,
                    onBook = { menuFor = entry(it) },
                    onLong = { quickFor = entry(it) },
                    onFlibusta = { onCatalogSearch(query) },
                )

                page != null -> {
                    val (_, cells) = pageOf(page)
                    Column(Modifier.fillMaxSize()) {
                        if (page == PAGE_ALL && categories.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(selected = catPick == null, onClick = { catPick = null }, label = { Text("Все · ${base.size}") })
                                categories.forEach { (name, list) ->
                                    FilterChip(
                                        selected = catPick.equals(name, true),
                                        onClick = { catPick = if (catPick.equals(name, true)) null else name },
                                        label = { Text("$name · ${list.size}") },
                                    )
                                }
                            }
                        }
                        if (cells.isEmpty()) {
                            Text(
                                "Здесь пока пусто.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else if (eink) {
                            EinkShelf(cells, listView, page + catPick + prefs.shelfSort + prefs.shelfGroup, Modifier.weight(1f).padding(horizontal = 16.dp), cellView)
                        } else if (spines) {
                            SpineGrid(withDecor(cells, page, decorKinds), { spineCellWidth(it, ::pagesFor) }, cellView, Modifier.weight(1f))
                        } else if (wood) {
                            WoodGrid(withDecor(cells, page, decorKinds), cellView, Modifier.weight(1f))
                        } else {
                            ShelfGrid(cells, listView, cellView, Modifier.weight(1f))
                        }
                    }
                }

                eink -> EinkHome(
                    app = app,
                    heroes = nowBooks,
                    progress = ::pr,
                    canListen = ::canListen,
                    canRead = ::canRead,
                    onCard = { menuFor = entry(it) },
                    onRead = ::read,
                    onListen = ::listen,
                    tabs = buildList {
                        if (nowBooks.isNotEmpty()) add(PAGE_NOW to "Читаю · ${nowBooks.size}")
                        add(PAGE_ALL to "Все · ${base.size}")
                        if (newBooks.isNotEmpty()) add(PAGE_NEW to "Новые")
                        if (doneBooks.isNotEmpty()) add(PAGE_DONE to "Прочитано")
                        if (laterBooks.isNotEmpty()) add(PAGE_LATER to "Отложено · ${laterBooks.size}")
                        if (seriesList.isNotEmpty()) add(PAGE_SERIES to "Серии")
                        categories.forEach { (name, list) -> add("cat:$name" to "$name · ${list.size}") }
                    },
                    tab = einkTab,
                    onTab = { einkTab = it },
                    only = if (onlyKeys.isNotEmpty()) prefs.shelfOnlyName to prefs.shelfOnlyOn else null,
                    onOnly = { on -> scope.launch { app.settings.setShelfOnlyOn(on) } },
                    cells = pageOf(einkTab).second,
                    listView = listView,
                    resetKey = einkTab + onlyActive + prefs.shelfSort,
                    cellView = cellView,
                    updates = { UpdateBlock(app, update, transfer) },
                )

                entries.isEmpty() -> Text(
                    "Книг пока нет. Книга - это папка с mp3 внутри; текст (fb2 или epub) и " +
                        "обложку клади туда же. Или найди книгу во Флибусте - глобус сверху.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )

                else -> Refreshable(
                    enabled = prefs.cloudReady,
                    refreshing = serverStatus == ServerLibrary.Status.Loading,
                    onRefresh = {
                        app.scope.launch { app.server.refresh() }
                        state.rescan()
                    },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.fillMaxSize()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalContentColor provides if (wood) WoodScheme.onSurface else MaterialTheme.colorScheme.onSurface,
                    ) {
                    LazyColumn(
                        Modifier.fillMaxSize().then(if (wood) Modifier.woodBackground(lamp = prefs.shelfLamp) else Modifier),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        item(key = "updates") { Box(Modifier.padding(horizontal = 16.dp)) { UpdateBlock(app, update, transfer) } }

                        // ------------------------------------ читаю (стопкой, как в Б - 29.11.2026)
                        if (nowBooks.isNotEmpty() || laterBooks.isNotEmpty()) {
                            item(key = "now") {
                                val list: @Composable () -> Unit = {
                                    if (nowBooks.isEmpty()) {
                                        Text(
                                            "За десять дней ничего не читано - отложенное ждёт по ссылке ниже.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 14.dp),
                                        )
                                    }
                                    NowList(
                                        app = app,
                                        books = nowBooks.take(NOW_MAX),
                                        total = nowBooks.size,
                                        later = laterBooks.size,
                                        progress = ::pr,
                                        pages = ::pagesFor,
                                        audio = { has(it).audio },
                                        eink = eink,
                                        onCard = { menuFor = entry(it) },
                                        onRead = { read(it) },
                                        onListen = { listen(it) },
                                        canRead = ::canRead,
                                        canListen = ::canListen,
                                        onLong = { quickFor = entry(it) },
                                        onMoreNow = { push(PAGE_NOW) },
                                        onLater = { push(PAGE_LATER) },
                                        modifier = Modifier.padding(bottom = 6.dp),
                                        shelves = wood,
                                    )
                                }
                                // На дереве - полочки из светлого дуба на стенке шкафа, по
                                // книге на каждой (30.11.2026; до того - витрина за стеклом).
                                if (wood) MaterialTheme(colorScheme = WoodScheme) { Box(Modifier.padding(horizontal = 16.dp)) { list() } }
                                else Box(Modifier.padding(horizontal = 16.dp)) { list() }
                            }
                        }

                        // ------------------------------------ своя полка устройства (П7)
                        if (onlyKeys.isNotEmpty()) {
                            item(key = "only") {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterChip(
                                        selected = prefs.shelfOnlyOn,
                                        onClick = { scope.launch { app.settings.setShelfOnlyOn(true) } },
                                        label = { Text("${prefs.shelfOnlyName} · ${allBooks.count(::inOnly)}") },
                                    )
                                    FilterChip(
                                        selected = !prefs.shelfOnlyOn,
                                        onClick = { scope.launch { app.settings.setShelfOnlyOn(false) } },
                                        label = { Text("Вся библиотека · ${allBooks.size}") },
                                    )
                                }
                            }
                        }

                        // ------------------------------------ ряды витрины
                        fun row(key: String, title: String, more: String?, onMore: (() -> Unit)?, list: List<ShelfCell>) {
                            if (list.isEmpty()) return
                            // На деревянной полке между книгами - вещи (ваза, очки, лего).
                            val shown = if (wood) withDecor(list, key, decorKinds) else list
                            // На дереве подпись - внутри секции шкафа: секция со своей
                            // стенкой едет вбок вместе с рядом.
                            if (!wood) item(key = "l:$key") {
                                ShelfLabel(title, more, onMore, Modifier.padding(horizontal = 16.dp))
                            }
                            item(key = "r:$key") {
                                val strip: @Composable () -> Unit = {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(if (spines) 0.dp else if (wood) 14.dp else 12.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        items(shown, key = { it.key }) { c ->
                                            cellView(c, if (spines || c is ShelfCell.Thing) Modifier else Modifier.width(if (wood) WOOD_BOOK else 106.dp))
                                        }
                                    }
                                }
                                val head: @Composable () -> Unit = { WoodLabel(title, more, onMore, Modifier.padding(horizontal = 16.dp)) }
                                if (spines) WoodRow(SPINE_FOOT, seed = key.hashCode(), header = head, ownWall = true) { strip() }
                                else if (wood) WoodRow(bookFoot(WOOD_BOOK), seed = key.hashCode(), header = head, ownWall = true) { strip() } else strip()
                            }
                        }
                        row("new", "Новое в библиотеке", "все", { push(PAGE_NEW) }, newBooks.take(ROW_MAX).map { ShelfCell.One(it) })
                        row(
                            "series", "Серии", "все ${seriesList.size}", { push(PAGE_SERIES) },
                            seriesList.take(ROW_MAX).map { (n, l) -> ShelfCell.Stack(n, l) },
                        )
                        categories.forEach { (name, list) ->
                            row("cat:$name", name, "${list.size}", { push("cat:$name") }, list.take(ROW_MAX).map { ShelfCell.One(it) })
                        }
                        row("done", "Прочитано", "${doneBooks.size}", { push(PAGE_DONE) }, doneBooks.take(ROW_MAX).map { ShelfCell.One(it) })

                        item(key = "all") {
                            FilledTonalButton(
                                onClick = { push(PAGE_ALL) },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                                // На дереве кнопка - табличка на стенке, с тенью; без неё - наклейка.
                                elevation = if (wood) androidx.compose.material3.ButtonDefaults.filledTonalButtonElevation(defaultElevation = 4.dp, pressedElevation = 1.dp)
                                else androidx.compose.material3.ButtonDefaults.filledTonalButtonElevation(),
                            ) {
                                Icon(Glyphs.LibraryBooks, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Вся библиотека · ${base.size}")
                            }
                        }
                    }
                    }
                    }
                }
            }
        }
    }

    // «О книге» из меню читалки: карточка открывается сразу, как найдётся книга.
    LaunchedEffect(cardRequest, entryOf) {
        val id = cardRequest ?: return@LaunchedEffect
        entryOf[id]?.let { menuFor = it; onCardShown() }
    }

    quickFor?.let { e ->
        QuickSheet(app, e.book, quickOf(e)) { quickFor = null }
    }

    if (serverDetails) {
        AlertDialog(
            onDismissRequest = { serverDetails = false },
            title = { Text("Домашняя библиотека") },
            text = {
                ServerNote(app, serverNote(index, serverStatus) ?: "Библиотека на связи.", index, serverStatus, prefs, {
                    serverDetails = false; onSettings()
                }, { serverDetails = false; onCloud() })
            },
            confirmButton = { TextButton(onClick = { serverDetails = false }) { Text("OK") } },
        )
    }

    menuFor?.let { picked ->
        // Карточка живёт, пока на неё смотрят: книга могла докачаться или
        // лишиться копии - берём свежую запись полки, а не ту, что тапнули.
        val e = entryOf[picked.book.id] ?: picked
        val book = e.book
        val sb = e.server
        val idx = index
        val down = downloading(e)
        val v = verdictOf(e)
        val p = progressOf(app, book)
        val target = e.local ?: book
        BookCard(
            app = app,
            entry = e,
            progress = p,
            has = has(book),
            where = whereLine(e, v, uploads[e.local?.phoneKey], down, library),
            series = seriesOf(book),
            places = placesOf(app, book),
            onBack = { menuFor = null },
            onSeries = { name -> menuFor = null; searching = false; push("ser:$name") },
            onListen = if (canListen(book)) { { menuFor = null; listen(book) } } else null,
            onRead = if (canRead(book)) { { menuFor = null; read(book) } } else null,
            onRemind = if (p.canRemind) { { menuFor = null; remind(target) } } else null,
            onGuide = if (canRead(book)) { { menuFor = null; guard(target) { onGuide(target) } } } else null,
            onNote = { n ->
                menuFor = null
                state.jumpTo(n.start)
                onRead(target)
            },
            onShelve = when {
                p.now -> { { state.setShelved(book.id, true) } }
                p.later -> { { state.returnToNow(book.id) } }
                else -> null
            },
            onFinished = { on -> state.setFinished(book.id, on) },
            onMini = { n -> menuFor = null; onMini(n) },
            removedNote = v?.takeIf { it.removed }?.note,
            onRemoveLibrary = if (sb != null && idx != null) {
                { alsoPhone -> menuFor = null; state.removeFromLibrary(book, e.local, alsoPhone) }
            } else null,
            voice = if (app.nightVoice.canOrder(book)) { { VoiceOrderBlock(app, book) } } else null,
            onTalk = if (book.hasText && (p.done || p.started)) { { menuFor = null; onTalk(target) } } else null,
            // Скачать - что можно: целиком, только текст, докачать звук.
            downloads = if (sb == null || idx == null || down != null) emptyList() else buildList {
                when (e.copy) {
                    Copy.NONE -> {
                        add("Скачать целиком · ${formatBytes(sb.audioBytes + sb.textBytes)}" to {
                            app.cloudBooks.download(sb.folder, idx.booksDir)
                        })
                        if (sb.mainText != null && sb.audio.isNotEmpty()) {
                            add("Только текст · ${formatBytes(sb.textBytes)}, звук потоком" to {
                                app.cloudBooks.downloadText(idx, sb)
                            })
                        }
                    }
                    Copy.TEXT -> if (sb.audio.isNotEmpty()) {
                        add("Докачать звук · ${formatBytes(sb.audioBytes)}" to {
                            app.cloudBooks.download(sb.folder, idx.booksDir, into = e.local)
                        })
                    }
                    Copy.FULL -> {}
                }
            },
            downloadBusy = transfer?.finished == false && down == null,
            onStopDownload = if (down != null) { { app.cloudBooks.cancel() } } else null,
            // Облако без библиотеки (Яндекс.Диск) - выгрузить можно рукой; в
            // домашнюю библиотеку книга с телефона уезжает сама, по сверке.
            onUpload = if (prefs.cloudReady && idx == null && e.local?.onPhone == true && !book.streams) {
                { app.cloudBooks.upload(e.local) }
            } else null,
            onDeletePhone = if (e.local?.onPhone == true) { { deleteAsk = e } } else null,
        )
    }

    deleteAsk?.let { e ->
        val local = e.local ?: return@let
        DeleteDialog(
            book = local,
            onServer = e.server != null,
            loses = verdictOf(e)?.need.orEmpty(),
            // Книги без библиотеки после удаления нет вовсе - карточка с ней закрывается.
            onConfirm = { deleteAsk = null; if (e.server == null) menuFor = null; state.deleteFromPhone(local) },
            onClose = { deleteAsk = null },
        )
    }
}

/** Страницы полки за витриной. */
private const val PAGE_ALL = "all"
private const val PAGE_NOW = "now"
private const val PAGE_LATER = "later"
private const val PAGE_NEW = "new"
private const val PAGE_DONE = "done"
private const val PAGE_SERIES = "series"

/** Книг в ряду витрины: дальше - «все». */
private const val ROW_MAX = 14

/** Ширина книги на деревянной полке - крупнее обычной плитки (владелец: «книжки слишком маленькие»). */
private val WOOD_BOOK = 122.dp

/** Книг в «Читаю» на главной: остальные - ссылкой «ещё N начатых». */
private const val NOW_MAX = 4

/** Самая узкая плитка сетки: на телефоне выходит три в ряд, на раскрытом - пять-шесть. */
private val TILE_MIN = 104.dp

/** Строка списка не уже этого: на телефоне одна колонка, на раскрытом - две. */
private val ROW_MIN = 330.dp

/** Сетка страницы на телефоне: плитки или строки, заголовки групп - во всю ширину. */
@Composable
private fun ShelfGrid(cells: List<ShelfCell>, listView: Boolean, cellView: @Composable (ShelfCell, Modifier) -> Unit, modifier: Modifier) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (listView) ROW_MIN else TILE_MIN),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(if (listView) 10.dp else 18.dp),
    ) {
        items(cells, key = { it.key }, span = { if (it is ShelfCell.Head) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { c ->
            cellView(c, Modifier)
        }
    }
}

/** Сетка страницами на электронной бумаге (П8): ряды по ширине экрана. */
@Composable
private fun EinkShelf(
    cells: List<ShelfCell>,
    listView: Boolean,
    resetKey: Any,
    modifier: Modifier,
    cellView: @Composable (ShelfCell, Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val cols = if (listView) (maxWidth / ROW_MIN).toInt().coerceAtLeast(1) else (maxWidth / TILE_MIN).toInt().coerceIn(3, 8)
        val tileW = (maxWidth - 12.dp * (cols - 1)) / cols
        val rowH = if (listView) 84.dp else tileW / COVER_RATIO + 78.dp
        PagedShelf(cells, cols, rowH, resetKey, Modifier.fillMaxSize(), cellView)
    }
}

/**
 * Полка на электронной бумаге - стопка Б страницами: книга, которую читаешь,
 * вкладки (Читаю, Все, Новые, Прочитано, Отложено, Серии, категории), своя
 * полка устройства чипом и сетка без прокрутки.
 *
 * Сверху - книги «Читаю сейчас» по одной, стрелками влево-вправо (06.12.2026):
 * карточка была одна, и наверху стояла книга, которую читают детям, а своя
 * лежала во вкладке «Читаю» - за ней приходилось лезть каждый раз. Стрелки,
 * а не лента: e-ink прокрутку рисует шлейфом, а кнопка перерисовывает
 * карточку одним кадром.
 */
@Composable
private fun EinkHome(
    app: SlushalkaApp,
    heroes: List<Book>,
    progress: (Book) -> Progress,
    canListen: (Book) -> Boolean,
    canRead: (Book) -> Boolean,
    onCard: (Book) -> Unit,
    onRead: (Book) -> Unit,
    onListen: (Book) -> Unit,
    tabs: List<Pair<String, String>>,
    tab: String,
    onTab: (String) -> Unit,
    only: Pair<String, Boolean>?,
    onOnly: (Boolean) -> Unit,
    cells: List<ShelfCell>,
    listView: Boolean,
    resetKey: Any,
    cellView: @Composable (ShelfCell, Modifier) -> Unit,
    updates: @Composable () -> Unit,
) {
    // Какую книгу листнули - по ключу, а не по номеру: порядок «Читаю» идёт по
    // времени чтения и может смениться, пока полка открыта.
    var heroId by remember { mutableStateOf<String?>(null) }
    val hero = heroes.firstOrNull { it.id == heroId } ?: heroes.firstOrNull()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        updates()
        if (hero != null) {
            if (heroes.size > 1) {
                val at = heroes.indexOf(hero)
                // По кругу: с последней вправо - снова первая, одной кнопкой обойти все.
                fun step(d: Int) { heroId = heroes[(at + d + heroes.size) % heroes.size].id }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Читаю сейчас", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { step(-1) }) { Icon(Glyphs.ChevronLeft, contentDescription = "Предыдущая книга") }
                    Text("${at + 1} из ${heroes.size}", style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { step(1) }) { Icon(Glyphs.ChevronRight, contentDescription = "Следующая книга") }
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
            HeroCard(
                app, hero, progress(hero), eink = true,
                canListen = canListen(hero), canRead = canRead(hero),
                onCard = { onCard(hero) }, onRead = { onRead(hero) }, onListen = { onListen(hero) }, onRemind = null,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (only != null) {
                FilterChip(selected = only.second, onClick = { onOnly(!only.second) }, label = { Text(only.first) })
            }
            tabs.forEach { (k, label) ->
                FilterChip(selected = tab == k, onClick = { onTab(k) }, label = { Text(label) })
            }
        }
        if (cells.isEmpty()) {
            Text("Здесь пока пусто.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
        } else {
            EinkShelf(cells, listView, resetKey, Modifier.weight(1f), cellView)
        }
    }
}

/** Новая версия и оборвавшаяся передача - сверху полки, одной строкой каждая. */
@Composable
private fun UpdateBlock(
    app: SlushalkaApp,
    update: ru.zf.slushalka.update.Updater.Status?,
    transfer: ru.zf.slushalka.data.CloudBooks.Transfer?,
) {
    val scope = rememberCoroutineScope()
    Column {
        (update as? ru.zf.slushalka.update.Updater.Status.Ready)?.let { ready ->
            Spacer(Modifier.height(8.dp))
            UpdateCard(ready.update.versionName) { scope.launch { app.updater.downloadAndInstall(ready.update) } }
        }
        (update as? ru.zf.slushalka.update.Updater.Status.Downloading)?.let { d ->
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text("Качаю новую версию: ${d.percent}%", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { d.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
        // Доля скачивания - на обложке; сюда - только оборвавшееся: его видно и после.
        transfer?.takeIf { it.error != null }?.let { tr ->
            Spacer(Modifier.height(8.dp))
            TransferCard(app, tr)
        }
    }
}

/** Плитки или список - значок того, во что переключит. */
@Composable
private fun LayoutButton(listView: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(if (listView) Glyphs.GridView else Glyphs.ViewList, contentDescription = if (listView) "Плитками" else "Списком")
    }
}

/**
 * Поиск лупой (П5): книги полки строками по мере набора, а под ними - тот же
 * запрос во Флибусте одним касанием. Раньше было два значка для двух поисков.
 */
@Composable
private fun SearchResults(
    app: SlushalkaApp,
    query: String,
    found: List<Book>,
    progress: (Book) -> Progress,
    audio: (Book) -> Boolean,
    eink: Boolean,
    onBook: (Book) -> Unit,
    onLong: (Book) -> Unit,
    onFlibusta: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (query.isBlank()) {
            item {
                Text(
                    "Ищет по названию, автору и серии - по всей библиотеке. Чего нет - найдётся во Флибусте.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }
        if (found.isEmpty()) {
            item { Text("На полке такого нет.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            item { Text("На полке · ${found.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(found, key = { it.id }) { b ->
            ShelfRow(app, b, progress(b), audio(b), null, eink, onClick = { onBook(b) }, onLongClick = { onLong(b) })
        }
        item {
            Card(
                onClick = onFlibusta,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyphs.TravelExplore, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Искать во Флибусте", style = MaterialTheme.typography.titleSmall)
                        Text("«${query.trim()}» - скачается на эту же полку", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Glyphs.ChevronRight, contentDescription = null)
                }
            }
        }
    }
}

/** Строка о библиотеке под шапкой: текст и беда ли это; null - сказать нечего. */
private fun serverLine(index: ServerLibrary.Index?, status: ServerLibrary.Status): Pair<String, Boolean>? = when {
    status == ServerLibrary.Status.Missing -> "На сервере нет оглавления библиотеки · подробнее" to true
    status is ServerLibrary.Status.Failed ->
        if (index != null) "Нет связи с библиотекой · оглавление ${formatAgo(index.fetchedAt)}" to true
        else "Библиотека не открылась · ${status.message}" to true
    index == null -> "Читаю оглавление библиотеки…" to false
    index.books.isEmpty() -> "В библиотеке пока пусто" to false
    else -> null
}

/** Что у книги на телефоне: ничего, целиком или текст со звуком с сервера. */
internal enum class Copy { NONE, FULL, TEXT }

/** Книга на полке: что показывать и открывать, она на сервере и своя копия, если есть. */
internal class ShelfEntry(val book: Book, val server: ServerLibrary.ServerBook?, val local: Book?) {
    val copy: Copy
        get() {
            val l = local?.takeIf { it.onPhone } ?: return Copy.NONE
            val serverAudio = server?.audio?.isNotEmpty() == true
            return if (serverAudio && (l.streams || !l.hasAudio)) Copy.TEXT else Copy.FULL
        }
}

/** Где книга - строкой в окне книги. */
private fun whereLine(
    e: ShelfEntry,
    v: ru.zf.slushalka.data.ShelfSync.Verdict?,
    up: Float?,
    down: Float?,
    library: Boolean,
): String? = when {
    !library -> null
    down != null -> "Качается на телефон: ${(down * 100).toInt()}%."
    up != null -> "Выгружается в библиотеку: ${(up * 100).toInt()}%."
    e.server == null && v != null && "book" in v.need -> "Выгрузится в библиотеку сама - по Wi-Fi."
    e.server == null && v?.unknown == true -> "Только на телефоне: библиотека её пока не узнала."
    e.server == null -> "На телефоне; библиотека о ней ещё не знает."
    e.copy == Copy.FULL -> "Скачана на телефон."
    e.copy == Copy.TEXT -> "На телефоне текст, звук - с сервера."
    else -> "Не скачана: слушать и читать - с сервера."
}

/** Что сказать над книгами библиотеки: грузится, нет оглавления, сервер не ответил. */
@Composable
private fun ServerNote(
    app: SlushalkaApp,
    note: String,
    index: ServerLibrary.Index?,
    serverStatus: ServerLibrary.Status,
    prefs: Settings.Prefs,
    onSettings: () -> Unit,
    onCloud: () -> Unit,
) {
    Column {
        Text(
            note,
            style = MaterialTheme.typography.bodyMedium,
            color = if (serverStatus is ServerLibrary.Status.Failed) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (index == null && serverStatus == ServerLibrary.Status.Loading) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val trouble = serverStatus == ServerLibrary.Status.Missing ||
            serverStatus is ServerLibrary.Status.Failed
        if (trouble) {
            // Куда ходили - видно сразу: чаще всего дело в адресе.
            Text(
                "Облако: ${prefs.cloudUrl.substringAfter("://").trimEnd('/')}, папка " +
                    (if (prefs.cloudAtRoot) "корень сервера" else "«${prefs.cloudDir}»"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val home = prefs.cloudUrl.trimEnd('/').equals(Settings.HOME_LIBRARY_URL, ignoreCase = true) &&
            prefs.cloudAtRoot
        Column {
            // Облако смотрит не туда - одним тапом на домашнюю
            // библиотеку: адрес и корень, логин и пароль прежние.
            if (trouble && !home) {
                TextButton(onClick = {
                    app.scope.launch {
                        app.settings.setCloudUrl(Settings.HOME_LIBRARY_URL)
                        app.settings.setCloudDir(Settings.ROOT_DIR)
                        app.server.forget()
                        // Снимок настроек догоняет запись не мгновенно:
                        // без ожидания запрос ушёл бы на прежний адрес.
                        app.settings.flow.first {
                            it.cloudUrl == Settings.HOME_LIBRARY_URL && it.cloudAtRoot
                        }
                        app.server.refresh()
                    }
                }) { Text("Подключить домашнюю библиотеку") }
            }
            if (trouble) TextButton(onClick = onSettings) { Text("Настройки") }
            if (serverStatus == ServerLibrary.Status.Missing) {
                TextButton(onClick = onCloud) { Text("Книги облака") }
            }
        }
    }
}

/** Строка о библиотеке над полкой; null - сказать нечего. */
private fun serverNote(index: ServerLibrary.Index?, status: ServerLibrary.Status): String? = when {
    status == ServerLibrary.Status.Missing ->
        "На сервере нет оглавления index.json - это не домашняя библиотека. Книги этого облака - " +
            "на экране «Облако»; для библиотеки в настройках облака нужна папка «корень сервера»."
    status is ServerLibrary.Status.Failed ->
        if (index != null) "Библиотека не обновилась: ${status.message}. Показываю оглавление, " +
            "взятое ${formatAgo(index.fetchedAt)}."
        else "Библиотека не открылась: ${status.message}."
    index == null -> "Читаю оглавление библиотеки…"
    index.books.isEmpty() -> "В библиотеке пока пусто."
    else -> null
}

/** Потянуть вниз - обновить. Где не нужно (телефонная полка, e-ink), просто коробка. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Refreshable(
    enabled: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (enabled) {
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = modifier,
        ) { content() }
    } else {
        Box(modifier) { content() }
    }
}

@Composable
private fun NoticeBar(text: String, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onClose) { Text("OK") }
    }
}

/**
 * Где книга по пути: сколько пройдено (звуком или глазами), когда трогали,
 * есть ли что напоминать.
 */
internal data class Progress(
    val share: Float,
    val started: Boolean,
    val done: Boolean,
    val touchedAt: Long,
    /** Есть текст и уже пройдено достаточно, чтобы пересказ имел смысл. */
    val canRemind: Boolean,
    /** Отложена рукой и с тех пор не тронута (П2). */
    val shelved: Boolean = false,
    /** Сколько на самом деле читали и слушали недавно, со всех своих устройств. */
    val time: BookTime = BookTime(),
    /** Отмечена «Читаю детям» - вечером она первая. */
    val kids: Boolean = false,
    /**
     * Следующая книга серии после только что дочитанной - название дочитанной
     * (06.12.2026, [withSeries]). Такая стоит в «Читаю», даже не начатая.
     */
    val after: String? = null,
) {
    /**
     * В «Читаю сейчас»: начата, не отложена, и её правда читали или слушали
     * за последние десять дней - хоть пару минут - или открывали в эти двое
     * суток. До 06.12.2026 хватало любого касания места за месяц: открытая на
     * минуту книга висела в «Читаю» месяц, и переезд папок «трогал» сразу
     * десяток. Брошенная уходит в «Отложено» сама - иначе «В процессе»
     * превращается в кладбище (на Pixel - 41 место, многие на минуту).
     * Плюс следующая книга серии после дочитанной ([after], [withSeries]).
     */
    val now: Boolean
        get() = !shelved && (after != null || started && fresh)

    /** Правда читали или слушали за десять дней - хоть пару минут - или открывали в эти двое суток. */
    val fresh: Boolean
        get() = time.total >= Recent.GLANCE_MS || touchedAt > System.currentTimeMillis() - Recent.TWO_DAYS

    /** «Отложено»: начата, но отложена рукой или десять дней не читалась. */
    val later: Boolean get() = started && !now

    companion object {
        /**
         * По весу: минуты чтения, где каждые сутки давности вдвое легче
         * ([Recent.of]); открытые и не читанные - в конце, свежие раньше.
         */
        val ByWeight: Comparator<Progress> =
            compareByDescending<Progress> { it.time.weight }.thenByDescending { it.touchedAt }

        /**
         * Порядок «Читаю сейчас» (06.12.2026). Всё по весу ([ByWeight]), а первое
         * место - по времени суток. Владелец: «до 9:00 в "Читаю" сейчас надо
         * показывать ту книгу, в которой я провёл больше всего времени последнее
         * время… а в 9:00 вечера будет вылезать книжка первая с детьми каждый
         * день». Днём первой встаёт самая весомая своя книга - если её правда
         * читали ([Recent.LEAD_MS]): детская, которую читают каждый вечер,
         * иначе набирает больше всех и закрывает собой свою. Вечером
         * ([Recent.isEvening]) первой - детская («Читаю детям»), самая весомая
         * из них, читали её на днях или нет: отметка - уже намерение.
         */
        fun <T> nowOrder(items: List<T>, pr: (T) -> Progress, evening: Boolean): List<T> {
            val sorted = items.sortedWith(compareBy(ByWeight, pr))
            val lead = sorted.firstOrNull {
                val p = pr(it)
                if (evening) p.kids else !p.kids && p.time.weight >= Recent.LEAD_MS
            } ?: return sorted
            return listOf(lead) + sorted.filter { it !== lead }
        }

        /**
         * Дочитал книгу серии - следующая встаёт в «Читаю» сама (06.12.2026).
         * Владелец про сына: «он любит очень читать сериями… когда он
         * дочитывает, ему Литрес обычно предлагал: "Начнём читать следующую?"».
         * До того дочитанная (с 98%) просто пропадала из «Читаю», и у сына на
         * последних страницах книги серии полка оказалась пустой.
         *
         * Дочитанная, которую читали в эти десять дней ([fresh]), отдаёт
         * следующей ([SeriesNext]) своё место: вес для порядка и отметку «Читаю
         * детям» - серию, начатую с детьми, и дальше читают с ними. Отложенную
         * рукой не трогаем. Начнёт её читать - она в «Читаю» уже сама по себе,
         * а через десять дней без чтения уйдёт, как любая.
         */
        fun withSeries(books: List<Book>, progress: Map<String, Progress>): Map<String, Progress> {
            val done = { b: Book -> progress[b.id]?.done == true }
            val prev = HashMap<String, Book>()
            for (b in books) {
                val p = progress[b.id] ?: continue
                if (!p.done || !p.fresh) continue
                val next = SeriesNext.of(b, books, done) ?: continue
                val q = progress[next.id] ?: continue
                if (q.shelved) continue
                // Две дочитанные ведут к одной - место отдаёт свежая.
                val was = prev[next.id]
                if (was == null || p.touchedAt > (progress[was.id]?.touchedAt ?: 0L)) prev[next.id] = b
            }
            if (prev.isEmpty()) return progress
            val out = HashMap(progress)
            for ((id, b) in prev) {
                val q = progress.getValue(id)
                val p = progress.getValue(b.id)
                out[id] = q.copy(
                    after = b.title,
                    time = BookTime(maxOf(q.time.total, p.time.total), maxOf(q.time.weight, p.time.weight)),
                    kids = q.kids || p.kids,
                )
            }
            return out
        }
    }
}

internal fun progressOf(app: SlushalkaApp, book: Book, recent: Map<String, BookTime>? = null): Progress {
    val st = app.state.stateOf(book.id)
    val share = when {
        book.hasAudio && book.totalMs > 0 -> (st.absMs.toFloat() / book.totalMs).coerceIn(0f, 1f)
        else -> st.readShare
    }
    // Дочитанной книга без записи считается у последних двух процентов:
    // последняя страница - часто примечания и выходные данные, их не листают.
    val done = st.finished || share >= 0.98f
    val started = !done && (st.absMs > 60_000 || st.readChar > Settings.PAGE_CHARS || share > 0.01f)
    return Progress(
        share = share,
        started = started,
        done = done,
        touchedAt = st.updatedAt,
        canRemind = book.hasText && (st.absMs > 5 * 60_000 || st.readChar > 3 * Settings.PAGE_CHARS),
        shelved = st.shelved,
        time = (recent ?: app.journal.recent())[book.id] ?: BookTime(),
        kids = st.kids,
    )
}

/** Название для порядка: кавычки и скобки впереди не в счёт, «2» раньше «10». */
private val TitleOrder = Comparator<Book> { a, b ->
    ru.zf.slushalka.library.NaturalOrder.compare(
        a.title.trimStart { !it.isLetterOrDigit() },
        b.title.trimStart { !it.isLetterOrDigit() },
    )
}

/**
 * Порядок полки.
 * - Добавленные (заводской): что легло на полку позже - выше; дата
 *   неизвестна - в конце, по названию.
 * - Открытые недавно: что открывали, по свежести; нетронутые - за ними по
 *   названию.
 * - По названию.
 * - По автору: по фамилии, у одного автора - серии по номерам, потом
 *   остальное по названию; книги без автора - в конце.
 */
private fun shelfOrder(
    sort: String,
    progress: Map<String, Progress>,
    series: (Book) -> BookMeta.Series?,
    surname: (Book) -> String,
    added: (Book) -> Long,
): Comparator<Book> = when (sort) {
    Settings.SORT_RECENT -> compareBy<Book>(
        { progress.getValue(it.id).touchedAt <= 0L },
        { -progress.getValue(it.id).touchedAt },
    ).then(TitleOrder)
    Settings.SORT_TITLE -> TitleOrder
    Settings.SORT_AUTHOR -> compareBy<Book>(
        { surname(it).isBlank() },
        { surname(it).lowercase() },
        { it.author.lowercase() },
        { series(it) == null },
        { series(it)?.name?.let(BookMeta::key).orEmpty() },
        { BookMeta.order(series(it)?.number) },
    ).then(TitleOrder)
    else -> compareBy<Book>(
        { added(it) <= 0L },
        { -added(it) },
    ).then(TitleOrder)
}

/** «10 книг · прочитано 3 · в процессе 1». */
private fun groupNote(books: List<Book>, progress: Map<String, Progress>): String {
    val done = books.count { progress[it.id]?.done == true }
    val now = books.count { progress[it.id]?.started == true }
    return listOfNotNull(
        booksWord(books.size, "").trim(),
        if (done > 0) "прочитано $done" else null,
        if (now > 0) "в процессе $now" else null,
    ).joinToString(" · ")
}

/** Порядок и группы: один значок, в меню - два раздела с галочкой у выбранного. */
@Composable
private fun SortButton(sort: String, group: String, onSort: (String) -> Unit, onGroup: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Glyphs.Sort, contentDescription = "Порядок: " + Settings.sortLabel(sort) + ", " + Settings.groupLabel(group))
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun section(title: String) = Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            @Composable
            fun option(label: String, checked: Boolean, onClick: () -> Unit) =
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = {
                        if (checked) Icon(androidx.compose.material.icons.Icons.Default.Check, contentDescription = null)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = {
                        open = false
                        onClick()
                    },
                )

            section("Порядок")
            Settings.SORTS.forEach { v -> option(Settings.sortLabel(v), v == sort) { onSort(v) } }
            androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp))
            section("Группы")
            Settings.GROUPS.forEach { v -> option(Settings.groupLabel(v), v == group) { onGroup(v) } }
        }
    }
}

private fun booksWord(n: Int, where: String): String {
    val tail = n % 100
    val one = n % 10
    val word = when {
        tail in 11..14 -> "книг"
        one == 1 -> "книга"
        one in 2..4 -> "книги"
        else -> "книг"
    }
    return "$n $word $where"
}

@Composable
private fun Welcome(onPickTree: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Где книги?", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(12.dp))
            Text(
                "Выбери папку на телефоне, в которой будут лежать книги. Удобнее всего завести " +
                    "папку Books в Downloads: туда же будут ложиться книги из Флибусты, и всё " +
                    "видно в одном месте. Каждая книга - своя папка: mp3 внутри, рядом обложка " +
                    "и текст в fb2 или epub.\n\n" +
                    "Всё читается прямо оттуда, ничего никуда не копируется.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            TextButton(onClick = onPickTree) { Text("Выбрать папку") }
        }
    }
}

@Composable
private fun BusyBar(text: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

/**
 * Название для глаз: «1 - Этюд в багровых тонах» - «Этюд в багровых тонах». Номер серии сервер
 * ставит в имя папки, чтобы серия шла по порядку, а на полке он и так стоит рядом («№1»).
 */
internal fun shownTitle(title: String): String =
    title.replace(Regex("^\\d{1,3}\\s*[-–—.]\\s+"), "").ifBlank { title }

/** Что в книге есть: текст, звук ([machine] - озвучено нейросетью), разбор сервера. */
internal data class Contents(val text: Boolean, val audio: Boolean, val machine: Boolean, val razbor: Boolean)

/** Полоска пройденного по нижнему краю обложки: видно с первого взгляда, не читая цифр. */
@Composable
internal fun ProgressStrip(share: Float, modifier: Modifier, height: androidx.compose.ui.unit.Dp) {
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(Color.Black.copy(alpha = 0.35f)),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(share.coerceIn(0.02f, 1f))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/**
 * «Озвучить нейросетью» в карточке книги без звука. Пока сервер ведёт заказ -
 * вместо кнопки его статус (раз в минуту, пока карточка открыта). Новый заказ
 * - в два нажатия: первое читает текст и показывает прикидку (часы звука,
 * ночи, цена правки), второе заказывает. «Повторить» после ошибки и заказ
 * поверх замолчавшего - сразу: прикидку уже видели, сервер продолжит с того
 * же куска.
 */
@Composable
internal fun VoiceOrderBlock(app: SlushalkaApp, book: Book) {
    val orders by app.nightVoice.orders.collectAsState()
    val order = orders[ServerLibrary.folderKey(book.folderName)]
    val scope = rememberCoroutineScope()
    var estimate by remember(book.id) {
        mutableStateOf(app.texts.cached(book.id)?.let { NightVoice.estimate(it.length) })
    }
    var noEstimate by remember(book.id) { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(book.id) {
        var o = app.nightVoice.orderOf(book)
        while (o?.alive == true) {
            kotlinx.coroutines.delay(60_000)
            o = app.nightVoice.orderOf(book)
        }
        // Готово, а в оглавлении глав ещё нет - взять свежее: книга станет аудиокнигой.
        if (o?.doneOk == true) app.scope.launch { app.server.refresh() }
    }
    fun place() {
        busy = true
        error = null
        scope.launch {
            app.nightVoice.order(book).onFailure { error = it.message ?: "Не вышло заказать" }
            busy = false
        }
    }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Spacer(Modifier.height(6.dp))
    val o = order
    when {
        o != null && o.alive -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyphs.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp), tint = dim)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(o.line, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Нейросетью на сервере · заказал ${o.who}" +
                        (if (o.hours > 0) " · ≈ ${String.format(java.util.Locale.forLanguageTag("ru"), "%.1f", o.hours)} ч звука" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = dim,
                )
            }
        }
        o != null && o.doneOk -> Text(
            "Озвучено нейросетью - главы появятся в библиотеке через минуту.",
            style = MaterialTheme.typography.bodySmall,
            color = dim,
        )
        else -> {
            if (o?.failed == true) {
                Text(o.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (o?.silent == true) {
                Text(
                    "Заказ озвучки от ${formatDate(o.at)} молчит дольше шести часов. Можно заказать заново - " +
                        "сервер продолжит с того же места.",
                    style = MaterialTheme.typography.bodySmall,
                    color = dim,
                )
            }
            val again = o?.failed == true || o?.silent == true
            val est = estimate
            FilledTonalButton(
                onClick = {
                    when {
                        again || est != null || noEstimate -> place()
                        else -> {
                            preparing = true
                            scope.launch {
                                val tree = app.state.treeOf(book)
                                val text = tree?.let { runCatching { app.texts.textFor(it, book) }.getOrNull() }
                                if (text != null) estimate = NightVoice.estimate(text.length) else noEstimate = true
                                preparing = false
                            }
                        }
                    }
                },
                enabled = !busy && !preparing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Glyphs.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        preparing -> "Читаю текст для прикидки…"
                        busy -> "Кладу заказ…"
                        o?.failed == true -> "Повторить озвучку"
                        o?.silent == true -> "Заказать озвучку заново"
                        est != null -> "Заказать озвучку · ≈ " +
                            String.format(java.util.Locale.forLanguageTag("ru"), "%.1f", est.usd) + " $"
                        noEstimate -> "Заказать озвучку"
                        else -> "Озвучить нейросетью"
                    },
                )
            }
            when {
                est != null && !again -> Text(est.caption, style = MaterialTheme.typography.bodySmall, color = dim)
                noEstimate && !again -> Text(
                    "Прикинуть не вышло - текст не прочитался. Сервер озвучит и так: ночью, сам.",
                    style = MaterialTheme.typography.bodySmall,
                    color = dim,
                )
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Строка «где я» в меню книги: что и когда. */
internal data class PlaceLine(val text: String)

/**
 * Свои места в книге: где слушал и где читал, каждое со своим временем, - чтобы
 * было видно, что место не сбилось. Только свои: места у каждого личные.
 */
internal fun placesOf(app: SlushalkaApp, book: Book): List<PlaceLine> {
    val st = app.state.stateOf(book.id)
    return listOfNotNull(
        if (st.listenAt > 0 && book.hasAudio) {
            "Слушал до ${formatClock(st.absMs)}" +
                (if (book.totalMs > 0) " (${(st.absMs * 100 / book.totalMs).toInt()}%)" else "") +
                ", ${formatAgo(st.listenAt)}"
        } else null,
        if (st.readChar >= 0 && st.readAt > 0) {
            "Читал стр. ${ru.zf.slushalka.data.PageCounts.pageOf(book.id, st.readChar, st.textChars).first}" +
                (if (st.textChars > 0) " (${(st.readChar * 100L / st.textChars).toInt()}%)" else "") +
                ", ${formatAgo(st.readAt)}"
        } else null,
    ).map(::PlaceLine)
}

/**
 * Удалить с телефона. Книга библиотеки уходит только копией: на полке она
 * остаётся, пропадает значок телефона. Чего у сервера нет из этой копии
 * (живой звук, текст) - пропадёт, и это сказано до кнопки; книга только с
 * телефона пропадает насовсем.
 */
@Composable
private fun DeleteDialog(book: Book, onServer: Boolean, loses: Set<String>, onConfirm: () -> Unit, onClose: () -> Unit) {
    val lost = when {
        !onServer -> null
        "audio" in loses && "text" in loses -> "звук и текст"
        "audio" in loses -> "звук"
        "text" in loses -> "текст"
        else -> null
    }
    val forever = !onServer || lost != null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Удалить с телефона?") },
        text = {
            Text(
                when {
                    !onServer -> "Этой книги в библиотеке нет: «${book.title}» удалится насовсем, вернуть её будет " +
                        "неоткуда. Место, вопросы и заметки останутся в приложении."
                    lost != null -> "В библиотеке нет того, что лежит в этой копии: $lost. Удалишь - $lost пропадёт; " +
                        "подожди, пока телефон сам доложит его на сервер (по Wi-Fi). Место, вопросы и заметки не пропадут."
                    else -> "Копия «${book.title}» удалится с телефона, книга останется на полке - её можно " +
                        "слушать с сервера или скачать снова. Место, вопросы и заметки не пропадут."
                }
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(if (forever) "Удалить насовсем" else "Удалить", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Оставить") } },
    )
}

/** «Есть новая версия» - одна кнопка, дальше система сама поставит поверх. */
@Composable
private fun UpdateCard(versionName: String, onUpdate: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Есть новая версия $versionName",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUpdate) { Text("Обновить") }
        }
    }
}

/**
 * Кнопка карниза шириной [width]: рядом с люстрой уже обычной (см.
 * [barButtonWidth]), высота - прежние 48 dp. На дереве у значка мягкая тень
 * вниз ([shade]) - светлый значок на орехе и на люстре читается и стоит
 * объёмно, как буквы названия. [glyph] рисует значок цветом и модификатором.
 */
@Composable
private fun BarButton(
    width: androidx.compose.ui.unit.Dp,
    shade: Boolean,
    label: String,
    onClick: () -> Unit,
    glyph: @Composable (Color, Modifier) -> Unit,
) {
    Box(
        Modifier
            .width(width)
            .height(48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // Тень - три полупрозрачные копии со сдвигом, а не размытие: `blur` -
        // слой RenderEffect на каждый значок, на эмуляторе с ним падала графика.
        if (shade) {
            glyph(Color.Black.copy(alpha = 0.28f), Modifier.offset(x = (-0.7).dp, y = 1.6.dp))
            glyph(Color.Black.copy(alpha = 0.28f), Modifier.offset(x = 0.7.dp, y = 1.6.dp))
            glyph(Color.Black.copy(alpha = 0.22f), Modifier.offset(y = 2.6.dp))
        }
        glyph(androidx.compose.material3.LocalContentColor.current, Modifier)
    }
}
