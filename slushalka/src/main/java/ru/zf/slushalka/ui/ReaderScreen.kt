package ru.zf.slushalka.ui

import androidx.compose.material.icons.filled.Search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.border
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import ru.zf.slushalka.R
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.data.readerView
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.text.Block
import ru.zf.slushalka.text.BookText
/**
 * Читалка.
 *
 * Место в книге одно и то же со слушанием: перешёл читать - открылось там, где
 * кончился звук; нажал «слушать отсюда» - запись встала туда, где остановились
 * глаза. Два способа листать - прокруткой и постранично - переключаются в
 * настройках вида.
 */
@Composable
fun ReaderScreen(
    app: SlushalkaApp,
    onBack: () -> Unit,
    /** «Назад» ведёт в плеер (пришли из него), а не на полку (Л2). */
    backToPlayer: Boolean = false,
    onListen: () -> Unit,
    onAsk: (charOffset: Int, question: String?, quote: String?) -> Unit,
    hasMic: () -> Boolean,
    onNeedMic: () -> Unit,
    /** Разговор о книге: место чтения и дочитана ли. */
    onTalk: (cutoff: Int, finished: Boolean) -> Unit,
    /** Карточка этой книги - из меню книги; null - некуда. */
    onCard: (() -> Unit)? = null,
    /**
     * Следующая книга серии - «Читать дальше» в конце книги (06.12.2026);
     * null - кнопки нет.
     */
    onNextBook: ((Book) -> Unit)? = null,
) {
    val state = app.state
    val book by state.current.collectAsState()
    val text by state.text.collectAsState()
    val stored by state.prefs.collectAsState()
    // Дальше читалка видит настройки через режим e-ink: он подменяет то, что
    // электронная бумага показывает плохо, а сохранённое не трогает.
    val prefs = stored.readerView()
    // Любая электронная бумага: без анимаций, чистая печать, маркер пометок -
    // подчёркиванием (23.11.2026: цветная плашка на e-ink - растр).
    val eink = stored.readerEink
    val busy by state.busy.collectAsState()
    val textLoad by state.textLoad.collectAsState()
    val play by app.player.state.collectAsState()
    val speech by app.readAloud.state.collectAsState()
    val recapOffer by state.recapOffer.collectAsState()
    val recapRequest by state.recapRequest.collectAsState()
    val razbors by app.razbor.states.collectAsState()
    val razborRequest by state.razborRequest.collectAsState()
    // Вся библиотека - найти следующую книгу серии, когда дочитал.
    val shelfLocal by state.books.collectAsState()
    val shelfServer by state.serverBooks.collectAsState()

    var bars by remember { mutableStateOf(true) }
    var showRate by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    // Меню книги: карточка, картинки, разметка, разбор текста заново.
    var showTools by remember { mutableStateOf(false) }
    var showRecap by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showRazbor by remember { mutableStateOf(false) }
    var guideQuery by remember { mutableStateOf("") }
    // «Обвести и спросить»: режим включён из листа Claude, росчерк
    // превращается в диапазон знаков по раскладке текста (см. Lasso.kt).
    var lasso by remember { mutableStateOf(false) }
    val hits = remember { TextHits() }
    // Выделенный кусок: два тапа - слово, три - фраза, четыре - абзац, долгое
    // нажатие и обводка - тоже сюда. Пока он есть, нижняя плашка - про него.
    var selection by remember { mutableStateOf<IntRange?>(null) }
    var showMore by remember { mutableStateOf(false) }
    var showClaude by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    // Словарь у выделенного слова (23.11.2026).
    var dictWord by remember { mutableStateOf<String?>(null) }
    // Откуда прыгнули - по содержанию, полоске, поиску, закладке: туда можно
    // вернуться одним тапом, как «Назад» в любой читалке (23.11.2026).
    var backTo by remember { mutableStateOf<Int?>(null) }
    var landedAt by remember { mutableStateOf<Int?>(null) }
    // Промывка электронной бумаги: номер вспышки (растёт - вспыхнуть) и её фаза.
    var flashSeq by remember { mutableIntStateOf(0) }
    var flash by remember { mutableIntStateOf(0) }
    val penInk = remember { PenInk() }
    // Кнопка листания (громкость, PageDown электронной книги) - просьба телу читалки.
    var keyTurn by remember { mutableStateOf<KeyTurn?>(null) }
    DisposableEffect(Unit) {
        PageKeys.listener = { dir ->
            keyTurn = KeyTurn(dir, (keyTurn?.seq ?: 0) + 1)
            bars = false
        }
        onDispose { PageKeys.listener = null }
    }
    // «Дочитал - поговорим?» спрашивается раз за открытие книги, не на каждой странице.
    var talkOffered by remember(book?.id) { mutableStateOf(false) }
    // Открытая пометка: новая (из выделения) или прежняя (тап по маркеру).
    var editing by remember { mutableStateOf<ru.zf.slushalka.data.Note?>(null) }
    var editingByVoice by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<ShownPicture?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    // Плашка «делаю прямо сейчас» держится, пока идёт дело, а не гаснет по
    // таймеру, как короткие сообщения.
    var working by remember { mutableStateOf<String?>(null) }
    var pendingHighlight by remember { mutableStateOf<Int?>(null) }
    // Панели уходят сами (13.12.2026, владелец: «пускай они сами тоже
    // убираются через 5-10 сек, уезжают наверх и вниз»): [BARS_HIDE_MS] без
    // касания панелей. Пока открыт лист, меню, словарь или есть выделение -
    // держатся; закрыл - счёт заново.
    var barsTouched by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val barsHeld = selection != null || lasso || showRate || showSettings || showTools ||
        showRecap || showChapters || showGuide || showRazbor || showMore || showClaude ||
        showNotes || showSearch || showGallery || dictWord != null || editing != null || picture != null
    LaunchedEffect(bars, barsTouched, barsHeld) {
        if (!bars || barsHeld) return@LaunchedEffect
        kotlinx.coroutines.delay(BARS_HIDE_MS)
        bars = false
    }
    // Что на экране: [offset] - верх (начало страницы или первого абзаца),
    // [shownEnd] - конец видимого. [place] - точное место, с которого пришли
    // из записи; пока оно на экране, местом чтения считается оно, а не верх.
    var offset by remember { mutableIntStateOf(0) }
    var shownEnd by remember { mutableIntStateOf(0) }
    var place by remember { mutableStateOf<Int?>(null) }
    var target by remember { mutableStateOf<Int?>(null) }
    // Место, на котором книга открылась (после сверки по звуку), - с него
    // начинает «Слушать» с карточки. null - место ещё не решено.
    var openedAt by remember(book?.id) { mutableStateOf<Int?>(null) }
    var highlightRange by remember { mutableStateOf<IntRange?>(null) }
    val highlight = remember { androidx.compose.animation.core.Animatable(0f) }

    // Бумага по времени суток сверяется с часами раз в пять минут: вечером
    // книга сама переходит на сепию, ночью - на тёплую.
    var hour by remember { mutableIntStateOf(java.time.LocalTime.now().hour) }
    LaunchedEffect(prefs.readerTheme) {
        while (prefs.readerTheme == Settings.THEME_TIME) {
            hour = java.time.LocalTime.now().hour
            kotlinx.coroutines.delay(5 * 60_000L)
        }
    }
    val palette = readerPalette(prefs.readerTheme, isSystemInDarkTheme(), hour)
    // Объём страницы считается от цвета бумаги: на белой он держится на тенях,
    // на чёрной - на засветах (см. BookPage.kt).
    // Переплёт красится по обложке книги: владелец просил, чтобы цвет книги
    // изнутри совпадал с её обложкой из fb2. Обложка уже лежит в кэше Covers
    // (её показывает полка); если книга без обложки - остаётся крафт.
    val context = LocalContext.current
    var coverSeed by remember(book?.id) { mutableStateOf<Color?>(null) }
    // Края обложки - загибкой на кант переплёта: обложка изнутри не
    // однотонная, а той же бумагой, что снаружи, завёрнутой через край.
    var coverEdges by remember(book?.id) { mutableStateOf<CoverEdges?>(null) }
    LaunchedEffect(book?.id) {
        val bk = book ?: return@LaunchedEffect
        val tree = app.state.treeOf(bk) ?: return@LaunchedEffect
        val bmp = runCatching { Covers.load(context, tree, bk, app.texts) }.getOrNull() ?: return@LaunchedEffect
        // Цвет и полосы считаются по картинке не на главном потоке: обложка
        // бывает в несколько мегапикселей.
        val (tone, edges) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            coverTone(bmp) to coverEdges(bmp)
        }
        coverSeed = tone?.let { Color(it) }
        coverEdges = edges
    }
    val tones = remember(palette.bg, prefs.readerTable, coverSeed) {
        PaperTones(palette.bg, prefs.readerTable, coverSeed)
    }
    // Что включено в виде страницы - одним набором, а не восемью параметрами.
    val look = PageLook(
        style = prefs.readerPageStyle,
        margin = prefs.readerCardMargin.dp,
        shadow = prefs.readerShadow,
        bevel = prefs.readerBevel,
        sheen = prefs.readerSheen,
        grain = prefs.readerGrain,
        // У «Бумаги» просвет вдвое тише: лист во весь экран без переплёта, и
        // оборот той же силы, что у тома, на эмуляторе читался грязью.
        bleed = if (!prefs.readerBleed) 0f
        else prefs.readerBleedLevel * (if (prefs.readerPageStyle == Settings.PAGE_PAPER) 0.5f else 1f),
        curl = prefs.readerBookTurn == Settings.BOOK_TURN_CURL,
        tilt = prefs.readerBookTilt,
        ribbon = prefs.readerBookRibbon,
        press = prefs.readerImperfect,
    )

    val view = LocalView.current
    DisposableEffect(prefs.readerKeepAwake) {
        // Читают долго и не трогая экран - гаснуть посреди страницы ему незачем.
        view.keepScreenOn = prefs.readerKeepAwake
        onDispose { view.keepScreenOn = false }
    }
    // Под часами и панелью навигации лежит стол (в плоском виде - бумага):
    // значки панелей красятся под то, что под ними, иначе белые часы на
    // светлом столе пропадают. При уходе - как было.
    val underBars = when {
        look.flat -> tones.paper
        look.volume -> tones.bookTable
        else -> tones.backdrop
    }
    DisposableEffect(underBars) {
        val activity = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>().firstOrNull()
        val controller = activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, view) }
        val wasStatus = controller?.isAppearanceLightStatusBars
        val wasNav = controller?.isAppearanceLightNavigationBars
        val light = underBars.luminance() > 0.5f
        controller?.isAppearanceLightStatusBars = light
        controller?.isAppearanceLightNavigationBars = light
        onDispose {
            if (controller != null && wasStatus != null && wasNav != null) {
                controller.isAppearanceLightStatusBars = wasStatus
                controller.isAppearanceLightNavigationBars = wasNav
            }
        }
    }

    // Во весь экран (16.11.2026): часы и кнопки системы спрятаны всё время,
    // пока открыта книга, - и при панелях читалки тоже. Если показывать их
    // вместе с панелями, высота страницы менялась бы на каждый тап, и книга
    // переразбивалась бы. Смахивание от края выдвигает их поверх и само прячет.
    val activity = remember(view) {
        generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>().firstOrNull()
    }
    DisposableEffect(stored.readerFullscreen, activity) {
        val window = activity?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        if (stored.readerFullscreen && controller != null) {
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    // Своя яркость - только пока читаешь: ночью в постели экран темнее
    // системного минимума не нужен, а полке и плееру - системная.
    DisposableEffect(stored.readerBrightness, activity) {
        val window = activity?.window
        val none = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window?.let { w ->
            w.attributes = w.attributes.apply {
                screenBrightness = if (stored.readerBrightness < 0f) none else stored.readerBrightness
            }
        }
        onDispose { window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = none } } }
    }
    // Поворот - тоже только в читалке: на боку в постели телефон норовит
    // лечь альбомом. Activity сама переживает поворот (configChanges).
    DisposableEffect(stored.readerOrientation, activity) {
        activity?.requestedOrientation = when (stored.readerOrientation) {
            Settings.ORIENT_PORTRAIT -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            Settings.ORIENT_LANDSCAPE -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose { activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    // Часов системы во весь экран не видно - время стоит на странице.
    //
    // На электронной бумаге часы не тикают сами, а встают при перелистывании
    // (06.12.2026). Владелец на Boox: «если я долго нахожусь на странице, он
    // может моргнуть, и текст становится более серым», лечится выходом из книги
    // и входом обратно. Читалка - один View Compose, и смена минуты в углу для
    // e-ink - перерисовка всего экрана; быстрый режим обновления, которым Boox
    // гонит мелкие перемены, полутонов не держит - края букв выгорают, текст
    // светлеет до полной промывки (её и даёт вход в книгу). Листают раньше,
    // чем часы заметно отстанут.
    var clock by remember { mutableStateOf(clockNow()) }
    var battery by remember { mutableStateOf(batteryNow(context)) }
    LaunchedEffect(stored.readerFullscreen, eink) {
        while (stored.readerFullscreen && !eink) {
            clock = clockNow()
            battery = batteryNow(context)
            val now = java.time.LocalTime.now()
            kotlinx.coroutines.delay((60 - now.second) * 1000L - now.nano / 1_000_000 + 50)
        }
    }
    LaunchedEffect(offset) {
        if (eink && stored.readerFullscreen) {
            clock = clockNow()
            battery = batteryNow(context)
        }
    }

    // Книга без записи: «Озвучить» прочтёт голос сервера - пусть он заранее
    // поднимет модель в память, тогда первое слово - через секунду-две, а не 20.
    LaunchedEffect(book?.id) {
        if (book?.hasAudio == false) app.readAloud.warmServer()
        // Читалка открыта и после перезапуска, без open(): серия догружается и отсюда.
        book?.let { app.seriesFetch.opened(it) }
    }

    val t = text
    val bk = book
    if (t == null || bk == null) {
        val load = textLoad?.takeIf { bk != null && it.bookId == bk.id }
        Box(
            Modifier.fillMaxSize().background(palette.bg).padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    when {
                        bk == null -> "Книга не выбрана"
                        load != null -> load.line
                        else -> "Текста книги нет или он ещё разбирается"
                    },
                    color = if (load?.failed == true) palette.fg else palette.dim,
                    textAlign = TextAlign.Center,
                )
                if (load?.failed == true) {
                    androidx.compose.material3.OutlinedButton(onClick = { state.retryText() }) {
                        Text("Попробовать ещё раз", color = palette.fg)
                    }
                    TextButton(onClick = onBack) { Text("На полку", color = palette.dim) }
                }
            }
        }
        return
    }

    // Типограф работает по блокам, а не при рисовании: разбивка на страницы
    // меряет тот же текст, что рисуется. Все замены сохраняют длину строки
    // (пробел на неразрывный, «пробел-дефис-пробел» на «пробел-тире-пробел»),
    // поэтому места в книге - разметка, позиции, синк - не едут ни на знак.
    val blocks = remember(t, prefs.readerTypograph) {
        if (!prefs.readerTypograph) t.blocks
        else t.blocks.map { if (it.picture != null) it else it.copy(text = typograph(it.text)) }
    }
    // Считается один раз на книгу: панель читалки перерисовывается на каждой
    // прокрутке, и лазить в файловую систему на каждом кадре ей незачем.
    val hasPictures = remember(t, bk.id) { app.state.picturesOnDisk() > 0 }
    val chapterStarts = remember(t) { t.chapters.map { it.start }.toHashSet() }
    val isHeading: (Block) -> Boolean = { it.picture == null && it.start in chapterStarts && it.text.length < 120 }
    // Первый абзац главы: он идёт сразу за заголовком и набирается без
    // абзацного отступа - отступ отделяет абзац от предыдущего, а до него
    // ничего нет. Так набирают книги, и капитель ставится тоже сюда.
    val chapterFirst = remember(t) {
        val set = HashSet<Int>()
        t.blocks.forEachIndexed { i, b ->
            if (b.picture == null && b.start in chapterStarts && b.text.length < 120) {
                t.blocks.getOrNull(i + 1)?.let { if (it.picture == null) set.add(it.start) }
            }
        }
        set
    }
    val noIndent: (Int) -> Boolean = { it in chapterFirst }
    // Канон - только в книжном виде и только при листании страницами: полоса
    // смещается к корешку, а у карточки из колоды корешка нет, и смещённый
    // текст читался бы там перекосом, а не набором.
    val margins = pageMargins(
        prefs.readerMargin,
        prefs.readerCanon && prefs.readerPaged && prefs.readerPageStyle == Settings.PAGE_VOLUME,
        // Поля не уже колонтитула при этом кегле: линейка иначе ложится на
        // последнюю строку.
        mark = markLine(prefs.readerSize.sp),
    )

    // Отбивка между абзацами: в книге её нет, абзац начинается отступом первой
    // строки. Тумблер «Абзацный отступ» переключает одно на другое разом - и
    // здесь, и в разбивке на страницы, иначе они разошлись бы.
    val paragraphGap = if (prefs.readerIndent) 0.dp else 10.dp

    /** [head] - кусок начинает абзац; продолжению на новой странице отступ не положен. */
    fun styleFor(heading: Boolean, head: Boolean = true) = TextStyle(
        // Отступ в четверть с небольшим кегля: полтора было по-машинописному
        // много, в книгах отступ примерно в кегль с четвертью.
        textIndent = if (prefs.readerIndent && !heading && head) TextIndent(firstLine = 1.25.em)
        else TextIndent.None,
        // Переносы: без них выключка по ширине растаскивает строку дырами -
        // на широком экране это видно сразу.
        //
        // Разбиение при них абзацное, а не простое, и это не украшение:
        // с простым Android переносов не делает вовсе - владелец проверил на
        // живой сборке («переносы не появились»). Плата - разбивка на страницы
        // считается дольше; окно вокруг места мы за это подрезали.
        hyphens = if (prefs.readerHyphens) Hyphens.Auto else Hyphens.None,
        lineBreak = if (prefs.readerHyphens) LineBreak.Paragraph else LineBreak.Simple,
        fontFamily = fontOf(prefs.readerFont),
        fontSize = (if (heading) prefs.readerSize + 3 else prefs.readerSize).sp,
        lineHeight = (prefs.readerSize * prefs.readerLineHeight).sp,
        fontWeight = when {
            heading -> FontWeight.Bold
            // Насыщенность - своей настройкой (16.11.2026); прежде «на ступень
            // жирнее» включалось только режимом e-ink, его набор ставит её сам.
            prefs.readerWeight == Settings.WEIGHT_BOLD -> FontWeight.Bold
            prefs.readerWeight == Settings.WEIGHT_MEDIUM -> FontWeight.Medium
            else -> FontWeight.Normal
        },
        // Краска чуть растекается по бумаге: еле заметный ореол того же
        // цвета. Без него буквы выглядят вырезанными, а не напечатанными.
        shadow = if (prefs.readerImperfect) {
            androidx.compose.ui.graphics.Shadow(
                color = palette.fg.copy(alpha = 0.30f),
                offset = androidx.compose.ui.geometry.Offset.Zero,
                blurRadius = 0.7f,
            )
        } else null,
        textAlign = when {
            heading -> TextAlign.Center
            prefs.readerJustify -> TextAlign.Justify
            else -> TextAlign.Start
        },
        color = palette.fg,
    )

    // Открываемся сразу - там, где место по карте, - и уже на открытой
    // странице слушаем оригинал и уточняем. Подсвечиваем только то, что
    // действительно нашли: подсветка на догадке карты вводит в заблуждение.
    LaunchedEffect(t, bk.id) {
        val start = state.readingStart()
        offset = start.offset
        target = start.offset
        place = start.offset
        if (!start.fromAudio) {
            openedAt = start.offset
            return@LaunchedEffect
        }

        working = "Слушаю оригинал…"
        val result = state.refineReading()
        working = null
        openedAt = (result as? AppState.Refine.Found)?.charOffset ?: start.offset
        when (result) {
            is AppState.Refine.Found -> {
                target = result.charOffset
                place = result.charOffset
                pendingHighlight = result.charOffset
            }
            AppState.Refine.Trusted -> pendingHighlight = start.offset
            AppState.Refine.NotFound ->
                notice = "Услышал, но в тексте не нашёл — место примерное"
            AppState.Refine.NoSpeech ->
                notice = "Не расслышал запись — место примерное"
            AppState.Refine.Off -> Unit
        }
    }

    // Закладка «остановился здесь» (06.12.2026): красный курсор с каплей перед
    // словом. Правда о ней - в хранилище мест (голос, дочитавший дальше неё, и
    // другое устройство снимают её там); здесь - то, что нарисовано.
    var stop by remember(bk.id) { mutableStateOf(state.stopOf(bk.id)) }

    // Место чтения приехало с другого устройства, пока книга открыта, - туда:
    // иначе следующая страница записала бы здешнее поверх приехавшего.
    val jump by state.readJump.collectAsState()
    LaunchedEffect(jump) {
        val at = jump ?: return@LaunchedEffect
        state.takeReadJump()
        target = at
        place = at
        stop = state.stopOf(bk.id)
    }

    // Справочник: заказанный пакетом - проверить, готовый - положить файлом в
    // папку книги, чужой из папки - подхватить. Всё при открытии книги, чтобы
    // в лист идти уже за готовым.
    LaunchedEffect(bk.id) { app.guide.sync(bk, t) }

    // Найденное место коротко подсвечивается и гаснет: глазами сразу видно,
    // откуда читать, а через пару секунд ничто не мешает тексту.
    LaunchedEffect(pendingHighlight) {
        val at = pendingHighlight ?: return@LaunchedEffect
        // Подсвечиваем именно ту фразу, на которой остановилась запись, а не
        // весь абзац: глаз цепляется за неё сразу.
        highlightRange = t.sentenceAt(at)
        highlight.snapTo(1f)
        if (eink) {
            // На e-ink плавное угасание - два десятка перерисовок экрана с
            // мерцанием. Подсветка просто держится и исчезает разом.
            kotlinx.coroutines.delay(4000)
            highlight.snapTo(0f)
            highlightRange = null
            pendingHighlight = null
            return@LaunchedEffect
        }
        highlight.animateTo(
            targetValue = 0f,
            animationSpec = androidx.compose.animation.core.tween(
                durationMillis = 3400,
                delayMillis = 1800,
            ),
        )
        highlightRange = null
        pendingHighlight = null
    }

    // Место чтения. Пока страница, на которую пришли из записи, не перелистнута,
    // это само место записи, а не верх страницы: иначе «заглянул и закрыл»
    // откатывало бы звук к началу страницы. Перелистнули - верх экрана.
    fun readPlace(): Int = place?.takeIf { it >= offset && it < shownEnd } ?: offset

    /** Это место на экране. */
    fun visible(at: Int): Boolean = at >= offset && at < shownEnd.coerceAtLeast(offset + 1)

    /** Последний абзац, который начинается на экране; null - ни один не начинается. */
    fun lastParagraph(): Int? {
        if (shownEnd <= offset) return null
        return blocks.lastOrNull { it.start >= offset && it.start < shownEnd }?.start
    }

    /**
     * Место, которое уходит на диск, когда листание успокоилось и когда
     * читалку закрыли (06.12.2026). Стоит закладка - она, пока страница не ушла
     * дальше неё: полистал назад - место то же; прыгнул по содержанию или
     * поиску - пока горит «Вернуться», тоже она. Дочитал дальше - закладка
     * снята, и место - как без неё. Без закладки - последний абзац страницы,
     * владелец: «если я просто закрыл или переключился на другое приложение,
     * то считается, что я остановился на последнем абзаце на странице». Место
     * со звука, пока оно на экране, точнее страницы - оно и остаётся; пока
     * говорит голос или играет запись, место ведут они, а страница - верхом.
     */
    fun savePlace(eyes: Boolean) {
        // Читалка уже другой книги (открыли следующую): место этой ушло на
        // диск раньше, а пишется оно в открытую книгу - в чужую не писать.
        if (state.current.value?.id != bk.id) return
        val page = readPlace()
        val s = state.stopOf(bk.id)
        stop = s
        if (s != null && (offset <= s || backTo != null)) {
            state.saveReadChar(s, page)
            return
        }
        val heard = place?.takeIf { visible(it) }
        state.saveReadChar(heard ?: (if (eyes) lastParagraph() else null) ?: page, page)
        stop = state.stopOf(bk.id)
    }

    /**
     * Переход по книге (содержание, полоска, поиск, закладка): прежнее место
     * запоминается, и строка «Вернуться» внизу ведёт назад - и снова сюда.
     */
    fun jumpTo(at: Int, light: Boolean = false) {
        if (!visible(at)) backTo = readPlace()
        landedAt = at
        place = null
        target = at
        pendingHighlight = if (light) at else null
    }

    // Смена способа листать посреди чтения: новое тело читалки открывается на
    // той же странице. Само оно места не знает - переход ему задаётся целью,
    // а цель к этому моменту уже израсходована прежним телом. Без этого
    // страницы ждали бы якоря вечно («Размечаю страницы…»), а прокрутка
    // начиналась бы с первой строки книги и туда же записывала место чтения.
    var pagedNow by remember { mutableStateOf(prefs.readerPaged) }
    LaunchedEffect(prefs.readerPaged) {
        if (pagedNow == prefs.readerPaged) return@LaunchedEffect
        pagedNow = prefs.readerPaged
        target = readPlace()
        place = null
    }

    // Высота панелей - для листания тапом в прокрутке: под панелями текст не
    // читают, и «страница» - это полоса между ними. Помнится и когда панели
    // спрятаны, чтобы не мерить заново при каждом появлении.
    var topBarPx by remember { mutableIntStateOf(0) }
    var bottomBarPx by remember { mutableIntStateOf(0) }

    // Озвучка этой книги: подсвечивается читаемая фраза, а страница идёт за
    // чтецом - когда фраза уходит за край экрана, читалка перелистывает к ней.
    // Пересказ «за N минут» - не эта книга: его знаки к страницам отношения не имеют.
    val speakingHere = speech.active && speech.bookId == bk.id && speech.retell == 0
    val speechRange = if (speakingHere && speech.speaking) speech.range else null
    LaunchedEffect(speech.charOffset, speakingHere, speech.speaking) {
        if (!speakingHere || !speech.speaking) return@LaunchedEffect
        if (speech.charOffset < offset || speech.charOffset >= shownEnd) target = speech.charOffset
    }

    // Запись чтеца поверх текста (29.11.2026, З3): «Слушать» в читалке не
    // уводит на экран плеера - запись играет тут же, фраза подсвечивается по
    // разметке «звук ↔ текст», страница листается сама, как у голоса сервера.
    // Экран плеера остаётся для прослушивания с погашенным экраном и в машине.
    val align by state.alignment.collectAsState()
    var recordHere by remember(bk.id) { mutableStateOf(false) }
    val recordOn = bk.hasAudio && play.bookId == bk.id && (play.playing || recordHere)
    val recordChar = if (recordOn && play.playing) align?.charAt(play.absMs) else null
    val recordRange = recordChar?.let { t.sentenceAt(it) }
    LaunchedEffect(recordRange?.first) {
        val at = recordRange?.first ?: return@LaunchedEffect
        if (at < offset || at >= shownEnd) target = at
    }

    /** Слушать с этой страницы: запись - тут же, поверх текста; без записи - голос сервера. */
    fun listenHere(from: Int = readPlace()) {
        // Плеер внизу всплывает сразу (29.11.2026): видно, что голос пошёл и где пауза.
        bars = true
        if (bk.hasAudio) {
            recordHere = true
            state.listenFrom(from)
        } else {
            app.readAloud.start(bk, t, from)
        }
    }

    // «Слушать» с карточки у книги без записи: голос начинает с места, где
    // книгу открыли, - а не с того, что сейчас на экране (06.12.2026). Раньше
    // ждали первой показанной страницы и брали её верх, а у книги, разбитой
    // целиком, пейджер на кадр встаёт на первую страницу и только потом
    // листает к месту: голос шёл с титула (автор, название) и уводил за
    // собой место чтения. Страница не нужна вовсе: читалка сама листает за
    // голосом.
    val voiceRequest by state.voiceRequest.collectAsState()
    LaunchedEffect(voiceRequest, openedAt) {
        val at = openedAt ?: return@LaunchedEffect
        if (state.takeVoiceRequest(bk.id)) listenHere(at)
    }

    LaunchedEffect(offset, shownEnd, place) {
        // Место чтения пишется на диск, когда листание успокоилось, - и запись
        // подтягивается к нему тем же движением.
        kotlinx.coroutines.delay(700)
        savePlace(eyes = !speakingHere && !recordOn)
    }
    // Голос дочитал дальше закладки - хранилище её сняло, снимаем и с экрана.
    LaunchedEffect(speech.charOffset, play.absMs / 5000) {
        if (stop != null) stop = state.stopOf(bk.id)
    }
    DisposableEffect(Unit) {
        state.readerOpened()
        onDispose {
            savePlace(eyes = !speakingHere && !recordOn)
            // Ушли с экрана - чтение глазами кончилось, журнал подходов об этом узнаёт.
            state.readerClosed()
        }
    }

    // «Напомнить» с полки: пересказ открывается сам, когда место уже встало,
    // - иначе он пересказал бы книгу до первой страницы.
    LaunchedEffect(recapRequest, shownEnd) {
        if (shownEnd > 0 && state.takeRecapRequest(bk.id)) showRecap = true
    }
    // «Разбор» с полки - так же, когда место встало и разбор прочитан.
    val razbor = razbors[bk.id]
    LaunchedEffect(razborRequest, razbor, shownEnd) {
        if (shownEnd > 0 && razbor != null && state.takeRazborRequest(bk.id)) showRazbor = true
    }

    LaunchedEffect(notice) {
        if (notice != null) {
            kotlinx.coroutines.delay(2600)
            notice = null
        }
    }

    // Сколько книги позади: столько бумаги перешло в левую стопку. Место берём
    // верхом экрана, а не readPlace(): стопка меняется от страницы к странице,
    // а не от того, откуда пришли со звука.
    val progress = (offset.toFloat() / t.length.coerceAtLeast(1)).coerceIn(0f, 1f)
    // Толщина книги - от её объёма, и на всю книгу одна: рассказ и эпопея
    // должны выглядеть по-разному, но внутри книги ничего не ездит.
    val thickness = remember(t) { bookThickness(t.length) }
    // Ширина окна - для разворота. Берём у окна, а не у Configuration: масштаб
    // интерфейса меняет плотность, и системные dp разошлись бы с нашими.
    val screenWidth = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val spread = spreadOn(prefs.readerSpread, prefs.readerPaged, screenWidth)
    // Узкий экран показывает половину настоящего разворота - с корешком и
    // полоской соседней страницы за ним. «Всегда одна» оставляет книгу
    // целиком в экране.
    val shape = BookShape(
        thickness = thickness,
        progress = progress,
        spread = spread,
        half = prefs.readerPaged && !spread &&
            prefs.readerPageStyle == Settings.PAGE_VOLUME &&
            prefs.readerSpread != Settings.SPREAD_OFF,
    )
    val card = cardMetrics(look, shape)
    // Колонтитул в нижнем углу страницы: панель прячется, а «где я в книге»
    // хочется видеть всегда.
    // Номер считается от начала самой страницы, а не от верха экрана: в
    // развороте страниц две, и на живой сборке обе показывали один и тот же
    // номер.
    // Во весь экран строки системы нет: время и заряд стоят на странице.
    val time = if (stored.readerFullscreen) listOfNotNull(clock, battery?.let { "$it%" }).joinToString("  ") else ""
    // Сколько текста на обычной странице: медиана последних страниц. По одной
    // нынешней нельзя - страница с картинкой или концом главы почти пустая, и
    // «до конца главы» выходило в тысячу страниц (видно на эмуляторе).
    val pageSizes = remember(bk.id) { ArrayDeque<Int>() }
    var typicalPage by remember(bk.id) { mutableIntStateOf(0) }
    // Начала всех страниц книги, когда она разбита целиком (`WholeBook`).
    var pageStarts by remember(bk.id) { mutableStateOf<IntArray?>(null) }
    // «Читаю детям» (05.12.2026): темп и прикидки - по детскому журналу.
    val posRev by app.state.positionsRev.collectAsState()
    val kidsBook = remember(posRev, bk.id) { app.state.stateOf(bk.id).kids }
    // Темп чтения - из журнала подходов своего вида: «глава 6 мин».
    val journalRev by app.journal.rev.collectAsState()
    val readCpm by androidx.compose.runtime.produceState<Double?>(null, bk.id, kidsBook, journalRev) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                ru.zf.slushalka.stats.Stats.report(app.journal.everywhere().filter { it.kids == kidsBook }).readCpm
            }.getOrNull()
        }
    }
    val marksAt: (Int, PageNo?) -> PageMarks = { at, no ->
        val share = (at.toFloat() / t.length.coerceAtLeast(1)).coerceIn(0f, 1f)
        // Без разбивки (лента, первые секунды книги) - по обычной странице
        // этого экрана, а не по машинописной: иначе номер менялся раз в два-три
        // листания (05.12.2026).
        val step = typicalPage.takeIf { it >= 300 }
        val page = no?.page ?: step?.let { at / it + 1 } ?: t.pageOf(at)
        val total = no?.total ?: step?.let { maxOf(t.length / it + 1, page) } ?: t.pages
        val left = leftLine(t, at, pageStarts, readCpm, kidsBook)
        when (prefs.readerFooter) {
            Settings.FOOTER_NONE -> PageMarks()
            Settings.FOOTER_PAGE -> PageMarks(corner = "$page / $total", clock = time, left = left)
            Settings.FOOTER_PERCENT -> PageMarks(corner = "${(share * 100).roundToInt()}%", clock = time, left = left)
            Settings.FOOTER_BOTH -> PageMarks(
                corner = "$page / $total · ${(share * 100).roundToInt()}%",
                clock = time,
                left = left,
            )
            // Как в типографской книге: автор и название на верхнем поле
            // слева, глава справа (по ней открывается содержание), номер со
            // всем объёмом внизу у наружного края. Без тире вокруг: в книгах
            // номер стоит голым, тире - это из машинописи.
            else -> PageMarks(
                author = t.author.ifBlank { bk.title },
                title = t.title.ifBlank { bk.title },
                chapter = t.chapterAt(at)?.title.orEmpty(),
                number = "$page / $total",
                clock = time,
                left = left,
            )
        }
    }
    val marks = marksAt(offset, null)

    // Пометки книги: маркером в тексте и списком за кнопкой «Пометки».
    val notesRev by app.notes.revision.collectAsState()
    val notes = remember(notesRev, bk.id) { app.notes.of(bk.id) }
    val (selectionColor, noteColor) = inkColors(palette, eink)
    val ink = TextInk(
        highlight = speechRange ?: recordRange ?: highlightRange,
        highlightAlpha = if (speechRange != null || recordRange != null) SPEECH_ALPHA else highlight.value,
        selection = selection,
        notes = remember(notes) { notes.map { it.start..it.end } },
        selectionColor = selectionColor,
        noteColor = noteColor,
        // На e-ink маркер - подчёркивание без плашки: плашка под буквами там
        // растр, и помеченное читалось мутным (23.11.2026).
        underlineNotes = eink,
        stop = stop,
        // Красный, как курсор; на электронной бумаге цвета нет - краской текста.
        stopColor = if (eink) palette.fg else androidx.compose.ui.graphics.Color(0xFFD7372D),
    )
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    // Что сейчас на экране - чтобы тап попадал в видимую страницу, а не в
    // прозрачную соседнюю, которая при растворении лежит на том же месте.
    fun onScreen(start: Int): Boolean = start >= offset && start < shownEnd.coerceAtLeast(offset + 1)

    /** Тап по тексту: снять выделение или открыть пометку под пальцем. true - тап съеден. */
    fun tapText(root: androidx.compose.ui.geometry.Offset): Boolean {
        if (selection != null) {
            selection = null
            return true
        }
        val at = hits.charAt(root, ::onScreen) ?: return false
        val note = notes.firstOrNull { at >= it.start && at < it.end } ?: return false
        editing = note
        editingByVoice = false
        return true
    }

    fun selectTaps(count: Int, root: androidx.compose.ui.geometry.Offset, fallback: Int? = null) {
        val at = hits.charAt(root, ::onScreen) ?: fallback ?: return
        selectionFor(count, t, blocks, at)?.let { selection = it }
    }

    // Долгое нажатие - слово под пальцем, и дальше палец тянет выделение, как
    // в любой читалке (16.11.2026). Раньше долгое нажатие брало абзац целиком,
    // а кусок короче или длиннее выделить было нечем.
    var dragFrom by remember { mutableStateOf<IntRange?>(null) }
    fun longPress(root: androidx.compose.ui.geometry.Offset, fallback: Int?) {
        val at = hits.charAt(root, ::onScreen)
        val word = at?.let { wordAt(t.plain, it) }
        if (word == null) {
            selectTaps(4, root, fallback)
            dragFrom = selection
            return
        }
        selection = word
        dragFrom = word
    }
    fun longDrag(root: androidx.compose.ui.geometry.Offset) {
        val from = dragFrom ?: return
        val at = hits.charAt(root, ::onScreen) ?: return
        val plain = t.plain
        selection = if (at < from.first) {
            var s = at
            while (s > 0 && plain[s - 1].isLetterOrDigit()) s--
            s..from.last
        } else {
            var e = at.coerceAtMost(plain.length)
            while (e < plain.length && plain[e].isLetterOrDigit()) e++
            from.first..maxOf(e, from.last)
        }
    }

    fun quoteOf(r: IntRange): String =
        t.plain.substring(r.first.coerceIn(0, t.length), r.last.coerceIn(r.first, t.length)).trim()

    /**
     * Заметка о странице - без выделения (16.11.2026, владелец: «нет никаких
     * возможностей взять и записать коммент»). Привязана к первой фразе
     * страницы: по ней заметка находится в тексте и в списке.
     */
    fun pageNoteRange(): IntRange {
        val at = readPlace().coerceIn(0, (t.length - 1).coerceAtLeast(0))
        // Фраза, начатая ещё на прошлой странице, - не «эта страница»: берём
        // следующую, если она начинается здесь же.
        val r = t.sentenceAt(at).let { first ->
            if (first.first >= at || first.last + 1 >= shownEnd) first
            else t.sentenceAt((first.last + 1).coerceAtMost(t.length - 1)).takeIf { it.first < shownEnd } ?: first
        }
        var e = r.last
        while (e > r.first && t.plain.getOrNull(e - 1)?.isWhitespace() == true) e--
        return if (e > r.first) r.first..e else at..(at + 1).coerceAtMost(t.length)
    }

    fun newNote(r: IntRange, voice: Boolean) {
        val now = System.currentTimeMillis()
        editing = ru.zf.slushalka.data.Note(
            id = now, start = r.first, end = r.last, quote = quoteOf(r).take(NOTE_QUOTE_MAX),
            text = "", updatedAt = now,
        )
        editingByVoice = voice
    }

    /**
     * Маркер без слов. Перекрывающие его пустые маркеры сливаются в один:
     * перо, проведённое второй раз по той же строке, не плодит дубли.
     */
    fun markRange(r: IntRange) {
        val touching = notes.filter { it.text.isBlank() && it.start <= r.last && it.end >= r.first }
        val from = (touching.map { it.start } + r.first).min()
        val to = (touching.map { it.end } + r.last).max()
        touching.forEach { app.notes.remove(bk.id, it.id) }
        val now = System.currentTimeMillis()
        app.notes.put(
            bk.id,
            ru.zf.slushalka.data.Note(
                id = now, start = from, end = to,
                quote = quoteOf(from..to).take(NOTE_QUOTE_MAX), text = "", updatedAt = now,
            ),
        )
        app.scope.launch { state.syncPush(bk.id) }
    }

    // Закладки (23.11.2026): уголок страницы, кнопка в верхней плашке, список -
    // в «Содержании». Закладка стоит на начале страницы: разбивка меняется с
    // кеглем, а знак книги - нет.
    val bookmarks = remember(notesRev, bk.id) { app.notes.bookmarksOf(bk.id) }
    val pageMarked = bookmarks.any { visible(it.start) }
    fun toggleBookmark() {
        val here = bookmarks.filter { visible(it.start) }
        if (here.isNotEmpty()) {
            here.forEach { app.notes.remove(bk.id, it.id) }
            notice = "Закладка снята"
        } else {
            val at = offset.coerceIn(0, (t.length - 1).coerceAtLeast(0))
            var end = (at + 120).coerceAtMost(t.length)
            while (end < t.length && end > at && t.plain[end - 1].isLetterOrDigit()) end++
            val now = System.currentTimeMillis()
            app.notes.put(
                bk.id,
                ru.zf.slushalka.data.Note(
                    id = now, start = at, end = end,
                    quote = t.plain.substring(at, end).replace('\n', ' ').trim(),
                    text = "", updatedAt = now, kind = ru.zf.slushalka.data.Note.KIND_BOOKMARK,
                ),
            )
            notice = "Закладка"
        }
        app.scope.launch { state.syncPush(bk.id) }
    }

    // Перо: что нарисовали, когда подняли.
    val density = LocalDensity.current
    fun penStroke(stroke: PenStroke) {
        val line = with(density) { (prefs.readerSize * prefs.readerLineHeight).sp.toPx() }
        // Черта под строкой ложится в межстрочье, а то и под последнюю строку
        // абзаца: ищем знак чуть выше пера.
        fun charNear(p: androidx.compose.ui.geometry.Offset): Int? =
            listOf(0f, 0.3f, 0.6f).firstNotNullOfOrNull { k ->
                hits.charAt(p - androidx.compose.ui.geometry.Offset(0f, line * k), ::onScreen)?.takeIf(::visible)
            }
        if (stroke.erase) {
            val chars = stroke.points.mapNotNull(::charNear)
            if (chars.isEmpty()) return
            val lo = chars.min()
            val hi = chars.max()
            val hit = notes.filter { it.start <= hi && it.end > lo }
            val doomed = hit.filter { it.text.isBlank() }
            when {
                doomed.isNotEmpty() -> {
                    doomed.forEach { app.notes.remove(bk.id, it.id) }
                    app.scope.launch { state.syncPush(bk.id) }
                    notice = "Стёр маркер"
                }
                hit.isNotEmpty() -> notice = "Пометку со словами стирают в ней самой"
            }
            return
        }
        val b = stroke.bounds
        val closed = stroke.closed(line)
        val raw = when {
            closed -> hits.select(b)
            // Черта по полю: строки, мимо которых она прошла.
            stroke.vertical(line) -> hits.select(androidx.compose.ui.geometry.Rect(0f, b.top, 100_000f, b.bottom))
            else -> stroke.points.mapNotNull(::charNear).takeIf { it.isNotEmpty() }?.let { it.min()..(it.max() + 1) }
        }
        val range = raw
            ?.let { maxOf(it.first, offset)..minOf(it.last, shownEnd.coerceAtLeast(offset + 1)) }
            ?.takeIf { it.last > it.first }
            ?.let { snapToWords(t.plain, it) }
        if (range == null || range.last - range.first < 2) {
            notice = "Перо не попало по тексту"
            return
        }
        if (closed || stored.readerPen == Settings.PEN_SELECT) {
            selection = range
            return
        }
        markRange(range)
        notice = "Отметил пером"
    }

    // Промывка электронной бумаги: раз в N страниц экран вспыхивает чёрным,
    // потом белым - частичное обновление e-ink копит тень прежних страниц,
    // и к десятой странице белый лист серый.
    var turned by remember { mutableIntStateOf(0) }
    var lastShown by remember { mutableIntStateOf(-1) }
    LaunchedEffect(offset, shownEnd) {
        if (shownEnd <= 0) return@LaunchedEffect
        val every = stored.readerEinkRefresh
        val turnedPage = lastShown >= 0 && offset != lastShown
        lastShown = offset
        if (!eink || every <= 0 || !turnedPage) return@LaunchedEffect
        turned++
        if (turned >= every) {
            turned = 0
            flashSeq++
        }
    }
    LaunchedEffect(flashSeq) {
        if (flashSeq == 0) return@LaunchedEffect
        try {
            flash = 1
            kotlinx.coroutines.delay(EINK_FLASH_BLACK_MS)
            flash = 2
            kotlinx.coroutines.delay(EINK_FLASH_WHITE_MS)
        } finally {
            flash = 0
        }
    }
    // «Вернуться» гаснет, когда ушёл читать дальше от места, куда прыгнул.
    LaunchedEffect(offset, shownEnd) {
        val landed = landedAt ?: return@LaunchedEffect
        if (backTo == null || shownEnd <= offset) return@LaunchedEffect
        val page = (shownEnd - offset).coerceAtLeast(300)
        if (kotlin.math.abs(offset - landed) > page * 8) {
            backTo = null
            landedAt = null
        }
    }
    LaunchedEffect(offset, shownEnd) {
        val size = (shownEnd - offset) / (if (spread) 2 else 1)
        if (size < 300) return@LaunchedEffect
        pageSizes.addLast(size)
        while (pageSizes.size > 12) pageSizes.removeFirst()
        typicalPage = pageSizes.sorted()[pageSizes.size / 2]
    }

    // Плашки узнают о режиме e-ink отсюда: без теней, анимаций и полутонов.
    androidx.compose.runtime.CompositionLocalProvider(
        LocalEink provides eink,
        LocalReaderFullscreen provides stored.readerFullscreen,
    ) {
    Box(Modifier.fillMaxSize().readerBackdrop(tones, look)) {
        // Перо ловится над телом читалки, но под плашками: их кнопки пером
        // нажимаются как пальцем.
        Box(
            Modifier.fillMaxSize().penInput(
                enabled = stored.readerPen != Settings.PEN_OFF && !lasso,
                ink = penInk,
                onStroke = ::penStroke,
            ),
        ) {
            if (prefs.readerPaged) {
                PagedBody(
                    app = app, bookId = bk.id, blocks = blocks, palette = palette, hits = hits,
                    tones = tones, look = look, turn = prefs.readerPageTurn,
                    shape = shape, edges = coverEdges, marksAt = marksAt,
                    margins = margins, onChapters = { showChapters = true }, gap = paragraphGap,
                    styleFor = ::styleFor, isHeading = isHeading,
                    noIndent = noIndent, smallCaps = prefs.readerSmallCaps,
                    imperfect = prefs.readerImperfect,
                    target = target, onTargetUsed = { target = null },
                    onShown = { start, end -> offset = start; shownEnd = end },
                    onTap = ::tapText,
                    onToggleBars = { bars = !bars },
                    onHandTurn = { bars = false },
                    onTaps = { n, root -> selectTaps(n, root) },
                    onLongPress = ::longPress,
                    onLongDrag = ::longDrag,
                    onPicture = { picture = it },
                    ink = ink,
                    keyTurn = keyTurn,
                    instant = eink,
                    swipe = prefs.readerSwipeOn,
                    taps = prefs.readerTaps,
                    onCorner = ::toggleBookmark,
                    onWhole = { starts ->
                        pageStarts = starts
                        if (starts != null) ru.zf.slushalka.data.PageCounts.put(bk.id, starts.size, t.length)
                    },
                )
            } else {
                ScrollBody(
                    app = app, bookId = bk.id, blocks = blocks, palette = palette, hits = hits,
                    tones = tones, look = look, shape = shape, edges = coverEdges, marks = marks,
                    margins = margins, onChapters = { showChapters = true }, gap = paragraphGap,
                    styleFor = ::styleFor, isHeading = isHeading,
                    bars = bars, topBarPx = topBarPx, bottomBarPx = bottomBarPx,
                    target = target, onTargetUsed = { target = null },
                    onShown = { start, end -> offset = start; shownEnd = end },
                    onTap = ::tapText,
                    onToggleBars = { bars = !bars },
                    onHandTurn = { bars = false },
                    onTaps = { n, root -> selectTaps(n, root) },
                    onLongPress = ::longPress,
                    onLongDrag = ::longDrag,
                    onPicture = { picture = it },
                    ink = ink,
                    keyTurn = keyTurn,
                    taps = prefs.readerTaps,
                )
            }
        }
        PenInkLayer(penInk, palette.fg)

        // Закладка на странице - ленточкой из верхнего края, у наружного угла;
        // тап по этому углу её и ставит, и снимает.
        if (pageMarked && prefs.readerPaged) {
            androidx.compose.material3.Icon(
                Glyphs.Bookmark,
                contentDescription = "Закладка",
                tint = palette.fg,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = readerTopInset())
                    .padding(end = maxOf(card.side, 12.dp) + 6.dp)
                    .offset(y = (-4).dp)
                    .size(width = 20.dp, height = 30.dp),
            )
        }

        // Номера заметок на полях (29.11.2026): тап - сама заметка.
        if (selection == null) {
            val numbered = remember(notes) {
                notes.filter { !it.bookmark && it.text.isNotBlank() }.sortedBy { it.start }
                    .mapIndexed { i, n -> NoteMark((n.end - 1).coerceAtLeast(n.start), i + 1, n.id) }
            }
            NoteMarksLayer(
                marks = numbered,
                hits = hits,
                prefer = ::onScreen,
                color = if (eink) palette.fg else selectionColor.copy(alpha = 1f),
                paper = palette.bg,
                onTap = { id ->
                    notes.firstOrNull { it.id == id }?.let {
                        editing = it
                        editingByVoice = false
                    }
                },
            )
        }

        // Ручки выделения - поверх страницы, ниже панелей.
        selection?.let { sel ->
            SelectionHandles(
                selection = sel,
                hits = hits,
                plain = t.plain,
                prefer = ::onScreen,
                color = selectionColor.copy(alpha = 1f),
                onChange = { selection = it },
            )
        }

        if (lasso) {
            LassoLayer(palette) { rect ->
                val picked = hits.select(rect)?.let { snapToWords(t.plain, it) }
                lasso = false
                if (picked == null || picked.last - picked.first < 2) {
                    notice = "Не попал по тексту - попробуй обвести ещё раз"
                } else {
                    selection = picked
                }
            }
        }

        // Нижняя плашка видна, пока есть выделение: действия с ним живут в ней.
        val bottomShown = bars || selection != null

        // Картинка поблизости: карта или план держится под рукой ещё пару
        // страниц после того, как встретилась в тексте.
        val near = remember(offset, t) {
            t.picturesWithCaptions
                .filter { it.file.isNotBlank() }
                .minByOrNull { kotlin.math.abs(it.charOffset - offset) }
                ?.takeIf { kotlin.math.abs(it.charOffset - offset) <= 2 * BookText.PAGE_CHARS }
        }
        // Только вместе с панелями (Ч5): поверх текста плашка закрывала слова.
        near?.takeIf { bars && selection == null }?.let { pic ->
            val file = app.texts.pictureFile(bk.id, pic.file)
            // Пока нижняя плашка на экране, значок картинки стоит над ней, а не под.
            // Без панели - над нижним колонтитулом: во весь экран номер страницы
            // стоит у самого края, и значок его закрывал.
            val lift = with(LocalDensity.current) {
                if (bottomShown) bottomBarPx.toDp() else readerBottomInset() + if (prefs.readerPaged) 26.dp else 0.dp
            }
            PictureChip(file, palette, Modifier.align(Alignment.BottomEnd).padding(bottom = lift).padding(14.dp)) {
                picture = ShownPicture(file, pic.caption, pic.charOffset)
            }
        }

        AnimatedVisibility(
            visible = bars && selection == null,
            enter = barEnter(fromTop = true, eink = eink),
            exit = barExit(fromTop = true, eink = eink),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            // Высота меряется вместе с отступами: по ней прокрутка решает,
            // сколько строк закрыто плашкой, а плашка парит не у края.
            Box(
                Modifier
                    .onSizeChanged { topBarPx = it.height }
                    .onAnyTouch { barsTouched = android.os.SystemClock.uptimeMillis() }
                    .fillMaxWidth()
                    .padding(top = readerTopInset())
                    .padding(horizontal = maxOf(card.side, BAR_INSET), vertical = 6.dp),
            ) {
                BarCard(palette) {
                    Row(
                        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // «Назад» - туда, откуда пришёл (Л2): с полки - на полку, из плеера - в плеер.
                        BarIcon(
                            androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack,
                            if (backToPlayer) "К плееру" else "На полку",
                            palette,
                            onClick = onBack,
                        )
                        // Глава - она же вход в содержание: где я и куда уйти,
                        // в одном месте, а не двумя кнопками.
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showChapters = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            Text(
                                t.chapterAt(offset)?.title?.takeIf { it.isNotBlank() } ?: "Содержание",
                                color = palette.fg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp,
                            )
                            Text(
                                "глава ${t.chapterIndexAt(offset) + 1} из ${t.chapters.size.coerceAtLeast(1)} · содержание",
                                color = palette.dim,
                                maxLines = 1,
                                fontSize = 10.sp,
                            )
                        }
                        BarIcon(
                            if (pageMarked) Glyphs.Bookmark else Glyphs.BookmarkBorder,
                            if (pageMarked) "Снять закладку" else "Закладка",
                            palette,
                        ) { toggleBookmark() }
                        // Поиск по тексту (Ч1): слово - сразу все места, даром и без сети;
                        // «по смыслу» - кнопкой внутри.
                        BarIcon(androidx.compose.material.icons.Icons.Filled.Search, "Поиск", palette) { showSearch = true }
                        // «Аа» - всё, как выглядит страница, одним листом (16.11.2026).
                        BarIcon(Glyphs.TextFields, "Вид страницы", palette) { showSettings = true }
                        // Служебное о книге (картинки, разметка, карточка) - в своё
                        // меню, а не в лист вида: «Аа» был свалкой и из-за этого.
                        BarIcon(androidx.compose.material.icons.Icons.Default.MoreVert, "Книга", palette) { showTools = true }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = bottomShown,
            enter = barEnter(fromTop = false, eink = eink),
            exit = barExit(fromTop = false, eink = eink),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Box(
                Modifier
                    .onSizeChanged { bottomBarPx = it.height }
                    .onAnyTouch { barsTouched = android.os.SystemClock.uptimeMillis() }
                    .fillMaxWidth()
                    .padding(bottom = readerBottomInset())
                    .padding(
                        start = maxOf(card.side, BAR_INSET),
                        end = maxOf(card.side, BAR_INSET),
                        top = 6.dp,
                        bottom = maxOf(card.bottom, BAR_INSET),
                    ),
            ) {
                // Озвучка или запись идут - внизу тот же мини-плеер, что на полке и в
                // карточке (29.11.2026, владелец: «должен внизу вылезать плеер такой
                // же, как если вышел из книги»): абзац и глава назад-вперёд, пауза.
                if (selection == null && (recordOn || speakingHere)) MiniPlayer(
                    app,
                    onOpen = { n -> if (n.kind == ru.zf.slushalka.player.Listening.Kind.RECORD) onListen() },
                    onClose = {
                        if (recordOn) {
                            if (play.playing) app.player.playPause()
                            recordHere = false
                        } else app.readAloud.stop()
                    },
                    onPlayPause = {
                        if (recordOn) {
                            // На паузе дочитал глазами дальше - запись продолжает с этой страницы.
                            val at = recordChar ?: align?.charAt(play.absMs)
                            if (!play.playing && at != null && !visible(at)) listenHere() else app.player.playPause()
                        } else {
                            // То же у голоса (28.11.2026: «поставить на паузу и сразу продолжить там
                            // читать»): с этой страницы, а не с фразы, на которой замолчал.
                            if (!speech.speaking && !visible(speech.charOffset)) app.readAloud.start(bk, t, readPlace())
                            else app.readAloud.playPause()
                        }
                    },
                ) else BarCard(palette, Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    val sel = selection
                    when {
                        sel != null -> SelectionBar(
                            quote = quoteOf(sel),
                            palette = palette,
                            onAsk = {
                                selection = null
                                onAsk(sel.last, null, quoteOf(sel))
                            },
                            onContext = {
                                selection = null
                                onAsk(sel.last, ru.zf.slushalka.ask.Prompts.CONTEXT, quoteOf(sel))
                            },
                            onNote = { newNote(sel, voice = false) },
                            onMarker = {
                                // Маркер без слов - сразу на полях: выделил и отметил,
                                // мысль можно дописать потом тапом по маркеру.
                                markRange(sel)
                                notice = "Отметил маркером"
                                selection = null
                            },
                            onDictionary = { dictWord = quoteOf(sel) },
                            // «Нажал на абзац - "Озвучить"» (28.11.2026): с начала выделенного и дальше по книге.
                            onSpeak = {
                                selection = null
                                listenHere(sel.first)
                            },
                            onCopy = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(quoteOf(sel)))
                                notice = "Скопировал"
                                selection = null
                            },
                            onMore = { showMore = true },
                            onClear = { selection = null },
                            stopHere = stop?.let { it >= sel.first && it < sel.last.coerceAtLeast(sel.first + 1) } == true,
                            onStop = {
                                selection = null
                                val s = stop
                                if (s != null && s >= sel.first && s < sel.last.coerceAtLeast(sel.first + 1)) {
                                    state.clearStop()
                                    stop = null
                                    notice = "Закладка снята"
                                } else {
                                    val at = sel.first.coerceIn(0, (t.length - 1).coerceAtLeast(0))
                                    state.setStop(at)
                                    stop = at
                                    // «Слушать» на панели теперь начнёт отсюда, а не с верха страницы.
                                    place = at
                                    notice = if (s != null) "Закладка переехала сюда" else "Закладка: отсюда продолжишь"
                                }
                            },
                        )

                        else -> {
                            Row(
                                Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val share = (offset * 100L / t.length.coerceAtLeast(1)).toInt().coerceIn(0, 100)
                                Text("$share%", color = palette.dim, fontSize = 11.sp)
                                Spacer(Modifier.width(8.dp))
                                // Полоску можно тянуть: отпустил - книга там (16.11.2026).
                                BookProgress(t, offset, palette, Modifier.weight(1f)) { at ->
                                    jumpTo((at * t.length).toInt().coerceIn(0, (t.length - 1).coerceAtLeast(0)))
                                }
                                Spacer(Modifier.width(8.dp))
                                if (stored.readerFullscreen) {
                                    Text(time, color = palette.dim, fontSize = 11.sp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                LoveLine(alpha = 0.3f, size = 10, color = palette.fg)
                            }
                            // Сколько осталось - как в любой читалке: страниц до конца
                            // главы по нынешней странице, минут - по своему темпу.
                            val left = chapterLeft(t, offset, shownEnd, typicalPage, readCpm, pageStarts)
                            if (left.isNotEmpty()) {
                                Text(
                                    left,
                                    color = palette.dim,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                )
                            }
                            // Сколько уже читал эту книгу - по журналу, со всех
                            // устройств (06.12.2026, владелец: «надо ещё показывать,
                            // сколько по факту читал»). Отдельной строкой: в строку
                            // «до конца главы» на телефоне не влезает.
                            val soFar = remember(offset, kidsBook) {
                                app.journal.spentOn(bk.id, kidsBook, ru.zf.slushalka.stats.Mode.READ)
                            }
                            if (soFar >= 60_000L) {
                                Text(
                                    (if (kidsBook) "уже читали детям " else "уже читал ") + formatSpan(soFar),
                                    color = palette.dim,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                )
                            }
                            // Четыре кнопки без повторов (Ч3): слушать (запись или голос
                            // сервера - одной кнопкой), спросить, справочник (вместе с
                            // разбором), заметки (там же - «заметка о странице»).
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                BarAction(Glyphs.Headphones, "Слушать", palette) { listenHere() }
                                BarAction(Glyphs.AutoAwesome, "Спросить", palette) { showClaude = true }
                                BarAction(Glyphs.MenuBook, "Справочник", palette) {
                                    guideQuery = ""
                                    showGuide = true
                                }
                                BarAction(Glyphs.EditNote, "Заметки", palette, badge = notes.size) { showNotes = true }
                            }
                            if (!bk.hasAudio) {
                                speech.error?.let { err -> Text(err, color = palette.dim, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }

        // Дочитал - предложить поговорить о книге. Раньше дочитанная книга
        // молча уходила на полку.
        val atEnd = shownEnd >= t.length * 0.97 && t.length > 0
        // И следующую книгу серии - «Начнём читать следующую?», как в Литресе
        // (06.12.2026): владелец про сына - «он любит очень читать сериями».
        val next = remember(bk.id, atEnd, shelfLocal, shelfServer) {
            if (!atEnd || onNextBook == null) return@remember null
            val local = shelfLocal.associateBy { it.id }
            val known = shelfServer.mapTo(HashSet()) { it.id }
            val all = shelfServer.map { local[it.id] ?: it } + shelfLocal.filter { it.id !in known }
            val me = all.firstOrNull { it.id == bk.id }?.takeIf { it.series != null } ?: bk
            ru.zf.slushalka.library.SeriesNext.of(me, all) { progressOf(app, it, emptyMap()).done }
                ?.takeIf { it.hasText || it.hasAudio }
        }
        if (atEnd && !talkOffered && !recapOffer) {
            val drop = with(LocalDensity.current) { if (bars && selection == null) topBarPx.toDp() else 0.dp }
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = readerTopInset())
                    .padding(top = drop + 4.dp)
                    .padding(horizontal = maxOf(card.side, BAR_INSET) + 12.dp),
            ) {
                BarCard(palette, Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 4.dp)) {
                    if (next != null) {
                        Text("Дочитал. Дальше в серии:", color = palette.dim, fontSize = 13.sp)
                        Text(
                            shownTitle(next.title),
                            color = palette.fg,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 10.dp, top = 2.dp),
                        )
                    } else {
                        Text("Дочитал. Поговорим о книге?", color = palette.fg, fontSize = 13.sp)
                    }
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { talkOffered = true }) { Text("Потом", color = palette.dim) }
                        TextButton(onClick = {
                            talkOffered = true
                            onTalk(t.length, true)
                        }) { Text("Поговорим", color = palette.fg) }
                        if (next != null) {
                            TextButton(onClick = {
                                talkOffered = true
                                // Место этой книги - на диск сейчас, пока она открыта, и она
                                // прочитана: «дальше» - это и есть «дочитал», а последние
                                // страницы (примечания) не листают - иначе книга так и висела
                                // бы на 97% между «Читаю» и «Отложено».
                                savePlace(eyes = true)
                                state.setFinished(bk.id, true)
                                if (state.stateOf(bk.id).kids && !state.stateOf(next.id).kids) state.setKids(next.id, true)
                                onNextBook?.invoke(next)
                            }) {
                                Text(
                                    if (next.hasText) "Читать дальше" else "Слушать дальше",
                                    color = palette.fg,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Вернулся после перерыва - предложить вспомнить, на чём остановился.
        // Раньше это спрашивал только плеер, а книгу без записи - никто.
        if (recapOffer && !showRecap) {
            val drop = with(LocalDensity.current) { if (bars && selection == null) topBarPx.toDp() else 0.dp }
            // Разбор сервера знает, что было до этой главы: это сразу и даром,
            // а пересказ Claude остаётся «подробнее».
            val chapterNo = t.chapterIndexAt(readPlace()) + 1
            val before = razbor?.chapter(chapterNo)?.before?.takeIf { it.isNotBlank() }
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = readerTopInset())
                    .padding(top = drop + 4.dp)
                    .padding(horizontal = maxOf(card.side, BAR_INSET) + 12.dp),
            ) {
                BarCard(palette, Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 4.dp)) {
                    if (before != null) {
                        var expanded by remember { mutableStateOf(false) }
                        Text(
                            "Что было раньше · до главы $chapterNo",
                            color = palette.fg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(end = 10.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            before,
                            color = palette.fg,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = if (expanded) Int.MAX_VALUE else 5,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .then(
                                    if (expanded) Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                                    else Modifier,
                                )
                                .clickable { expanded = !expanded },
                        )
                        Row {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                state.dismissRecap()
                                showRecap = true
                            }) { Text("Подробнее", color = palette.dim) }
                            TextButton(onClick = { state.dismissRecap() }) { Text("Понятно", color = palette.fg) }
                        }
                    } else {
                        Text(
                            "Давно не открывал. Напомнить, на чём остановился?",
                            color = palette.fg,
                            fontSize = 13.sp,
                        )
                        Row {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { state.dismissRecap() }) { Text("Не надо", color = palette.dim) }
                            TextButton(onClick = {
                                state.dismissRecap()
                                showRecap = true
                            }) { Text("Напомни", color = palette.fg) }
                        }
                    }
                }
            }
        }

        // «Вернуться»: прыгнул по содержанию, полоске, поиску - прежнее место
        // под рукой; тап - туда, и уже оттуда можно обратно.
        backTo?.takeIf { !visible(it) }?.let { back ->
            val lift = with(LocalDensity.current) {
                if (bottomShown) bottomBarPx.toDp() + 8.dp else readerBottomInset() + if (prefs.readerPaged) 30.dp else 12.dp
            }
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = lift, start = maxOf(card.side, BAR_INSET))
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.bg)
                    .border(if (eink) 1.dp else 0.7.dp, palette.fg.copy(alpha = if (eink) 1f else 0.35f), RoundedCornerShape(20.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clickable { jumpTo(back) }
                        .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Icon(Glyphs.Replay, null, tint = palette.fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Вернуться · ${(back * 100L / t.length.coerceAtLeast(1)).toInt()}%",
                        color = palette.fg,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    "✕",
                    color = palette.dim,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { backTo = null; landedAt = null }
                        .padding(start = 6.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                )
            }
        }

        (notice ?: working ?: busy)?.let { line ->
            Text(
                line,
                color = palette.bg,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = with(LocalDensity.current) { if (bottomShown) bottomBarPx.toDp() + 12.dp else 96.dp })
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.fg.copy(alpha = if (eink) 1f else 0.88f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        // Промывка e-ink: на миг весь экран чёрный, потом белый.
        if (flash != 0) {
            Box(Modifier.fillMaxSize().background(if (flash == 1) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White))
        }
    }
    }

    // Выделение снимается кнопкой «назад», а не уводит из книги.
    androidx.activity.compose.BackHandler(enabled = selection != null) { selection = null }

    if (showClaude) {
        // Готовые вопросы по месту: герои текущей главы из справочника и общие.
        val here = t.chapterIndexAt(readPlace())
        val heroes = remember(bk.id, here) {
            app.guide.state(bk.id)?.guide?.characters.orEmpty()
                // Без спойлеров: герои, о которых уже есть записи в последней дочитанной главе.
                .mapNotNull { it.visibleAt(here) }
                .filter { e -> here > 0 && (e.notes.any { it.chapter == here } || e.chapter == here) }
                .take(2)
                .map { "Кто такой ${it.name}?" }
        }
        ClaudeSheet(
            app = app,
            suggestions = heroes + listOfNotNull(
                if (here > 0) "Что было в прошлой главе?" else null,
                "Что сейчас происходит?",
                "Кто здесь главные герои?",
            ).take(4 - heroes.size.coerceAtMost(2)),
            onAsk = { q -> onAsk(readPlace(), q, null) },
            actions = listOf(
                ClaudeAction(Glyphs.History, "Напомнить, что было", "Пересказ последних глав до этой страницы") {
                    showRecap = true
                },
                ClaudeAction(Glyphs.Gesture, "Обвести и спросить", "Обведи пальцем кусок - и спроси про него") {
                    lasso = true
                },
                ClaudeAction(Glyphs.Forum, "Поговорить о книге", "Темы от Claude и разговор - как после книжного клуба") {
                    val at = readPlace()
                    onTalk(at, at >= t.length * 0.97)
                },
            ),
            onClose = { showClaude = false },
        )
    }
    if (showNotes) {
        NotesSheet(
            app = app,
            text = t,
            notes = notes,
            title = t.title.ifBlank { bk.title },
            onGo = { n ->
                showNotes = false
                jumpTo(n.start)
            },
            onEdit = { n -> showNotes = false; editing = n; editingByVoice = false },
            onNewPage = { showNotes = false; newNote(pageNoteRange(), voice = false) },
            onClose = { showNotes = false },
        )
    }
    editing?.let { n ->
        val known = notes.any { it.id == n.id }
        NoteEditor(
            app = app,
            note = n,
            hasMic = hasMic,
            onNeedMic = onNeedMic,
            listenAtOnce = editingByVoice,
            onSave = { body ->
                // Пустая новая пометка - это передумал, а не маркер без слов:
                // выделить без мысли можно и так. Прежнюю пустой не стираем.
                if (body.isNotBlank() || known) {
                    app.notes.put(bk.id, n.copy(text = body))
                    app.scope.launch { state.syncPush(bk.id) }
                    notice = "Пометка на полях"
                }
                editing = null
                selection = null
            },
            onDelete = if (known) {
                {
                    app.notes.remove(bk.id, n.id)
                    app.scope.launch { state.syncPush(bk.id) }
                    editing = null
                }
            } else null,
            onAsk = { body ->
                editing = null
                selection = null
                onAsk(n.end, body.ifBlank { null }, n.quote)
            },
            onClose = { editing = null },
        )
    }

    if (showRate) {
        ReadAloudRateDialog(app, speech.rate) { showRate = false }
    }
    dictWord?.let { word ->
        val sel0 = selection
        DictionarySheet(
            app = app,
            word = word,
            onAskClaude = {
                val at = sel0?.last ?: readPlace()
                selection = null
                onAsk(at, "Что значит «${word.take(80)}» здесь? Коротко: значение и почему так сказано в этом месте.", word)
            },
            onClose = { dictWord = null },
        )
    }
    if (showSettings) {
        ReaderSettingsDialog(app, onClose = { showSettings = false })
    }
    if (showTools) {
        BookToolsSheet(
            app = app,
            onCard = onCard?.let { go -> { showTools = false; go() } },
            onGallery = { showTools = false; showGallery = true },
            onRazbor = razbor?.let { { showTools = false; showRazbor = true } },
            onClose = { showTools = false },
        )
    }
    if (showGallery) {
        PictureGallery(
            app,
            onAsk = { at, q -> showGallery = false; onAsk(at, q, null) },
            onClose = { showGallery = false },
        )
    }
    if (showRecap) {
        RecapSheet(
            app,
            cutoffChar = offset,
            absMs = state.alignment.value?.audioAt(offset) ?: 0L,
            onClose = { showRecap = false },
        )
    }
    if (showChapters) {
        ContentsSheet(
            app = app,
            text = t,
            currentOffset = offset,
            onPick = { start ->
                showChapters = false
                jumpTo(start)
            },
            bookmarks = bookmarks,
            onDeleteBookmark = { n ->
                app.notes.remove(bk.id, n.id)
                app.scope.launch { state.syncPush(bk.id) }
            },
            onClose = { showChapters = false },
        )
    }
    if (showGuide) {
        GuideSheet(
            app = app,
            cutoffChar = readPlace(),
            initialQuery = guideQuery,
            onAsk = { q -> showGuide = false; onAsk(readPlace(), q, null) },
            onGoChapter = { n ->
                t.chapters.getOrNull(n - 1)?.let { c ->
                    showGuide = false
                    jumpTo(c.start)
                }
            },
            onGo = { at, exact ->
                showGuide = false
                jumpTo(at, light = exact)
            },
            onClose = { showGuide = false },
        )
    }
    if (showRazbor) {
        // Разбор - это справочник с вкладки «О книге» (29.11.2026: одна кнопка, один лист).
        GuideSheet(
            app = app,
            cutoffChar = readPlace(),
            onAsk = { q -> showRazbor = false; onAsk(readPlace(), q, null) },
            onGoChapter = { n ->
                t.chapters.getOrNull(n - 1)?.let { c ->
                    showRazbor = false
                    jumpTo(c.start)
                }
            },
            onGo = { at, exact ->
                showRazbor = false
                // Место найдено по цитате - фраза коротко подсвечивается, как у поиска.
                jumpTo(at, light = exact)
            },
            initialTab = "card",
            onClose = { showRazbor = false },
        )
    }
    if (showSearch) {
        SearchSheet(
            app = app,
            book = bk,
            text = t,
            cutoff = readPlace().coerceAtLeast(shownEnd),
            hasMic = hasMic,
            onNeedMic = onNeedMic,
            onGo = { at ->
                showSearch = false
                jumpTo(at, light = true)
            },
            onClose = { showSearch = false },
        )
    }
    picture?.let { shown ->
        ImageViewer(
            shown = shown,
            onAsk = {
                picture = null
                onAsk(shown.charOffset, ru.zf.slushalka.ask.Prompts.picture(shown.caption), null)
            },
            onClose = { picture = null },
        )
    }
    // «Ещё» у выделения: готовые вопросы, справочник по упомянутым героям, а у
    // аудиокниги - «Я тут» и «Слушать отсюда». Лист прежний, кусок уже выбран.
    val sel = selection
    if (showMore && sel != null) {
        val block = blocks.getOrNull(t.blockIndexAt(sel.first))
        if (block == null) {
            LaunchedEffect(sel) { showMore = false }
        } else {
            ParagraphSheet(
                app = app,
                text = t,
                block = block,
                hasAudio = bk.hasAudio,
                playAbsMs = play.absMs,
                lasso = quoteOf(sel),
                lassoEnd = sel.last,
                onAsk = { atChar, q, quote ->
                    showMore = false
                    selection = null
                    onAsk(atChar, q, quote)
                },
                onAnchor = {
                    state.addAnchor(play.absMs, sel.first)
                    notice = "Отметил: карта стала точнее"
                    showMore = false
                    selection = null
                },
                onListen = {
                    showMore = false
                    selection = null
                    listenHere(sel.first)
                },
                onGuide = { q ->
                    showMore = false
                    selection = null
                    guideQuery = q
                    showGuide = true
                },
                onQuoteCard = { quote ->
                    showMore = false
                    selection = null
                    QuoteCard.share(context, quote, t.title.ifBlank { bk.title }, t.author.ifBlank { bk.author }, palette, prefs.readerFont)
                },
                onCopy = { quote ->
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(quote))
                    notice = "Скопировал"
                    showMore = false
                    selection = null
                },
                onClose = { showMore = false },
            )
        }
    } else if (showMore) {
        LaunchedEffect(Unit) { showMore = false }
    }
}

/** Длиннее цитата в пометку не уезжает: абзац целиком - уже не цитата, а глава. */
private const val NOTE_QUOTE_MAX = 2000

/**
 * Вспышка промывки: чёрный держится дольше белого - за это время e-ink
 * успевает перевернуть все частицы, белый лишь стирает след чёрного.
 */
private const val EINK_FLASH_BLACK_MS = 120L
private const val EINK_FLASH_WHITE_MS = 90L

/**
 * «До конца главы 7 стр. · ≈12 мин · книга ≈5 ч» - страницы по обычной
 * странице ([perPage], медиана последних), минуты по темпу из журнала (нет
 * темпа - без минут). Пусто - ещё не знаем, сколько текста на странице.
 */
/** Страниц от знака [from] до знака [to] (не включая его) по началам страниц книги. */
internal fun pagesBetween(starts: IntArray, from: Int, to: Int): Int {
    if (starts.isEmpty() || to <= from) return 0
    fun idx(at: Int): Int {
        var lo = 0
        var hi = starts.size - 1
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= at) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }
    return idx(to - 1) - idx(from) + 1
}

/**
 * Строка колонтитула «глава 6м · книга 4ч 10м» (05.12.2026): от начала
 * страницы [at] до конца главы и книги по своему темпу ([cpm], у детской
 * книги - детскому). Темпа ещё нет - страницами, если книга разбита целиком;
 * нет и разбивки - пусто. У детской книги впереди «детям»: видно, в какую
 * статистику идёт чтение.
 */
internal fun leftLine(t: BookText, at: Int, starts: IntArray?, cpm: Double?, kids: Boolean): List<String> {
    if (t.length == 0 || at >= t.length) return emptyList()
    val nextChapter = t.chapters.firstOrNull { it.start > at }?.start
    val chapterEnd = nextChapter ?: t.length
    val hasChapters = t.chapters.size > 1 && nextChapter != null
    // Каждая часть - полным видом и коротким: на узком телефоне «книга 486 с…»
    // обрезалось (проверено на эмуляторе 05.12.2026), колонтитул берёт
    // самый полный вариант, который влезает.
    val chapter: Pair<String, String>?
    val book: Pair<String, String>
    val speed = cpm?.takeIf { it > 50 }
    if (speed != null) {
        val ch = (chapterEnd - at) / speed
        val bk = (t.length - at) / speed
        // «4ч 10м» (06.12.2026, владелец: «давай все же формат такой: 8ч 20м»).
        chapter = if (hasChapters) ("глава " + minutesLabel(ch)) to ("гл. " + minutesLabel(ch)) else null
        book = ("книга " + minutesLabel(bk)) to ("кн. " + minutesLabel(bk))
    } else if (starts != null) {
        // Страниц после этой - как «до конца главы» в нижней плашке.
        chapter = if (hasChapters) {
            val n = pagesBetween(starts, at, chapterEnd) - 1
            if (n <= 0) "последняя стр. главы" to "конец главы" else "глава $n стр." to "гл. $n"
        } else null
        val m = pagesBetween(starts, at, t.length) - 1
        book = if (m <= 0) "последняя страница" to "конец" else "книга $m стр." to "кн. $m стр."
    } else {
        return if (kids) listOf("детям") else emptyList()
    }
    val full = listOfNotNull(chapter?.first, book.first).joinToString(" · ")
    val short = listOfNotNull(chapter?.second, book.second).joinToString(" · ")
    return buildList {
        if (kids) add("детям · $full")
        // «Детям» - только при полном виде: иначе метка мигала бы от
        // страницы к странице, когда одна строка короче другой.
        add(full)
        add(short)
        chapter?.let { add(it.second) }
    }
}

internal fun chapterLeft(t: BookText, offset: Int, shownEnd: Int, perPage: Int, cpm: Double?, starts: IntArray? = null): String {
    if (shownEnd <= offset || t.length == 0 || perPage <= 0) return ""
    val next = t.chapters.firstOrNull { it.start > offset }?.start ?: t.length
    val inChapter = (next - shownEnd).coerceAtLeast(0)
    // Книга целиком разбита - страницы точные, иначе по обычной странице.
    val pages = starts?.let { pagesBetween(it, shownEnd, next) } ?: ((inChapter + perPage - 1) / perPage)
    val parts = mutableListOf<String>()
    parts += if (pages == 0) "последняя страница главы" else "до конца главы $pages стр."
    if (cpm != null && cpm > 50) {
        if (inChapter > 0) parts += "≈" + minutesLabel(inChapter / cpm)
        val book = (t.length - shownEnd).coerceAtLeast(0)
        if (book > inChapter) parts += "книга ≈" + minutesLabel(book / cpm)
    }
    return parts.joinToString(" · ")
}

/**
 * Нижняя плашка при выделении: кусок строкой сверху, под ним - что с ним
 * сделать. Спросить и контекст уходят к Claude, пометка остаётся на полях.
 */
@Composable
private fun ColumnScope.SelectionBar(
    quote: String,
    palette: ReaderPalette,
    onAsk: () -> Unit,
    onContext: () -> Unit,
    onNote: () -> Unit,
    onMarker: () -> Unit,
    onCopy: () -> Unit,
    onMore: () -> Unit,
    onClear: () -> Unit,
    onDictionary: () -> Unit,
    /** «Слушать отсюда»: запись встаёт на выделенное, у книги без записи - голос; null - кнопки нет. */
    onSpeak: (() -> Unit)? = null,
    /** Закладка «остановился здесь» - поставить на выделенное или, если она тут, снять. */
    onStop: () -> Unit = {},
    stopHere: Boolean = false,
) {
    Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "«${quote.replace('\n', ' ')}»",
            color = palette.dim,
            fontSize = 12.sp,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // Копия - значком у «Снять»: «Ещё» убрано (29.11.2026, владелец: «это
        // "Еще" надо убрать»), а без копии выделение теряло бы полезное.
        BarIcon(Glyphs.ContentCopy, "Копировать", palette, onClick = onCopy)
        TextButton(onClick = onClear) { Text("Снять", color = palette.fg, fontSize = 12.sp) }
    }
    // Пять кнопок. 29.11.2026 их стало четыре: «Ещё» убрано, «Слушать отсюда»
    // ушло в лист абзаца (долгое нажатие), «Контекст и реалии» - вопросом в
    // «Спросить» (до того восемь - на телефоне мелко, на Boox тем более).
    // 01.12.2026 владелец: «если я выделяю слово в книге, то внизу в кнопках
    // должно быть: слушать отсюда» - вернулось пятой: с начала выделенного и
    // дальше по книге, записью или голосом (listenHere). Подпись в две строки -
    // в одну на телефоне не влезает; ряд по верху, чтобы значки стояли в линию.
    // 06.12.2026 владелец: «когда я выделяю какое-то слово, то это может быть
    // ещё и закладка… место, на котором я остановился» - шестой кнопкой,
    // первой: она про то, где ты в книге, остальные - про сам кусок.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        BarAction(
            Glyphs.StopMark,
            // «Тут остановился» не влезал: «остановился» шире кнопки на телефоне.
            if (stopHere) "Снять закладку" else "Отсюда продолжу",
            palette,
            active = stopHere,
            lines = 2,
            onClick = onStop,
        )
        BarAction(Glyphs.Brush, "Маркер", palette, onClick = onMarker)
        BarAction(androidx.compose.material.icons.Icons.Default.Create, "Заметка", palette, onClick = onNote)
        BarAction(Glyphs.QuestionAnswer, "Спросить", palette, onClick = onAsk)
        // Словарь - как в любой читалке: слово уходит в словарь устройства.
        BarAction(Glyphs.Translate, "Словарь", palette, onClick = onDictionary)
        if (onSpeak != null) BarAction(Glyphs.Headphones, "Слушать отсюда", palette, lines = 2, onClick = onSpeak)
    }
}

/** Подсветка читаемой фразы держится ровно, пока говорит движок, - не гаснет, как найденное место. */
private const val SPEECH_ALPHA = 0.42f

/** Темп озвучки. Значения - как у скорости плеера, только у синтеза шаг заметнее. */
@Composable
private fun ReadAloudRateDialog(app: SlushalkaApp, rate: Float, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    PaperSheet(app = app, onClose = onClose, icon = Glyphs.Speed, title = "Темп озвучки", subtitle = formatSpeed(rate)) {
        Spacer(Modifier.height(14.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(0.7f, 0.85f, 1.0f, 1.15f, 1.3f, 1.5f, 1.75f, 2.0f).forEach { r ->
                PaperChip(formatSpeed(r), selected = kotlin.math.abs(rate - r) < 0.01f) {
                    app.readAloud.setRate(r)
                    scope.launch { app.settings.setTtsRate(r) }
                }
            }
        }
        PaperNote("Голос и тембр - в настройках, раздел «Озвучка».", Modifier.padding(top = 12.dp))
    }
}
