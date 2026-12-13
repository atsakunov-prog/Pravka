package ru.zf.slushalka.ui

import kotlin.math.roundToLong

import android.content.Intent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.speech.VoiceInput
import ru.zf.slushalka.data.Note
import ru.zf.slushalka.text.Block
import ru.zf.slushalka.text.BookText

// ------------------------------------------------------------------- жесты

/**
 * Сколько ждать следующего тапа, прежде чем счесть тап одиночным. Столько же у
 * системного двойного нажатия; меньше - и четыре тапа подряд не успеть.
 */
private const val MULTI_TAP_MS = 280L

/**
 * Тапы читалки: одиночный листает и прячет плашки, два подряд выделяют слово,
 * три - фразу, четыре - абзац, долгое нажатие - тоже абзац.
 *
 * Одиночный тап приходит с задержкой [MULTI_TAP_MS]: пока не ясно, не начало
 * ли это серии, страницу листать нельзя - иначе двойной тап по слову у края
 * перелистывал бы две страницы. Серия, наоборот, отдаётся сразу на каждом
 * тапе: слово выделяется под пальцем, третий тап расширяет его до фразы.
 * Смахивание пейджер и прокрутка съедают сами - тогда жест тут отменяется.
 */
suspend fun PointerInputScope.detectReaderTaps(
    onTap: (Offset) -> Unit,
    onTaps: (count: Int, Offset) -> Unit,
    onLongPress: (Offset) -> Unit,
    /**
     * Палец после долгого нажатия поехал - выделение тянется за ним, как в
     * любой читалке (16.11.2026: выделить кусок для заметки иначе было нечем,
     * кроме серии тапов).
     */
    onLongDrag: (Offset) -> Unit = {},
    /**
     * Смахивание без пейджера (электронная бумага, 23.11.2026): страница не
     * едет за пальцем - каждый кадр там мерцание, - а встаёт сразу, когда
     * палец ушёл вбок. -1 - назад, +1 - вперёд. null - смахивание съедает
     * пейджер, как раньше.
     */
    onSwipe: ((Int) -> Unit)? = null,
    /**
     * Тап, который не ждёт серии: на e-ink край листает сразу, без паузы
     * [MULTI_TAP_MS] - на медленном экране она читалась как задержка. Слово
     * у края тогда выделяется долгим нажатием, а не двойным тапом.
     */
    immediate: (Offset) -> Boolean = { false },
    /**
     * Откуда смахивание листает: палец, начавший вне полосы, - жест к
     * системе, не к книге (13.12.2026, [swipeBand]).
     */
    swipeFrom: (Offset) -> Boolean = { true },
) = coroutineScope {
    var series = 0
    var lastUp = 0L
    var lastPos = Offset.Zero
    var single: Job? = null
    val near = 48.dp.toPx()
    val swipeSlop = 36.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        val joins = series > 0 &&
            down.uptimeMillis - lastUp < MULTI_TAP_MS &&
            (down.position - lastPos).getDistance() < near
        // Второй палец по тому же месту - первый тап уже не одиночный.
        if (joins) single?.cancel()
        var cancelled = false
        var swiped = 0f
        var lifted = false
        // Смахивание у верха и низа экрана не листает: там шторка и жест к
        // другому приложению. Такой палец - просто «уехал», как без смахивания.
        val swipeHere = onSwipe != null && swipeFrom(down.position)
        // Палец уехал дальше дрожи - это жест, а не тап: смахивание снизу к
        // другому приложению, прокрутка, промах. Ни листать, ни выделять от
        // него нельзя (08.12.2026: без смахивания страницы тап - единственный
        // оборот, и смахнувший к другому приложению иначе листал бы книгу).
        var drifted = false
        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            // Как waitForUpOrCancellation, но палец, ушедший вбок, - это
            // смахивание (если оно листает), а ушедший куда угодно - не тап.
            var result: androidx.compose.ui.input.pointer.PointerInputChange? = null
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) { cancelled = true; break }
                val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                val moved = change.position - down.position
                if (swipeHere && kotlin.math.abs(moved.x) > swipeSlop && kotlin.math.abs(moved.x) > kotlin.math.abs(moved.y) * 1.3f) {
                    swiped = moved.x
                    lifted = !change.pressed
                    break
                }
                if (moved.getDistance() > viewConfiguration.touchSlop) {
                    drifted = true
                    // Без смахивания ждать нечего; со смахиванием палец ещё
                    // может уйти вбок - тогда это оно.
                    if (!swipeHere) break
                }
                if (!change.pressed) { result = change; break }
            }
            result
        }
        // Палец уехал, но до вбок на swipeSlop не добрался, пока шло время
        // долгого нажатия: медленное смахивание или занятый кадр. Долгим
        // нажатием он уже не станет - ждём, куда доедет, иначе жест молча
        // пропадал (13.12.2026: на эмуляторе - каждое третье смахивание).
        if (up == null && drifted && swipeHere && swiped == 0f && !cancelled) {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                val moved = change.position - down.position
                if (kotlin.math.abs(moved.x) > swipeSlop && kotlin.math.abs(moved.x) > kotlin.math.abs(moved.y) * 1.3f) {
                    swiped = moved.x
                    lifted = !change.pressed
                    break
                }
                if (!change.pressed) break
            }
        }
        if (drifted && swiped == 0f) {
            series = 0
            return@awaitEachGesture
        }
        if (swiped != 0f) {
            // Остаток смахивания - тот же палец: доедаем, лист встаёт сразу.
            series = 0
            onSwipe?.invoke(if (swiped < 0f) 1 else -1)
            // Быстрый взмах узнаётся уже на подъёме пальца - тогда доедать
            // нечего: ждать «отпустил» значило съесть следующий жест целиком
            // (13.12.2026: на эмуляторе каждое второе смахивание пропадало).
            if (!lifted) do {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            return@awaitEachGesture
        }
        if (up == null) {
            series = 0
            if (!cancelled) {
                onLongPress(down.position)
                // Остаток жеста - тот же палец, пусть его не примут за
                // смахивание; куда он едет - туда тянется выделение.
                var last = down.position
                do {
                    val event = awaitPointerEvent()
                    event.changes.forEach { it.consume() }
                    val at = event.changes.firstOrNull { it.pressed }?.position
                    if (at != null && (at - last).getDistance() > 4f) {
                        last = at
                        onLongDrag(at)
                    }
                } while (event.changes.any { it.pressed })
            }
            return@awaitEachGesture
        }
        up.consume()
        series = if (joins) series + 1 else 1
        lastUp = up.uptimeMillis
        lastPos = up.position
        val pos = up.position
        if (series == 1 && immediate(pos)) {
            series = 0
            onTap(pos)
        } else if (series == 1) {
            single = launch {
                delay(MULTI_TAP_MS)
                onTap(pos)
            }
        } else {
            onTaps(series.coerceAtMost(4), pos)
            // Пятый тап начинает заново, а не держит абзац вечно.
            if (series >= 4) series = 0
        }
    }
}

