package ru.zf.slushalka

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ru.zf.slushalka.data.Saf
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.ui.AskSheet
import ru.zf.slushalka.ui.CatalogScreen
import ru.zf.slushalka.ui.LibraryScreen
import ru.zf.slushalka.ui.PlayerScreen
import ru.zf.slushalka.ui.ReaderScreen
import ru.zf.slushalka.ui.SettingsScreen
import ru.zf.slushalka.ui.SlushalkaTheme
import ru.zf.slushalka.ui.StatsScreen
import ru.zf.slushalka.ui.TalkSheet
import ru.zf.slushalka.widget.ContinueWidget

enum class Screen { LIBRARY, PLAYER, READER, SETTINGS, CATALOG, STATS, CLOUD }

class MainActivity : ComponentActivity() {

    private val app get() = application as SlushalkaApp

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { app.state.onTreePicked(it) }
    }

    /** Ещё одна папка библиотеки - к главной. */
    private val pickExtraTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { app.state.onExtraTreePicked(it) }
    }

    private val askPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Тап по виджету «Продолжить»: открыть последнюю книгу, минуя полку. */
    private val continueAsked = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** «Спросить голосом» из шторки или с виджета. */
    private val voiceAsked = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** «Открыть в Слушалке» из веба «Книг»: имя папки книги, которую открыть ([DeepLink]). */
    private val folderAsked = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    private fun takeIntent(intent: Intent?) {
        when (intent?.action) {
            ContinueWidget.ACTION_CONTINUE -> continueAsked.value = true
            ru.zf.slushalka.player.Shade.ACTION_VOICE_ASK -> voiceAsked.value = true
            Intent.ACTION_VIEW -> (DeepLink.parse(intent.dataString) as? DeepLink.Link.Book)?.let { folderAsked.value = it.folder }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeIntent(intent)
        // Уведомление - это и есть плеер на экране блокировки; без него книга
        // играет вслепую.
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            // Масштаб интерфейса - множитель к плотности экрана: всё, что
            // измерено в dp и sp, растёт разом. На читалке с большим экраном
            // система считает плотность малой, и без этого кнопки мелкие.
            val prefs by app.settings.flow.collectAsState()
            val base = LocalDensity.current
            val density = remember(base, prefs.uiScale) { Density(base.density * prefs.uiScale, base.fontScale) }
            CompositionLocalProvider(LocalDensity provides density) {
                // На любой электронной книге всё приложение - чёрным по белому,
                // не только читалка: с 23.11.2026 и на цветной - кремовые
                // карточки и цветные кнопки на Kaleido выходят растровой мутью.
                SlushalkaTheme(eink = prefs.readerEink) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Root(
                            // Пикер открывается сразу в Downloads: библиотека живёт в
                            // Downloads/Books, чтобы всё лежало в одном видном месте.
                            onPickTree = { pickTree.launch(Saf.downloadsUri()) },
                            onPickExtraTree = { pickExtraTree.launch(null) },
                            onNeedMic = { askPermission.launch(Manifest.permission.RECORD_AUDIO) },
                            hasMic = {
                                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                            },
                        )
                    }
                }
            }
        }
    }

    /**
     * Кнопки листания в читалке: PageUp/PageDown электронных книг всегда,
     * громкость - если включено и ничего не звучит: пока идёт запись или
     * озвучка, громкость - это громкость.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val turn = ru.zf.slushalka.ui.PageKeys.listener
        if (turn != null) {
            val quiet = !app.player.state.value.playing && !app.readAloud.state.value.speaking
            val dir = ru.zf.slushalka.ui.PageKeys.direction(event.keyCode, app.settings.now().readerVolumeKeys && quiet)
            if (dir != 0) {
                // Зажатая кнопка не листает пачкой: только первое нажатие.
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) turn(dir)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        app.state.syncPull()
        // Оглавление библиотеки на сервере: по нему и полка «В библиотеке», и
        // метки «есть на сервере» на телефонной. Свежее пяти минут не трогаем.
        if (app.settings.now().cloudReady) app.scope.launch { app.server.refreshIfStale(5 * 60_000L) }
        // Сам Updater не спрашивает чаще раза в полчаса.
        app.scope.launch { app.updater.check(manual = false) }
    }

    override fun onStop() {
        super.onStop()
        // Уход из приложения - такой же повод записать позицию, как пауза.
        app.player.saveNow()
        // И журнал подходов тоже: идущий подход лежит на диске не старше минуты.
        app.journal.saveNow()
        app.positions.flush()
        // Виджет - последней строкой: место уже записано, он покажет свежее.
        ContinueWidget.refresh(app)
    }

    @Composable
    private fun Root(
        onPickTree: () -> Unit,
        onPickExtraTree: () -> Unit,
        onNeedMic: () -> Unit,
        hasMic: () -> Boolean,
    ) {
        val state = app.state
        var screen by remember { mutableStateOf(Screen.LIBRARY) }
        var asking by remember { mutableStateOf(false) }
        var askAtChar by remember { mutableStateOf<Int?>(null) }
        var askPrefill by remember { mutableStateOf<String?>(null) }
        var askQuote by remember { mutableStateOf<String?>(null) }
        var askHandsFree by remember { mutableStateOf(false) }
        // Разговор о книге: поверх любого экрана, как вопрос.
        var talking by remember { mutableStateOf(false) }
        var talkAt by remember { mutableStateOf<Int?>(null) }
        var talkDone by remember { mutableStateOf<Boolean?>(null) }
        val current by state.current.collectAsState()

        // Читалку открыли «Читать» из карточки книги - «назад» ведёт на полку,
        // откуда пришли, а не в плеер, которого не открывали.
        var readerBack by remember { mutableStateOf<Screen?>(null) }
        // Карточку книги открыть сразу - «О книге» из меню читалки.
        var cardRequest by remember { mutableStateOf<String?>(null) }

        // Куда возвращаться из читалки: книге без записи плеер не нужен,
        // из неё «назад» - сразу на полку.
        fun afterReader(): Screen = readerBack ?: if (current?.hasAudio == false) Screen.LIBRARY else Screen.PLAYER

        // Книга со звуком открывается плеером, книга из каталога - сразу читалкой.
        val openBook: (Book) -> Unit = { picked ->
            // Звук мог появиться на сервере уже после того, как книгу взяли
            // текстом: тогда она открывается плеером, а не читалкой.
            val book = state.withServerAudio(picked)
            readerBack = null
            state.open(book)
            if (book.hasAudio) {
                startPlayback()
                screen = Screen.PLAYER
            } else {
                screen = Screen.READER
            }
        }

        // «Читать» из карточки (16.11.2026): читалкой, даже если у книги есть
        // звук, - звук при этом не трогается, плеер стоит на паузе.
        val readBook: (Book) -> Unit = { picked ->
            val book = state.withServerAudio(picked)
            // Та же книга, а текст не поднялся - «Читать» пробует ещё раз, а не открывает пустую читалку.
            if (current?.id != book.id) state.open(book) else state.retryText()
            app.player.pauseForAsking()
            readerBack = Screen.LIBRARY
            screen = Screen.READER
        }

        // «Слушать» (29.11.2026, З1): запись - плеером и сразу пуск; книга без
        // записи - читалкой, и голос сервера начинает с места чтения, как только
        // текст поднимется. Раньше у книги без записи кнопки не было вовсе.
        val listenBook: (Book) -> Unit = { picked ->
            val book = state.withServerAudio(picked)
            if (book.hasAudio) {
                if (current?.id == book.id && app.player.isOpen(book.id)) {
                    readerBack = null
                    screen = Screen.PLAYER
                } else {
                    openBook(book)
                }
                // Пуск - когда книга встала в плеер: длительности и очередь
                // поднимаются не сразу, а пуск в пустой плеер пропадает.
                app.scope.launch {
                    val ready = kotlinx.coroutines.withTimeoutOrNull(15_000) {
                        while (!app.player.isOpen(book.id)) kotlinx.coroutines.delay(100)
                        true
                    } == true
                    kotlinx.coroutines.delay(300)
                    if (ready && !app.player.state.value.playing) app.player.playPause()
                }
            } else {
                readBook(book)
                state.requestVoice(book.id)
            }
        }

        // Справочник с полки и из карточки: книга открывается читалкой, лист встаёт сам.
        val guideBook: (Book) -> Unit = { book ->
            state.requestRazbor(book.id)
            readBook(book)
        }

        // Мини-плеер: запись - экран плеера, голос по книге - читалка, пересказ -
        // карточка книги (там его кнопки и строка заказа).
        val miniOpen: (ru.zf.slushalka.player.Listening.Now) -> Unit = { n ->
            val book = state.bookById(n.bookId)
            when {
                book == null -> Unit
                n.retell > 0 -> {
                    cardRequest = book.id
                    screen = Screen.LIBRARY
                }
                n.kind == ru.zf.slushalka.player.Listening.Kind.RECORD -> {
                    if (current?.id != book.id) openBook(book) else screen = Screen.PLAYER
                }
                else -> {
                    if (current?.id != book.id) state.open(book)
                    readerBack = Screen.LIBRARY
                    screen = Screen.READER
                }
            }
        }

        // Виджет «Продолжить»: книга открывается там же, где открылась бы с
        // полки, - только без полки. Уже открытая не переоткрывается.
        val asked by continueAsked.collectAsState()
        val books by state.books.collectAsState()
        val serverBooks by state.serverBooks.collectAsState()
        LaunchedEffect(asked, books, serverBooks) {
            if (!asked || (books.isEmpty() && serverBooks.isEmpty())) return@LaunchedEffect
            continueAsked.value = false
            // Последняя книга могла быть и с сервера, не с полки.
            val last = state.bookById(app.positions.lastBook()) ?: return@LaunchedEffect
            if (current?.id == last.id) {
                screen = if (current?.hasAudio == true) Screen.PLAYER else Screen.READER
            } else {
                openBook(last)
            }
        }

        // Вопрос голосом: книга та, что играет или была последней; вопрос - с
        // микрофоном сразу. Книгу без записи спрашиваем с места чтения.
        val voice by voiceAsked.collectAsState()
        LaunchedEffect(voice, books, serverBooks) {
            if (!voice || (books.isEmpty() && serverBooks.isEmpty())) return@LaunchedEffect
            voiceAsked.value = false
            val book = current ?: state.bookById(app.positions.lastBook()) ?: return@LaunchedEffect
            if (current?.id != book.id) openBook(book)
            askAtChar = if (book.hasAudio) null else state.stateOf(book.id).readChar.coerceAtLeast(0)
            askPrefill = null
            askQuote = null
            askHandsFree = true
            asking = true
        }

        // «Что читать дальше» из разбора просит книгу по папке - дальше как ссылка из веба
        val inner by state.folderRequest.collectAsState()
        LaunchedEffect(inner) {
            val f = inner ?: return@LaunchedEffect
            state.requestFolder(null)
            folderAsked.value = f
        }

        // Ссылка из веба «Книг»: книга по имени папки. Полка и оглавление сервера при холодном старте приезжают не
        // сразу - перемена books/serverBooks перезапускает поиск; не нашлась и за DEEP_LINK_WAIT_MS - строка внизу.
        val folder by folderAsked.collectAsState()
        val loaded by state.booksLoaded.collectAsState()
        LaunchedEffect(folder, books, serverBooks, loaded) {
            val f = folder ?: return@LaunchedEffect
            if (!loaded) return@LaunchedEffect
            val book = state.bookByFolder(f)
            if (book != null) {
                folderAsked.value = null
                asking = false
                talking = false
                if (current?.id == book.id) {
                    screen = if (book.hasAudio) Screen.PLAYER else Screen.READER
                } else {
                    openBook(book)
                }
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(DEEP_LINK_WAIT_MS)
            folderAsked.value = null
            state.say(
                if (!app.settings.now().cloudReady) "«$f»: этой книги нет на телефоне, а облако домашней библиотеки не настроено"
                else "«$f»: такой книги нет ни на телефоне, ни в домашней библиотеке",
            )
        }

        BackHandler(enabled = screen != Screen.LIBRARY || asking || talking) {
            when {
                talking -> talking = false
                asking -> asking = false
                screen == Screen.READER -> screen = afterReader()
                // В каталоге «назад» сперва снимает верхнюю ленту, и только с корня уходит.
                screen == Screen.CATALOG -> if (!app.catalog.back()) screen = Screen.LIBRARY
                else -> screen = Screen.LIBRARY
            }
        }

        Box(Modifier.fillMaxSize()) {
            when (screen) {
                Screen.LIBRARY -> LibraryScreen(
                    app = app,
                    onPickTree = onPickTree,
                    onOpen = openBook,
                    onSettings = { screen = Screen.SETTINGS },
                    onCatalog = { screen = Screen.CATALOG },
                    onStats = { screen = Screen.STATS },
                    onCloud = { screen = Screen.CLOUD },
                    onTalk = { book ->
                        openBook(book)
                        talkAt = null
                        talkDone = null
                        talking = true
                    },
                    onRead = readBook,
                    onListen = listenBook,
                    onCatalogSearch = { q ->
                        app.catalog.search(q)
                        screen = Screen.CATALOG
                    },
                    onMini = miniOpen,
                    onGuide = guideBook,
                    cardRequest = cardRequest,
                    onCardShown = { cardRequest = null },
                )

                Screen.STATS -> StatsScreen(app = app, onBack = { screen = Screen.LIBRARY })

                Screen.CLOUD -> ru.zf.slushalka.ui.CloudScreen(
                    app = app,
                    onBack = { screen = Screen.LIBRARY },
                    onSettings = { screen = Screen.SETTINGS },
                )

                Screen.CATALOG -> CatalogScreen(
                    app = app,
                    hasMic = hasMic,
                    onNeedMic = onNeedMic,
                    onClose = { screen = Screen.LIBRARY },
                    onOpenBook = openBook,
                )

                Screen.PLAYER -> PlayerScreen(
                    app = app,
                    onBack = { screen = Screen.LIBRARY },
                    onAsk = { at, question ->
                        askAtChar = at
                        askPrefill = question
                        asking = true
                    },
                    onRead = {
                        // Перешёл читать - звук замолкает: слушать и читать
                        // одновременно всё равно не выходит.
                        app.player.pauseForAsking()
                        readerBack = null
                        screen = Screen.READER
                    },
                    onSettings = { screen = Screen.SETTINGS },
                    onTalk = {
                        talkAt = null
                        talkDone = null
                        talking = true
                    },
                )

                // Своя читалка у каждой книги (06.12.2026): «Читать дальше» открывает
                // следующую книгу серии прямо из читалки, и места, листание и
                // журнал подходов прежней книги не переезжают в новую.
                Screen.READER -> androidx.compose.runtime.key(current?.id) { ReaderScreen(
                    app = app,
                    onBack = { screen = afterReader() },
                    // «Назад» - туда, откуда пришёл (Л2): с полки - на полку, из плеера - в плеер.
                    backToPlayer = afterReader() == Screen.PLAYER,
                    onListen = { screen = Screen.PLAYER },
                    onAsk = { at, question, quote ->
                        askAtChar = at
                        askPrefill = question
                        askQuote = quote
                        asking = true
                    },
                    hasMic = hasMic,
                    onNeedMic = onNeedMic,
                    onTalk = { at, done ->
                        talkAt = at
                        talkDone = done
                        talking = true
                    },
                    onCard = {
                        cardRequest = current?.id
                        screen = Screen.LIBRARY
                    },
                    onNextBook = { next ->
                        if (!next.onPhone && !app.shelf.online()) {
                            state.say("Нет связи с библиотекой: следующая книга не скачана - её можно открыть, когда появится сеть")
                        } else if (next.hasText) {
                            readBook(next)
                        } else {
                            listenBook(next)
                        }
                    },
                ) }

                Screen.SETTINGS -> SettingsScreen(
                    app = app,
                    onBack = {
                        val c = current
                        screen = when {
                            c == null -> Screen.LIBRARY
                            c.hasAudio -> Screen.PLAYER
                            else -> Screen.READER
                        }
                    },
                    onPickTree = onPickTree,
                    onPickExtraTree = onPickExtraTree,
                )
            }

            if (talking) {
                TalkSheet(
                    app = app,
                    cutoff = talkAt,
                    finished = talkDone,
                    hasMic = hasMic,
                    onNeedMic = onNeedMic,
                    onClose = { talking = false },
                )
            }

            // Место книги приехало с другого своего устройства: строка поверх
            // любого экрана - взяли самое свежее, а если здешнее было вернее,
            // «Вернуть».
            val moved by state.moved.collectAsState()
            // Место из веба «Книг» - вопросом «продолжить?», молча не берётся. Обе строки - столбиком внизу.
            val webOffer by state.webOffer.collectAsState()
            if (moved != null || webOffer != null) {
                androidx.compose.foundation.layout.Column(
                    Modifier.align(androidx.compose.ui.Alignment.BottomCenter).navigationBarsPadding(),
                ) {
                    webOffer?.let { o ->
                        WebOfferBar(
                            o,
                            onYes = {
                                val id = state.acceptWebOffer()
                                val book = id?.let(state::bookById)
                                // Продолжают читать: книга - читалкой, на месте веба (ушла на диск выше).
                                if (book != null && book.hasText) {
                                    if (current?.id != book.id) openBook(book)
                                    app.player.pauseForAsking()
                                    screen = Screen.READER
                                }
                            },
                            onNo = { state.declineWebOffer() },
                        )
                    }
                    moved?.let { m -> MovedBar(m, Modifier) }
                }
            }

            // Новая награда за чтение (05.12.2026): плашка сверху поверх любого
            // экрана, «Ура» или «Закрыть».
            ru.zf.slushalka.ui.AwardBanner(app, Modifier.align(androidx.compose.ui.Alignment.TopCenter))

            // Звук с сервера упёрся в мобильную сеть при «спрашивать»: вопрос
            // поверх любого экрана - пуск мог быть и из шторки, и с гарнитуры.
            val askMobile by app.streaming.askMobile.collectAsState()
            if (askMobile) MobileDialog()

            // Детское устройство: Claude ждёт родительского кода - окно поверх
            // любого экрана, вопрос мог прийти из листа, разговора или каталога.
            val askPin by app.gate.asking.collectAsState()
            if (askPin) ru.zf.slushalka.ui.ParentPinDialog(
                onPin = { pin -> app.gate.tryPin(pin) },
                onCancel = { app.gate.cancel() },
            )

            if (asking) {
                AskSheet(
                    app = app,
                    hasMic = hasMic,
                    onNeedMic = onNeedMic,
                    onClose = { asking = false; askAtChar = null; askPrefill = null; askQuote = null; askHandsFree = false },
                    atChar = askAtChar,
                    initialQuestion = askPrefill,
                    quote = askQuote,
                    handsFree = askHandsFree,
                )
            }
        }
    }

    /**
     * «Место с Boox»: что приехало и откуда, «Вернуть» - здешнее. Сама гаснет
     * через десять секунд: место уже взято, строка - только известие.
     */
    @Composable
    private fun MovedBar(m: ru.zf.slushalka.ui.AppState.Moved, modifier: Modifier) {
        LaunchedEffect(m) {
            kotlinx.coroutines.delay(10_000)
            app.state.dismissMoved()
        }
        val where = buildList {
            if (m.listen) add("звук ${ru.zf.slushalka.ui.formatClock(m.now.absMs)}")
            if (m.read && m.now.readChar >= 0) add("стр. ${ru.zf.slushalka.data.PageCounts.pageOf(m.now.bookId, m.now.readChar, m.now.textChars).first}")
        }.joinToString(", ")
        val at = maxOf(if (m.listen) m.now.listenAt else 0L, if (m.read) m.now.readAt else 0L)
        androidx.compose.material3.Surface(
            modifier = modifier
                .padding(horizontal = 12.dp, vertical = 16.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            androidx.compose.foundation.layout.Row(
                Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Text(
                    "«${m.title}»: место с ${m.device} - $where" +
                        if (at > 0) " (${ru.zf.slushalka.ui.formatAgo(at)})" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 3,
                )
                androidx.compose.material3.TextButton(onClick = { app.state.undoMoved() }) {
                    androidx.compose.material3.Text("Вернуть", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
    }

    /**
     * «В вебе дочитал до стр. N - продолжить?» Сама не гаснет: это вопрос, а не известие, и молча место не
     * меняется. «Нет» - здешнее верное, про это место веба больше не спросим.
     */
    @Composable
    private fun WebOfferBar(o: ru.zf.slushalka.ui.AppState.WebOffer, onYes: () -> Unit, onNo: () -> Unit) {
        val page = ru.zf.slushalka.data.PageCounts.pageOf(o.bookId, o.char, o.textChars).first
        val share = if (o.textChars > 0) " (${(o.char * 100L / o.textChars).coerceIn(0, 100)}%)" else ""
        androidx.compose.material3.Surface(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            androidx.compose.foundation.layout.Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)) {
                androidx.compose.material3.Text(
                    "«${o.title}»: в вебе дочитал до стр. $page$share - ${ru.zf.slushalka.ui.formatAgo(o.at)}. Продолжить отсюда?",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                )
                androidx.compose.foundation.layout.Row(
                    Modifier.align(androidx.compose.ui.Alignment.End),
                ) {
                    androidx.compose.material3.TextButton(onClick = onNo) {
                        androidx.compose.material3.Text("Нет, здесь вернее", color = MaterialTheme.colorScheme.inversePrimary)
                    }
                    androidx.compose.material3.TextButton(onClick = onYes) {
                        androidx.compose.material3.Text("Продолжить", color = MaterialTheme.colorScheme.inversePrimary)
                    }
                }
            }
        }
    }

    /**
     * «Слушать потоком?» Час mp3 на 128 кбит/с - около 60 МБ. Разрешение - до
     * следующего Wi-Fi; «всегда» переключает настройку.
     */
    @Composable
    private fun MobileDialog() {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { app.streaming.dismissAsk() },
            title = { androidx.compose.material3.Text("Мобильная сеть") },
            text = {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.material3.Text(
                        "Дальше звук книги идёт с сервера, а телефон сейчас не на Wi-Fi. Час записи - " +
                            "около 60 МБ. Что уже на телефоне, играет и так."
                    )
                    androidx.compose.material3.TextButton(onClick = {
                        app.scope.launch { app.settings.setStreamMobile(ru.zf.slushalka.data.Settings.MOBILE_STREAM) }
                        app.streaming.allowMobile()
                        app.player.retry()
                    }) { androidx.compose.material3.Text("Всегда потоком") }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    app.streaming.allowMobile()
                    app.player.retry()
                }) { androidx.compose.material3.Text("Слушать потоком") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { app.streaming.dismissAsk() }) {
                    androidx.compose.material3.Text("Подождать Wi-Fi")
                }
            },
        )
    }

    private companion object {
        /** Сколько ждать полку и оглавление сервера, прежде чем сказать «такой книги нет». */
        const val DEEP_LINK_WAIT_MS = 15_000L
    }

    private fun startPlayback() {
        // Служба поднимается из видимого экрана: дальше media3 сама переводит
        // её в передний план, когда книга зазвучит.
        runCatching {
            startService(Intent(this, ru.zf.slushalka.player.PlaybackService::class.java))
        }
    }
}