/**
 * Куда ведёт тап по странице: -1 - назад, +1 - вперёд, 0 - панели.
 * «Половины» - правая вперёд, левая назад, панели - полоса у верха.
 * «Края листают» - края листают, середина - панели (края по [EDGE] ширины;
 * 13.12.2026 вечером шире, владелец: «побольше сбоку области для
 * перелистывания»). «Вперёд везде» - для одной руки: назад только левый край,
 * панели - верхняя полоса, остальное вперёд.
 */
fun tapZone(taps: String, x: Float, y: Float, width: Float, height: Float): Int = when (taps) {
    ru.zf.slushalka.data.Settings.TAPS_HALVES -> when {
        y < height * TOP_BAND -> 0
        x < width / 2f -> -1
        else -> 1
    }
    ru.zf.slushalka.data.Settings.TAPS_FORWARD -> when {
        y < height * TOP_BAND -> 0
        x < width * 0.25f -> -1
        else -> 1
    }
    else -> when {
        x < width * EDGE -> -1
        x > width * (1f - EDGE) -> 1
        else -> 0
    }
}

/** Полоса у верха страницы, тап по которой - панели (у «Половин» и «Вперёд везде»). */
private const val TOP_BAND = 0.15f

/** Край «Края листают»: доля ширины с каждой стороны (была 0,28 - середина 44 %). */
const val EDGE = 0.36f

/**
 * Смахивание листает, только если палец начал в средней полосе по высоте
 * (13.12.2026, владелец: «по вертикали посередине перелистывание свайпом.
 * Так, чтобы свайпы снизу экрана не листали страницу. И сверху тоже»).
 * Снизу - жест к другому приложению (08.12.2026 он листал книгу), сверху -
 * шторка. Тап по краю листает во всю высоту, как раньше.
 */
fun swipeBand(y: Float, height: Float): Boolean =
    y >= height * SWIPE_EDGE && y <= height * (1f - SWIPE_EDGE)

/** Сколько высоты сверху и снизу смахивание не листает. */
const val SWIPE_EDGE = 0.2f

/**
 * Пейджер и загиб под пальцем ловят смахивание сами - им полосу
 * [swipeBand] ставит этот сторож: палец, начавший у верха или низа и
 * уехавший дальше дрожи, съедается на первом проходе, и лист за ним не
 * едет. Тап у верха и низа не трогает - он ещё не уехал. Перо и мышь мимо.
 */
fun Modifier.swipeBandGuard(enabled: Boolean): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitEachGesture {
        val pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial
        val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
        if (down.type != androidx.compose.ui.input.pointer.PointerType.Touch) return@awaitEachGesture
        if (swipeBand(down.position.y, size.height.toFloat())) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        var gone = false
        while (true) {
            val event = awaitPointerEvent(pass)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            // Пейджер берёт жест, когда ход по оси дорос до той же дрожи, -
            // сторож срабатывает не позже и раньше него по проходу.
            if (!gone && (change.position - down.position).getDistance() >= slop) gone = true
            if (gone) event.changes.forEach { it.consume() }
            if (!change.pressed) break
        }
    }
}

/**
 * Сколько панели читалки стоят без касания, прежде чем уехать (13.12.2026,
 * владелец: «пускай они сами тоже убираются через 5-10 сек»).
 */
const val BARS_HIDE_MS = 7_000L

/**
 * Любое касание внутри - сигнал «панелью пользуются», жест при этом не
 * съедается: кнопки и полоска книги работают как прежде. Тянешь полоску -
 * события идут, и панель не уезжает из-под пальца.
 */
fun Modifier.onAnyTouch(block: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            block()
        }
    }
}

/** Слово под этим местом: буквы, цифры и дефис внутри слова («по-моему»). */
fun wordAt(plain: String, at: Int): IntRange? {
    if (plain.isEmpty()) return null
    val i = at.coerceIn(0, plain.length - 1)
    fun inWord(k: Int): Boolean {
        val c = plain[k]
        if (c.isLetterOrDigit()) return true
        // Дефис и апостроф - часть слова, только если с обеих сторон буквы.
        return (c == '-' || c == '\'' || c == '’') &&
            k > 0 && k < plain.length - 1 && plain[k - 1].isLetter() && plain[k + 1].isLetter()
    }
    var s = i
    if (!inWord(s)) {
        // Попали в пробел или знак: слово слева, если оно вплотную.
        if (s > 0 && inWord(s - 1)) s-- else return null
    }
    var e = s
    while (s > 0 && inWord(s - 1)) s--
    while (e < plain.length && inWord(e)) e++
    // Конец - за последней буквой: так же меряют подсветка и цитата.
    return if (e > s) s..e else null
}

/** Абзац, в котором это место, - без перевода строки в конце. */
fun paragraphAt(text: BookText, blocks: List<Block>, at: Int): IntRange? {
    val b = blocks.getOrNull(text.blockIndexAt(at))?.takeIf { it.picture == null && it.text.isNotBlank() }
        ?: return null
    return b.start..(b.start + b.text.length)
}

/** Кусок по числу тапов: два - слово, три - фраза, четыре - абзац. */
fun selectionFor(count: Int, text: BookText, blocks: List<Block>, at: Int): IntRange? = when (count) {
    2 -> wordAt(text.plain, at)
    3 -> text.sentenceAt(at).let { r ->
        // Фраза без хвостовых пробелов: выделение не должно висеть в пустоте.
        var e = r.last
        while (e > r.first && text.plain.getOrNull(e - 1)?.isWhitespace() == true) e--
        r.first..e
    }
    else -> paragraphAt(text, blocks, at)
}?.takeIf { it.last > it.first }

// ------------------------------------------------------------- кнопки листания

/** Просьба перелистнуть кнопкой: направление и номер - два нажатия подряд оба срабатывают. */
data class KeyTurn(val dir: Int, val seq: Int)

/**
 * Листание кнопками: у электронных книг они физические (PageUp/PageDown, у
 * некоторых - стрелки), на телефоне - громкость. Activity ловит клавишу и,
 * если читалка открыта ([listener]), отдаёт ей направление.
 */
object PageKeys {
    @Volatile
    var listener: ((Int) -> Unit)? = null

    /** +1 - вперёд, -1 - назад, 0 - не наша клавиша. Громкость - только если [volumeKeys]. */
    fun direction(keyCode: Int, volumeKeys: Boolean): Int = when (keyCode) {
        android.view.KeyEvent.KEYCODE_PAGE_DOWN,
        android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
        android.view.KeyEvent.KEYCODE_SPACE -> +1
        android.view.KeyEvent.KEYCODE_PAGE_UP,
        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
        android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeys) +1 else 0
        android.view.KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeys) -1 else 0
        else -> 0
    }
}

// ------------------------------------------------------------------ краска

/**
 * Что лежит поверх букв: найденная фраза (гаснет), выделение и пометки.
 * Одним набором, чтобы страница и прокрутка рисовали одно и то же.
 */
data class TextInk(
    val highlight: IntRange? = null,
    val highlightAlpha: Float = 0f,
    val selection: IntRange? = null,
    val notes: List<IntRange> = emptyList(),
    val selectionColor: Color = Color.Transparent,
    val noteColor: Color = Color.Transparent,
    /** Подчёркивать пометки - на e-ink, где цветной маркер выходит бледно-серым. */
    val underlineNotes: Boolean = false,
    /** Закладка «остановился здесь»: знак слова, перед которым красный курсор с каплей. */
    val stop: Int? = null,
    val stopColor: Color = Color.Transparent,
)

/**
 * Цвета выделения и пометок под бумагу. Пометка - как маркер на полях, тёплая
 * и полупрозрачная: текст под ней читается. Выделение - холодное, чтобы с
 * пометкой не путалось.
 */
fun inkColors(palette: ReaderPalette, eink: Boolean = false): Pair<Color, Color> {
    val dark = palette.bg.luminance() < 0.5f
    // На электронной бумаге цвета нет: выделение - ощутимо серое, пометка -
    // одно подчёркивание (см. TextInk.underlineNotes). Серая плашка под
    // буквами там растр, и помеченный кусок читался мутным (23.11.2026).
    if (eink) return palette.fg.copy(alpha = 0.28f) to Color.Transparent
    val selection = Color(0xFF4A7BD0).copy(alpha = if (dark) 0.38f else 0.26f)
    val note = Color(0xFFE2B84A).copy(alpha = if (dark) 0.26f else 0.34f)
    return selection to note
}

// ----------------------------------------------------------------- плашки

/** Отступ плашки от края экрана, когда у страницы своего поля нет. */
val BAR_INSET = 10.dp

/**
 * Сверху у читалки: строка состояния, а во весь экран (её нет) - вырез
 * камеры, чтобы буквы не уходили под глазок. Разбивка на страницы и рисунок
 * страницы берут одно и то же число, иначе низ полосы расходится.
 */
@Composable
fun readerTopInset(): androidx.compose.ui.unit.Dp =
    // Во весь экран полосы системы не в счёт вовсе, даже когда они на миг
    // видны: любое окно поверх книги (лист «Вид», вопрос) возвращает строку
    // состояния, и страница съезжала бы вниз и переразбивалась (эмулятор,
    // 16.11.2026). Остаётся только вырез камеры.
    (if (LocalReaderFullscreen.current) WindowInsets.displayCutout
    else WindowInsets.statusBars.union(WindowInsets.displayCutout))
        .asPaddingValues().calculateTopPadding()

/**
 * Сверху у страницы: у листа во весь экран (плоско, «Бумага») в режиме «во весь
 * экран» вырез камеры не в счёт - колонтитул встаёт к краю, как внизу номер
 * страницы. Владелец 29.11.2026, с телефона и Fold: «колонтитул всё равно ниже
 * камеры… камера будет немножко перекрывать колонтитул, ничего страшного».
 * Панели читалки по-прежнему отходят от выреза ([readerTopInset]), книга и
 * колода - тоже: их край под камерой читался бы поломкой.
 */
@Composable
fun pageTopInset(look: PageLook): androidx.compose.ui.unit.Dp =
    if (look.full && LocalReaderFullscreen.current) 0.dp else readerTopInset()

/** Снизу у читалки: панель навигации, а во весь экран - только вырез, если он внизу. */
@Composable
fun readerBottomInset(): androidx.compose.ui.unit.Dp =
    (if (LocalReaderFullscreen.current) WindowInsets.displayCutout
    else WindowInsets.navigationBars.union(WindowInsets.displayCutout))
        .asPaddingValues().calculateBottomPadding()

/** Читалка во весь экран: полосы системы спрятаны, их отступы не в счёт. */
val LocalReaderFullscreen = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Время для страницы во весь экран: часов системы не видно, а который час, знать хочется. */
fun clockNow(): String = java.time.LocalTime.now().let { "%d:%02d".format(it.hour, it.minute) }

/**
 * Заряд в процентах - рядом с часами внизу страницы во весь экран: строки
 * системы там не видно, а на читалке заряд - первое, что хочется знать
 * (23.11.2026). null - система не сказала.
 */
fun batteryNow(context: android.content.Context): Int? = runCatching {
    val bm = context.getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
    bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
}.getOrNull()

/**
 * Сколько читать: «8ч 20м», «12м» (06.12.2026, владелец: «давай все же формат
 * такой: 8ч 20м»; до того день побыло «8:20», ещё раньше - «8 ч 20 мин»).
 * Тот же вид, что у всех длительностей ([formatSpan]), но минуты
 * округляются, а меньше минуты не бывает: последняя страница - это «1м», а
 * не ноль.
 */
fun minutesLabel(min: Double): String = hoursMinutes(min.roundToLong().coerceAtLeast(1))

private val BAR_SHAPE = RoundedCornerShape(18.dp)

// Плашки выезжают из-за края, к которому прижаты, а не проявляются на месте:
// так видно, откуда они и куда уйдут. Уход короче появления - ждать его незачем.
fun barEnter(fromTop: Boolean, eink: Boolean = false): androidx.compose.animation.EnterTransition =
    if (eink) androidx.compose.animation.EnterTransition.None
    else slideInVertically(tween(260, easing = FastOutSlowInEasing)) { if (fromTop) -it else it } +
        fadeIn(tween(180))

// На e-ink плашки появляются и уходят разом: выезд - дюжина перерисовок с
// шлейфом на электронной бумаге.
fun barExit(fromTop: Boolean, eink: Boolean = false): androidx.compose.animation.ExitTransition =
    if (eink) androidx.compose.animation.ExitTransition.None
    else slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { if (fromTop) -it else it } +
        fadeOut(tween(160))

/** Читалка в режиме e-ink: плашки без теней и анимаций, кромка чёткая. */
val LocalEink = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * Плашка читалки: карточка над страницей с тенью, а не полоса поперёк неё.
 * В тёмной теме тень не видна, поэтому карточку там поднимает подсветка фона
 * и кромка; в светлой кромка еле заметна, работает тень.
 */
@Composable
fun BarCard(
    palette: ReaderPalette,
    inner: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = palette.bg.luminance() < 0.5f
    val eink = LocalEink.current
    val face = if (dark && !eink) lerp(palette.bg, palette.fg, 0.07f) else palette.bg
    Column(
        Modifier
            .fillMaxWidth()
            // Тень на электронной бумаге - серое пятно: там карточку держит
            // чёткая чёрная кромка.
            .then(
                if (eink) Modifier else Modifier.shadow(
                    elevation = if (dark) 6.dp else 12.dp,
                    shape = BAR_SHAPE,
                    ambientColor = Color.Black.copy(alpha = 0.25f),
                    spotColor = Color.Black.copy(alpha = 0.35f),
                )
            )
            .background(face, BAR_SHAPE)
            .border(
                if (eink) 1.5.dp else 0.5.dp,
                if (eink) palette.fg else palette.fg.copy(alpha = if (dark) 0.16f else 0.08f),
                BAR_SHAPE,
            )
            .then(inner),
        content = content,
    )
}

/**
 * Кнопка нижней плашки: значок и подпись под ним. Подписи оставлены нарочно -
 * значки у «Справочника» и «Пометок» без слов не угадать.
 */
@Composable
fun RowScope.BarAction(
    icon: ImageVector,
    label: String,
    palette: ReaderPalette,
    badge: Int = 0,
    active: Boolean = false,
    lines: Int = 1,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) palette.fg.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(icon, contentDescription = label, tint = palette.fg, modifier = Modifier.size(22.dp))
            if (badge > 0) {
                Text(
                    if (badge > 99) "99+" else badge.toString(),
                    color = palette.bg,
                    fontSize = 9.sp,
                    // Счётчик - у правого верхнего угла значка, а не на нём:
                    // раньше кружок ложился прямо на значок и закрывал его.
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 11.dp, y = (-5).dp)
                        .clip(CircleShape)
                        .background(palette.fg.copy(alpha = 0.75f))
                        .padding(horizontal = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        // lines = 2 - подпись в две строки (01.12.2026: «Слушать отсюда» пятой
        // кнопкой у выделения - в одну строку на телефоне только «Слушать отсю…»).
        Text(
            label,
            color = palette.fg,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** Значок верхней плашки: без подписи, их там мало и они привычные. */
@Composable
fun BarIcon(icon: ImageVector, label: String, palette: ReaderPalette, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Icon(icon, contentDescription = label, tint = palette.fg, modifier = Modifier.size(22.dp))
    }
}

/**
 * Где я в книге - полоской: заполнено прочитанное, засечки - начала глав.
 * Цифры рядом, а полоска для глаза: сколько осталось, видно без счёта.
 */
@Composable
fun BookProgress(
    text: BookText,
    offset: Int,
    palette: ReaderPalette,
    modifier: Modifier = Modifier,
    /**
     * Полоску можно тянуть и тапать (16.11.2026): отпустил - книга там. Пока
     * тянешь, бегунок показывает, куда придёшь. null - только показывает.
     */
    onSeek: ((Float) -> Unit)? = null,
) {
    val length = text.length.coerceAtLeast(1)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val share = dragging ?: (offset.toFloat() / length).coerceIn(0f, 1f)
    val ticks = remember(text) { text.chapters.map { it.start.toFloat() / length } }
    val seek by androidx.compose.runtime.rememberUpdatedState(onSeek)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(if (onSeek != null) 24.dp else 10.dp)
            .then(
                if (onSeek == null) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var at = (down.position.x / size.width).coerceIn(0f, 1f)
                        dragging = at
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull() ?: break
                            c.consume()
                            if (!c.pressed) break
                            at = (c.position.x / size.width).coerceIn(0f, 1f)
                            dragging = at
                        }
                        dragging = null
                        seek?.invoke(at)
                    }
                }
            ),
    ) {
        val y = size.height / 2
        val h = 3.dp.toPx()
        val round = androidx.compose.ui.geometry.CornerRadius(h / 2, h / 2)
        drawRoundRect(
            palette.fg.copy(alpha = 0.14f),
            topLeft = Offset(0f, y - h / 2),
            size = androidx.compose.ui.geometry.Size(size.width, h),
            cornerRadius = round,
        )
        drawRoundRect(
            palette.fg.copy(alpha = 0.55f),
            topLeft = Offset(0f, y - h / 2),
            size = androidx.compose.ui.geometry.Size(size.width * share, h),
            cornerRadius = round,
        )
        if (dragging != null) drawCircle(palette.fg, radius = 7.dp.toPx(), center = Offset(size.width * share, y))
        // Засечки глав - только если их не частокол: у сборника рассказов на
        // сотню глав полоска превратилась бы в штрихкод.
        if (ticks.size in 2..60) {
            val tick = 1.dp.toPx()
            ticks.drop(1).forEach { t ->
                drawRect(
                    palette.bg.copy(alpha = 0.9f),
                    topLeft = Offset(size.width * t - tick / 2, y - h / 2),
                    size = androidx.compose.ui.geometry.Size(tick, h),
                )
            }
        }
    }
}

// --------------------------------------------------------------- лист Claude

/** Что умеет Claude из читалки - одним листом, а не россыпью кнопок на плашке. */
data class ClaudeAction(val icon: ImageVector, val title: String, val hint: String, val run: () -> Unit)

/**
 * Лист «Спросить» (29.11.2026, Ч7): сверху строка вопроса и готовые вопросы по
 * месту - как «Ask this Book» у Kindle; ниже короче: напомнить, обвести,
 * поговорить. Раньше это было меню из семи строк, и до самого вопроса - два
 * касания.
 */
@Composable
fun ClaudeSheet(
    app: SlushalkaApp,
    /** Готовые вопросы по месту: «Кто такой Август?», «Что было в прошлой главе?». */
    suggestions: List<String>,
    /** Вопрос - в окно вопроса; null - открыть его пустым (там микрофон и настройки). */
    onAsk: (String?) -> Unit,
    actions: List<ClaudeAction>,
    onClose: () -> Unit,
) {
    var question by remember { mutableStateOf("") }
    PaperSheet(
        app = app,
        onClose = onClose,
        icon = Glyphs.AutoAwesome,
        title = "Спросить о книге",
        subtitle = "Claude знает книгу до этой страницы - и не знает, что дальше",
    ) {
        Spacer(Modifier.height(10.dp))
        PaperField(
            value = question,
            onValue = { question = it },
            placeholder = "Спроси о книге",
            maxLines = 3,
            leading = Glyphs.QuestionAnswer,
        ) {
            PaperIconButton(
                if (question.isBlank()) Glyphs.Mic else Icons.AutoMirrored.Filled.Send,
                if (question.isBlank()) "Голосом и с настройками" else "Спросить",
                active = question.isNotBlank(),
            ) {
                onClose()
                onAsk(question.trim().ifBlank { null })
            }
        }
        if (suggestions.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { q -> PaperChip(q, selected = false) { onClose(); onAsk(q) } }
            }
        }
        Spacer(Modifier.height(10.dp))
        actions.forEach { a ->
            PaperRow(a.icon, a.title, a.hint) { onClose(); a.run() }
        }
        Spacer(Modifier.height(8.dp))
        PaperNote("Зажми слово и веди палец - выделится кусок; ручками его можно подправить. Про кусок можно спросить или записать заметку.")
    }
}

// -------------------------------------------------------------- пометки

/**
 * Пометка на полях: выделенный кусок сверху, мысль под ним - словами или
 * голосом. Голос дописывается к набранному, а не затирает его: начал пальцем,
 * договорил вслух.
 */
@Composable
fun NoteEditor(
    app: SlushalkaApp,
    note: Note,
    hasMic: () -> Boolean,
    onNeedMic: () -> Unit,
    /** Открыли кнопкой микрофона - слушать сразу. */
    listenAtOnce: Boolean = false,
    onSave: (String) -> Unit,
    onDelete: (() -> Unit)?,
    onAsk: ((String) -> Unit)?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(note.text) }
    var listening by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val voice = remember { VoiceInput(context) }
    DisposableEffect(Unit) { onDispose { voice.cancel() } }

    fun toggleVoice() {
        if (listening) {
            voice.stop()
            return
        }
        if (!hasMic()) return onNeedMic()
        val base = text.trimEnd()
        fun joined(heard: String) = if (base.isBlank()) heard else "$base $heard"
        voice.onText = { text = joined(it) }
        voice.onEnd = { heard ->
            listening = false
            if (heard.isNotBlank()) text = joined(heard)
        }
        voice.onError = { listening = false; error = it }
        error = null
        voice.start()
        listening = true
    }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        if (listenAtOnce) toggleVoice()
        else {
            // Лист сперва выезжает: фокус до того, как поле легло, не берётся.
            kotlinx.coroutines.delay(250)
            runCatching { focus.requestFocus() }
        }
    }

    PaperSheet(
        app = app,
        onClose = onClose,
        icon = Glyphs.EditNote,
        title = if (note.text.isBlank()) "Заметка" else "Заметка на полях",
        actions = {
            if (onDelete != null) PaperIconButton(Icons.Default.Delete, "Удалить", onClick = onDelete)
        },
    ) {
        Spacer(Modifier.height(10.dp))
        PaperQuote(note.quote.take(400) + if (note.quote.length > 400) "…" else "", maxLines = 5)
        Spacer(Modifier.height(12.dp))
        val c = MaterialTheme.colorScheme
        Row(verticalAlignment = Alignment.Top) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 110.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.surfaceContainerHigh)
                    .border(if (LocalEink.current) 1.dp else 0.5.dp, c.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(14.dp),
            ) {
                if (text.isEmpty()) {
                    Text(if (listening) "Слушаю…" else "Что подумалось…", style = bookBody(), color = c.onSurfaceVariant)
                }
                // Поле - во всю рамку и сразу с клавиатурой (16.11.2026): было в
                // одну строку у верха рамки, тап по пустой рамке шёл мимо, и
                // записать мысль казалось нечем.
                androidx.compose.foundation.text.BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = bookBody().copy(color = c.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(c.onSurface),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 82.dp).focusRequester(focus),
                )
            }
            Spacer(Modifier.width(8.dp))
            PaperIconButton(Glyphs.Mic, if (listening) "Хватит" else "Надиктовать", active = listening) { toggleVoice() }
        }
        if (listening) PaperNote("Слушаю… тапни микрофон, когда договоришь.", Modifier.padding(top = 6.dp))
        error?.let { PaperError(it) }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onAsk != null) PaperButton("Спросить", icon = Glyphs.QuestionAnswer) { voice.cancel(); onAsk(text) }
            Spacer(Modifier.weight(1f))
            PaperButton("Сохранить", icon = Glyphs.Bookmark, primary = true) { voice.cancel(); onSave(text.trim()) }
        }
    }
}

/** Все пометки книги: по порядку текста, тап - перейти, отсюда же - поделиться всеми. */
@Composable
fun NotesSheet(
    app: SlushalkaApp,
    text: BookText,
    notes: List<Note>,
    title: String,
    onGo: (Note) -> Unit,
    onEdit: (Note) -> Unit,
    /** «Заметка о странице» - переехала сюда с нижней плашки (29.11.2026, Ч3). */
    onNewPage: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val book = app.state.current.value

    /** Пометки и вопросы (или конспект) - в Word и сразу отдать: почта, мессенджер, Диск. */
    fun toWord(digest: String?, asks: List<ru.zf.slushalka.data.Ask>) {
        val file = Share.file(context, (if (digest != null) "Конспект - " else "Заметки - ") + title + ".docx")
        ru.zf.slushalka.data.Docx.write(file, Share.notesDocx(text, title, notes.filter { !it.bookmark }, digest, asks))
        Share.send(context, file, Share.DOCX, (if (digest != null) "Конспект: " else "Заметки: ") + title)
    }

    fun digest(asks: List<ru.zf.slushalka.data.Ask>) {
        val b = book ?: return
        busy = "Claude собирает конспект…"
        error = null
        scope.launch {
            app.ask.digest(b, text, notes.filter { !it.bookmark })
                .onSuccess { (digest, _) -> toWord(digest, asks) }
                .onFailure { error = it.message ?: "Не вышло" }
            busy = null
        }
    }

    fun asText(asks: List<ru.zf.slushalka.data.Ask>) {
        val body = notesAsText(text, notes.filter { !it.bookmark }, title, asks)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Заметки: $title")
            putExtra(Intent.EXTRA_TEXT, body)
        }
        runCatching { context.startActivity(Intent.createChooser(send, "Поделиться заметками")) }
    }

    // Вопросы и ответы по книге - тут же (29.11.2026, владелец: «где-то иметь
    // возможность посмотреть и выгрузить все выделения, заметки, а также все
    // вопросы и ответы по книге»). Маркеры - отдельно от заметок со словами.
    val asks = remember(book?.id) { book?.let { app.askLog.of(it.id) }.orEmpty().filter { it.answer.isNotBlank() } }
    val written = notes.filter { !it.bookmark && it.text.isNotBlank() }
    val markers = notes.filter { !it.bookmark && it.text.isBlank() }
    var tab by remember { mutableStateOf(if (written.isEmpty() && markers.isEmpty() && asks.isNotEmpty()) 2 else if (written.isEmpty() && markers.isNotEmpty()) 1 else 0) }
    val empty = written.isEmpty() && markers.isEmpty() && asks.isEmpty()

    PaperSheet(
        app = app,
        onClose = onClose,
        icon = Glyphs.EditNote,
        title = "Заметки и вопросы",
        subtitle = title,
        tall = !empty,
        scroll = false,
    ) {
        if (onNewPage != null) {
            Spacer(Modifier.height(12.dp))
            PaperButton(
                "Заметка о странице",
                icon = Icons.Default.Edit,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            ) { onNewPage() }
        }
        if (empty) {
            Spacer(Modifier.height(16.dp))
            PaperNote(
                "Пока пусто. «Заметка о странице» - мысль об этой странице. Или зажми слово, веди палец до " +
                    "конца куска и нажми «Заметка» - или «Маркер», чтобы просто отметить. Заметку можно надиктовать. " +
                    "Вопросы, заданные о книге, тоже соберутся здесь.",
            )
            return@PaperSheet
        }
        // Выгрузки - одной строкой кнопок под шапкой: всё разом - заметки,
        // маркеры и вопросы с ответами.
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperButton("В Word", icon = Glyphs.Notes, enabled = busy == null, modifier = Modifier.weight(1f)) { toWord(null, asks) }
            PaperButton("Конспект", icon = Glyphs.AutoAwesome, enabled = busy == null && book != null && notes.isNotEmpty(), modifier = Modifier.weight(1f)) { digest(asks) }
            PaperButton("Текстом", icon = Icons.Default.Share, enabled = busy == null, modifier = Modifier.weight(1f)) { asText(asks) }
        }
        busy?.let { PaperBusy(it) }
        error?.let { PaperError(it) }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperChip("Заметки · ${written.size}", selected = tab == 0) { tab = 0 }
            PaperChip("Маркеры · ${markers.size}", selected = tab == 1) { tab = 1 }
            PaperChip("Вопросы · ${asks.size}", selected = tab == 2) { tab = 2 }
        }
        Spacer(Modifier.height(8.dp))
        val shown = if (tab == 0) written else markers
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (tab == 2) {
                if (asks.isEmpty()) item { PaperNote("Вопросов по этой книге ещё не было.") }
                items(asks.reversed(), key = { "a" + it.at }) { a ->
                    var open by remember(a.at) { mutableStateOf(false) }
                    PaperCard(onClick = { open = !open }) {
                        Text(a.question, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            a.answer,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = if (open) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            formatDate(a.at) + (if (a.absMs > 0) " · на ${formatClock(a.absMs)}" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            } else {
                if (shown.isEmpty()) item {
                    PaperNote(if (tab == 0) "Заметок со словами пока нет." else "Маркеров пока нет: выдели кусок и нажми «Маркер».")
                }
                items(shown.sortedBy { it.start }, key = { it.id }) { n ->
                    PaperCard(onClick = { onGo(n) }) {
                        PaperQuote(n.quote, maxLines = 3)
                        if (n.text.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(n.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text.chapterAt(n.start)?.title?.takeIf { it.isNotBlank() }
                                    ?.let { "$it · " }.orEmpty() + "${percentOf(text, n.start)}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            MiniAction(Icons.Default.Edit, "Править") { onEdit(n) }
                        }
                    }
                }
            }
        }
    }
}

private fun percentOf(text: BookText, at: Int): Int =
    (at * 100L / text.length.coerceAtLeast(1)).toInt().coerceIn(0, 100)

/** Пометки простым текстом - в мессенджер, в заметки, себе на почту. */
fun notesAsText(text: BookText, notes: List<Note>, title: String, asks: List<ru.zf.slushalka.data.Ask> = emptyList()): String = buildString {
    append(title)
    if (text.author.isNotBlank()) append(" — ").append(text.author)
    append("\n\n")
    notes.sortedBy { it.start }.forEach { n ->
        text.chapterAt(n.start)?.title?.takeIf { it.isNotBlank() }?.let { append(it).append('\n') }
        append("«").append(n.quote.trim()).append("»\n")
        if (n.text.isNotBlank()) append("— ").append(n.text.trim()).append('\n')
        append('\n')
    }
    if (asks.isNotEmpty()) {
        append("ВОПРОСЫ И ОТВЕТЫ\n\n")
        asks.forEach { a ->
            append("— ").append(a.question.trim()).append('\n')
            append(a.answer.trim()).append("\n\n")
        }
    }
}.trimEnd()
