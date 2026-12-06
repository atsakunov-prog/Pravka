package ru.zf.slushalka.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.library.Book
import kotlin.math.abs

/*
 * Полка как настоящая (29.11.2026, владелец после ревизии):
 * - «не просто обложки, а как настоящие книги: видны страницы сбоку,
 *   толщина - сколько реально страниц, текущее место заложено закладкой,
 *   и лежат не так ровно» - [BookBody];
 * - «вместо "Читаю сейчас" как в А - как в Б (стопка)» - [NowList];
 * - «группы как полки, на которых выставлены книжки, на деревянном тёмном
 *   фоне» - [woodBackground], [Plank], [WoodRow].
 */

/**
 * Сколько страниц у книги - для толщины блока. Знаков текста - по месту
 * чтения (их знает читалка), иначе по записи (час чтения вслух - страниц 33),
 * иначе по размеру текста на сервере, иначе средняя книга.
 */
internal fun pagesGuess(textChars: Int, totalMs: Long, textBytes: Long, epub: Boolean): Int = when {
    textChars > 0 -> textChars / ru.zf.slushalka.data.Settings.PAGE_CHARS
    totalMs > 0 -> (totalMs / 3_600_000.0 * 33).toInt()
    textBytes > 0 -> (textBytes / if (epub) 1_600 else 4_500).toInt()
    else -> 220
}.coerceIn(24, 1600)

/** Доля ширины плитки под срез страниц справа от обложки. */
private const val EDGE_SHARE = 0.13f

/** Высота книги объёмом при ширине [width]: место под закладку сверху, обложка 2:3, тень снизу. */
internal fun bookHeight(width: Dp): Dp = markRoom(width) + (width * (1f - EDGE_SHARE)) / COVER_RATIO + BOOK_FOOT

/**
 * Над обложкой - верх страниц (книга уходит вглубь вверх-вправо) и закладка,
 * торчащая из них (29.11.2026: «неправильная изометрия - надо, чтобы стояла
 * прямо на полке, тогда видны страницы справа и сверху»).
 */
private fun topRoom(width: Dp): Dp = width * 0.08f + 10.dp
private fun markRoom(width: Dp): Dp = topRoom(width)

/** Доля ширины обложки под корешок слева. */
private const val SPINE_BAND = 0.085f



/** Под книгой - место под тень. */
private val BOOK_FOOT = 4.dp

/** Сколько под низом книги объёмом в её клетке - для ряда на доске. */
internal fun bookFoot(@Suppress("UNUSED_PARAMETER") width: Dp): Dp = BOOK_FOOT

/** Высота обложки книги объёмом при ширине клетки [width] - для вещей на полке рядом. */
internal fun coverHeight(width: Dp): Dp = (width * (1f - EDGE_SHARE)) / COVER_RATIO

/** Показывать ли закладки на книгах полки (переключатель в «⋮»). */
@Composable
private fun marksOn(app: SlushalkaApp): Boolean = app.state.prefs.collectAsState().value.shelfMarks

/**
 * Книга объёмом: обложка с тенью корешка, справа срез страниц - толщина по
 * числу страниц, прочитанные чуть темнее; ленточка-закладка свисает снизу
 * там, где ты в книге; сама книга стоит чуть неровно - у каждой свой наклон,
 * постоянный (от названия), чтобы полка не дрожала. На электронной бумаге -
 * плоская обложка в рамке: градиенты там - растр.
 */
/**
 * Камера полки (30.11.2026, владелец: «углы корешка, страниц и полки должны
 * совпадать… больше физики: чтобы было видно, как перспектива книги меняется
 * в зависимости от того, где она стоит»). Одна точка схода на весь экран -
 * глаз чуть выше середины; всё, что уходит вглубь (верх и срез книг, верх и
 * днище доски), сходится в неё. Отсюда физика сама: книга левее глаза
 * показывает срез справа, правее - корешок слева; полка ниже глаза видна
 * сверху, выше - снизу, и её кромка закрывает низ книг; при прокрутке
 * перспектива каждой книги меняется.
 */
internal class ShelfCam(val vp: Offset, val z0: Float) {
    /** Во сколько раз меньше то, что лежит на [depth] пикселей глубже экрана. */
    fun scale(depth: Float) = z0 / (z0 + depth)

    /** Точка на глубине [depth] позади точки экрана [p] (в координатах окна). */
    fun back(p: Offset, depth: Float): Offset {
        val s = scale(depth)
        return Offset(vp.x + (p.x - vp.x) * s, vp.y + (p.y - vp.y) * s)
    }

    /** Люстра - свет над шкафом: посередине, у верхнего края. */
    val lamp = Offset(vp.x, 0f)

    /**
     * Сдвиг тени на задней стенке от того, что стоит в точке окна [p]
     * (30.11.2026, владелец: «посмотри на все тени - чтобы были правильными»).
     * Свет - люстра посередине сверху, глаз тоже посередине, но люстра ближе
     * к стенке: тень видна со стороны от середины наружу (у края экрана -
     * шире) и уходит вниз. При прокрутке ряда вбок тень переползает: книга
     * левее люстры отбрасывает её влево, правее - вправо. [dp] - пикселей в dp.
     */
    fun cast(p: Offset, dp: Float): Offset {
        val dx = ((p.x - lamp.x) * 0.055f).coerceIn(-14f * dp, 14f * dp)
        val dy = (4f * dp + (p.y - lamp.y).coerceAtLeast(0f) * 0.0015f).coerceAtMost(7f * dp)
        return Offset(dx, dy)
    }
}

/**
 * Мягкая тень прямоугольника [l]..[r] × [t]..[b]: слои от чуть внутри до
 * [spread] наружу, в середине - [alpha]. Одна на книги, стопки и вещи.
 */
internal fun DrawScope.softShadow(l: Float, t: Float, r: Float, b: Float, spread: Float, alpha: Float, radius: Float = 0f) {
    val n = 6
    val a = 1f - Math.pow((1f - alpha).toDouble(), 1.0 / n).toFloat()
    for (i in 0 until n) {
        val e = spread * ((i + 0.5f) / n - 0.35f)
        drawRoundRect(
            Color.Black.copy(alpha = a),
            topLeft = Offset(l - e, t - e),
            size = Size((r - l + 2 * e).coerceAtLeast(1f), (b - t + 2 * e).coerceAtLeast(1f)),
            cornerRadius = CornerRadius((radius + e).coerceAtLeast(0f)),
        )
    }
}

@Composable
internal fun rememberShelfCam(): ShelfCam {
    val win = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    return androidx.compose.runtime.remember(win) {
        ShelfCam(Offset(win.width / 2f, win.height * 0.44f), win.height.toFloat().coerceAtLeast(1f) * 0.95f)
    }
}

private fun lerpO(a: Offset, b: Offset, f: Float) = Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)

private fun quad(a: Offset, b: Offset, c: Offset, d: Offset) = Path().apply {
    moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
}

/**
 * Во сколько раз толщину книги показывать больше настоящей: тонкая книга иначе -
 * картонка. Было 2,4 - 30.11.2026 владелец: «"Дитя эпохи" чуть ли не "Война и
 * мир", должно быть по ощущению 0,7 от этого».
 */
private const val THICK_GAIN = 1.68f

/** Ткань корешка поверх его цвета: рельеф нитей виден, цвет не сереет. */
private const val CLOTH_ALPHA = 0.8f

/**
 * Корешок, заворачивающий на лицевую сторону, - полоса слева от обложки, доля
 * её ширины. Не поверх картинки: 30.11.2026 владелец - «чтобы корешок не
 * отрезал слева».
 */
private const val SPINE_WRAP = 0.07f

/** Пикселей картинки обреза на пиксель толщины и высоты книги: листы видны, но не рябят. */
private const val PAGE_TEX = 1.1f

@Composable
internal fun BookBody(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    pages: Int,
    audio: Boolean,
    downloading: Float?,
    eink: Boolean,
    modifier: Modifier = Modifier,
    tilt: Boolean = true,
    /** Стоит на доске (деревянные полки): ровно, без наклона, тень - на доске, рост - свой. */
    onShelf: Boolean = false,
) {
    if (eink) {
        CleanCover(app, book, progress, audio, downloading, eink = true, modifier = modifier)
        return
    }
    BoxWithConstraints(modifier) {
        val w = maxWidth
        // Место под лицевую сторону самой большой книги; справа - под срез страниц.
        val frontMax = w * (1f - EDGE_SHARE)
        val tallest = frontMax / COVER_RATIO
        val top = topRoom(w)
        val seed = abs(book.id.hashCode())
        val marks = marksOn(app)
        val angle = if (tilt && !onShelf) ((seed % 9) - 4) * 0.32f else 0f
        val lift = if (tilt && !onShelf) (((seed / 9) % 5) - 2) * 0.5f else 0f
        val share = if (progress.done) 1f else progress.share.coerceIn(0f, 1f)
        val reading = progress.started && !progress.done && marks
        // Корешок и крышки - средним цветом обложки, чуть темнее; поверх - ткань или кожа.
        val spine = spineColor(app, book)
        val binding = rememberBinding(book)
        // Корешок по обложке (у старых изданий в коже - цвет переплёта).
        val sArt = rememberSpineArt(app, book).takeIf { binding?.leather != true }
        val artTex = androidx.compose.runtime.remember(sArt) { sArt?.let { PerspTex(it.v) } }
        val classic = binding?.leather == true
        val pagesTex = rememberTex("book_pages", seed / 3)
        val cam = rememberShelfCam()
        // Где книга в окне - читается при рисовании: прокрутка перерисовывает,
        // но не пересобирает экран.
        val origin = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
        // Обложка целиком (30.11.2026, владелец: «обложки обрезаются по краям -
        // чтобы корешок не отрезал слева, а края книжки не обрезали книжку»):
        // книга - в пропорциях своей обложки, квадратная аудиокнига - квадратная.
        val cover = rememberCover(app, book)
        val art = cover?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }
        val aspect = (art ?: COVER_RATIO).coerceIn(0.55f, 1.0f)
        // И разного роста, как в жизни (владелец, там же): от 84 до 100%, свой у книги.
        val grow = if (onShelf) 0.84f + 0.16f * (((seed / 13) % 101) / 100f) else 1f
        var coverH = tallest * grow
        var coverW = coverH * aspect
        if (coverW * (1f + SPINE_WRAP) > frontMax) {
            coverW = frontMax / (1f + SPINE_WRAP)
            coverH = coverW / aspect
        }
        val bandW = coverW * SPINE_WRAP
        val frontW = coverW + bandW
        val x0 = if (onShelf) (frontMax - frontW) / 2 else 0.dp
        val yTop = top + (tallest - coverH)
        Box(
            Modifier
                .width(w)
                .height(top + tallest + BOOK_FOOT)
                .offset(y = lift.dp)
                .graphicsLayer {
                    rotationZ = angle
                    transformOrigin = TransformOrigin(0.5f, 0.95f)
                }
                .onGloballyPositioned { origin.value = it.positionInWindow() },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val o = origin.value
                val xl = x0.toPx()
                val xr = xl + frontW.toPx()
                val y0 = yTop.toPx()
                val y1 = y0 + coverH.toPx()
                val fw = xr - xl
                // Толщина книги - по страницам; глубина уходит в точку схода.
                val t = ((3.5f + pages / 32f).coerceIn(4f, 17f) * (coverW.value / 85f)).dp.toPx() * THICK_GAIN
                fun back(p: Offset): Offset {
                    val b = cam.back(p + o, t) - o
                    // Верх не выше места над книгой: дальние книги внизу экрана.
                    return if (b.y < 1f) Offset(b.x, 1f) else b
                }
                val ftl = Offset(xl, y0)
                val ftr = Offset(xr, y0)
                val fbl = Offset(xl, y1)
                val fbr = Offset(xr, y1)
                val btl = back(ftl)
                val btr = back(ftr)
                val bbl = back(fbl)
                val bbr = back(fbr)
                val topSeen = btl.y < y0 - 0.5f
                val rightSeen = btr.x > xr + 0.5f
                val leftSeen = btl.x < xl - 0.5f
                if (onShelf) {
                    // Тень на стенке и на доске за книгой - от люстры: выглядывает
                    // сбоку, со стороны от середины экрана, вперёд книги не ложится.
                    // Без неё книга - наклейка на стенке (30.11.2026).
                    val c = cam.cast(o + Offset((xl + xr) / 2, (y0 + y1) / 2), 1.dp.toPx())
                    clipRect(left = -size.width, top = -size.height, right = size.width * 2, bottom = y1) {
                        // Орех тёмный: слабая тень на нём пропадает - плотная, с мягким краем.
                        softShadow(xl + c.x, y0 + c.y, xr + c.x, y1 + c.y, spread = 9.dp.toPx(), alpha = 0.70f, radius = 4.dp.toPx())
                    }
                    // Тень на доске - след книги и чуть вглубь.
                    drawPath(quad(fbl, fbr, Offset(bbr.x + 3.dp.toPx(), bbr.y), bbl), Color.Black.copy(alpha = 0.42f))
                    drawRect(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), startY = y1, endY = y1 + BOOK_FOOT.toPx()),
                        topLeft = Offset(xl, y1),
                        size = Size(fw, BOOK_FOOT.toPx()),
                    )
                } else {
                    for (i in 0..2) {
                        val g = (i + 1) * 1.6f
                        drawRoundRect(
                            Color.Black.copy(alpha = 0.10f - i * 0.025f),
                            topLeft = Offset(xl + g * 0.6f, y0 + g),
                            size = Size(fw, y1 - y0),
                            cornerRadius = CornerRadius(3.dp.toPx()),
                        )
                    }
                }
                val boardC = androidx.compose.ui.graphics.lerp(spine, Color.Black, 0.35f)
                // Корешок сбоку - когда книга правее глаза. Он одно целое с полосой
                // корешка на лицевой стороне (скруглённый корешок заворачивает):
                // тень только вглубь, к лицу - без тёмного шва (30.11.2026: «корешки
                // у толстых книг выглядят сдвоенными»).
                if (leftSeen) {
                    val face = quad(btl, ftl, fbl, bbl)
                    val at = artTex
                    if (at != null && at.map(0f, 0f, at.width.toFloat(), at.height.toFloat(), btl, ftl, fbl, bbl)) drawPath(face, at.brush)
                    else drawPath(face, spine)
                    binding?.let { drawPath(face, it.tex.brush, alpha = if (it.leather) 1f else CLOTH_ALPHA) }
                    drawPath(face, Brush.horizontalGradient(
                        listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0.10f), Color.Transparent),
                        startX = btl.x, endX = xl,
                    ))
                    if (classic) {
                        val band = Color(0xFFD9B66A).copy(alpha = 0.45f)
                        for (k in listOf(0.07f, 0.09f, 0.91f, 0.93f)) {
                            drawLine(band, lerpO(btl, bbl, k), lerpO(ftl, fbl, k), strokeWidth = 1.dp.toPx())
                        }
                    }
                }
                // Срез страниц справа - когда книга левее глаза: листы картинкой,
                // натянутой в перспективе (вглубь сжимаются, как настоящие).
                if (rightSeen) {
                    val face = quad(ftr, btr, bbr, fbr)
                    val sx = (seed % 397).toFloat()
                    val sy = ((seed / 397) % 211).toFloat()
                    val tex = pagesTex
                    if (tex != null && tex.map(sx, sy, sx + t * PAGE_TEX, sy + (y1 - y0) * PAGE_TEX, ftr, btr, bbr, fbr)) {
                        drawPath(face, tex.brush)
                    } else {
                        drawPath(face, Brush.horizontalGradient(listOf(Color(0xFFE9DFCB), Color(0xFFC4B396)), startX = xr, endX = btr.x))
                    }
                    // Вглубь - темнее: свет спереди.
                    drawPath(face, Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.30f)), startX = xr, endX = btr.x))
                    if (share > 0f) {
                        drawPath(quad(ftr, lerpO(ftr, btr, share), lerpO(fbr, bbr, share), fbr), Color(0xFFB08A50).copy(alpha = 0.16f))
                    }
                    drawPath(face, Brush.verticalGradient(
                        0f to Color(0xFF8A6A3A).copy(alpha = 0.22f), 0.12f to Color.Transparent,
                        0.88f to Color.Transparent, 1f to Color(0xFF6A5030).copy(alpha = 0.25f),
                        startY = btr.y, endY = y1,
                    ))
                    drawLine(boardC, btr, bbr, strokeWidth = 1.4.dp.toPx())
                    drawLine(spine, ftr, fbr, strokeWidth = 1.2.dp.toPx())
                }
                // Верх: страницы между крышками и торец корешка - когда книга ниже глаза.
                val wrapF = (bandW.toPx() / fw).coerceIn(0f, 0.5f)
                if (topSeen) {
                    val head = quad(ftl, btl, btr, ftr)
                    val sx = ((seed / 7) % 331).toFloat()
                    val sy = ((seed / 11) % 263).toFloat()
                    val tex = pagesTex
                    // Листы лежат вдоль обложки: линии картинки - поперёк глубины.
                    if (tex != null && tex.map(sx, sy, sx + t * PAGE_TEX, sy + fw * PAGE_TEX, ftl, btl, btr, ftr)) {
                        drawPath(head, tex.brush)
                    } else {
                        drawPath(head, Brush.verticalGradient(listOf(Color(0xFFF4EDE0), Color(0xFFD6C8AE)), startY = y0, endY = btl.y))
                    }
                    drawPath(head, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.22f)), startY = y0, endY = btl.y))
                    // Торец корешка - та же трапеция, что весь верх, на ширину корешка.
                    val cap = quad(ftl, btl, lerpO(btl, btr, wrapF), lerpO(ftl, ftr, wrapF))
                    drawPath(cap, androidx.compose.ui.graphics.lerp(spine, Color.Black, 0.25f))
                    binding?.let { drawPath(cap, it.tex.brush) }
                    drawLine(boardC, btl, btr, strokeWidth = 1.4.dp.toPx())
                    drawLine(spine, lerpO(ftl, ftr, wrapF) - Offset(0f, 0.6f), Offset(xr, y0 - 0.6f), strokeWidth = 1.3.dp.toPx())
                    // Закладка торчит из страниц - на глубине, где ты в книге.
                    if (reading) {
                        val f = share.coerceIn(0.1f, 0.9f)
                        val base = lerpO(lerpO(ftl, btl, f), lerpO(ftr, btr, f), 0.74f)
                        val bw = 4.dp.toPx()
                        val tip = (base.y - 8.dp.toPx()).coerceAtLeast(1f)
                        val ribbon = Path().apply {
                            moveTo(base.x - bw / 2, base.y + 1f)
                            lineTo(base.x - bw / 2, tip + 1.5.dp.toPx())
                            quadraticTo(base.x - bw / 2, tip, base.x, tip)
                            quadraticTo(base.x + bw / 2, tip, base.x + bw / 2, tip + 1.5.dp.toPx())
                            lineTo(base.x + bw / 2, base.y + 1f)
                            close()
                        }
                        // Тень закладки на листах - вглубь, к стенке.
                        translate(1.2.dp.toPx(), -0.6.dp.toPx()) { drawPath(ribbon, Color.Black.copy(alpha = 0.30f)) }
                        drawPath(ribbon, Color(0xFFB3362C))
                        drawLine(Color.White.copy(alpha = 0.22f), Offset(base.x - bw / 2 + 0.8f, base.y), Offset(base.x - bw / 2 + 0.8f, tip + 1.5.dp.toPx()), strokeWidth = 0.8f)
                    }
                } else if (reading) {
                    // Выше глаза верх не виден - закладка торчит над книгой.
                    val bx = xl + fw * 0.74f
                    val bw = 4.dp.toPx()
                    val tl = Offset(bx - bw / 2, (y0 - 7.dp.toPx()).coerceAtLeast(1f))
                    drawRect(Color.Black.copy(alpha = 0.30f), topLeft = tl + Offset(1.2.dp.toPx(), 0.8.dp.toPx()), size = Size(bw, 7.dp.toPx()))
                    drawRect(Color(0xFFB3362C), topLeft = tl, size = Size(bw, 8.dp.toPx()))
                }
            }
            // Корешок, заворачивающий на лицевую сторону: слева от обложки, ткань
            // или кожа цвета переплёта, скруглён - края в тени.
            Box(
                Modifier
                    .offset(x = x0, y = yTop)
                    .width(bandW)
                    .height(coverH)
                    // Углы чуть скруглены и сбиты: идеально прямых у книг не бывает.
                    .clip(RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp))
                    .drawBehind {
                        val a = sArt
                        if (a != null) {
                            drawImage(
                                a.v,
                                srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                                srcSize = androidx.compose.ui.unit.IntSize(a.v.width, a.v.height),
                                dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                            )
                        } else {
                            drawRect(spine)
                        }
                        binding?.let { drawRect(it.tex.brush, alpha = if (it.leather) 1f else CLOTH_ALPHA) }
                        // Продолжение бокового корешка: слева светлее, к шарниру - тень.
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(Color.Black.copy(alpha = 0.14f), Color.White.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.32f)),
                            )
                        )
                        if (classic) {
                            val band = Color(0xFFD9B66A).copy(alpha = 0.45f)
                            for (k in listOf(0.07f, 0.09f, 0.91f, 0.93f)) {
                                drawLine(band, Offset(0f, size.height * k), Offset(size.width, size.height * k), strokeWidth = 1.dp.toPx())
                            }
                        }
                    },
            )
            Box(
                Modifier
                    .offset(x = x0 + bandW, y = yTop)
                    .width(coverW)
                    .height(coverH)
                    .clip(RoundedCornerShape(topEnd = 5.dp, bottomEnd = 4.dp, topStart = 1.dp, bottomStart = 1.dp)),
            ) {
                BookCover(app, book, cover, aspect)
                // Канавка шарнира у корешка - тенью, картинку не закрывает.
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(3.dp)
                        .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.30f), Color.White.copy(alpha = 0.10f), Color.Transparent))),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent), end = Offset(260f, 420f))),
                )
                if (audio) {
                    Icon(
                        Glyphs.Headphones,
                        contentDescription = "Есть звук",
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 4.dp, bottom = 4.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                            .padding(3.dp)
                            .size(11.dp),
                    )
                }
                if (downloading != null) {
                    Box(
                        Modifier.align(Alignment.Center).size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(
                            progress = { downloading },
                            modifier = Modifier.size(28.dp),
                            color = Color.White,
                            strokeWidth = 3.dp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Обложка на книге - картинкой целиком: книга уже в её пропорциях. Если
 * обложка уже или шире, чем бывают книги (обрезана до 0,55-1,0), - вписана,
 * а поля - она же, размытая и притушенная, как у плиток.
 */
@Composable
private fun BookCover(app: SlushalkaApp, book: Book, bmp: android.graphics.Bitmap?, aspect: Float) {
    if (bmp == null) {
        CoverImage(app, book, Modifier.fillMaxSize(), textSize = 12)
        return
    }
    val image = androidx.compose.runtime.remember(bmp) { bmp.asImageBitmap() }
    val art = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
    if (abs(art - aspect) / aspect < 0.03f) {
        androidx.compose.foundation.Image(image, book.title, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
    } else {
        Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.Image(
                image, null, Modifier.fillMaxSize().blur(18.dp),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop, alpha = 0.55f,
            )
            androidx.compose.foundation.Image(image, book.title, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        }
    }
}

/**
 * Кегль и число строк названия на корешке размером [w] x [h]: самый крупный,
 * при котором влезает строкой; иначе - в две; иначе мельчайший с многоточием.
 */
internal fun fitSpineTitle(
    m: androidx.compose.ui.text.TextMeasurer,
    d: androidx.compose.ui.unit.Density,
    text: String,
    w: Dp,
    h: Dp,
): Pair<Float, Int> {
    val wp = with(d) { w.roundToPx() }
    val hp = with(d) { h.toPx() }
    val sizes = listOf(10f, 9.5f, 9f, 8.5f, 8f, 7.5f, 7f, 6.5f, 6f)
    fun st(sz: Float) = androidx.compose.ui.text.TextStyle(
        fontSize = sz.sp, lineHeight = (sz * 1.05f).sp,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.SemiBold,
    )
    fun lh(sz: Float) = with(d) { (sz * 1.05f).sp.toPx() }
    sizes.firstOrNull { sz -> lh(sz) <= hp * 0.92f && m.measure(text, st(sz), softWrap = false, maxLines = 1).size.width <= wp }
        ?.let { return it to 1 }
    sizes.firstOrNull { sz ->
        lh(sz) * 2 <= hp * 0.96f &&
            !m.measure(text, st(sz), maxLines = 2, constraints = androidx.compose.ui.unit.Constraints(maxWidth = wp)).hasVisualOverflow
    }?.let { return it to 2 }
    return (sizes.firstOrNull { lh(it) <= hp * 0.92f } ?: 6f) to 1
}

/** Сколько книг серии лежит в стопке под первой; сколько их всего - на бирке. */
private const val PILE_MAX = 5

/** Лежащие книги - толще настоящих во столько же раз, что стоящие: одна физика на полку. */
private const val PILE_GAIN = THICK_GAIN

/** Стопка под стоящей первой книгой серии - не выше этой доли роста книги. */
private const val PILE_UNDER = 0.32f

/** Книга в стопке: длина (её рост), глубина (ширина обложки), толщина, сдвиг вбок - в dp. */
private class Lying(
    val book: Book,
    val len: Dp,
    val depth: Dp,
    var thick: Dp,
    val dx: Dp,
    val spine: Color,
    val binding: Binding?,
    val cover: PerspTex?,
    /** Корешок по обложке; null - у старых изданий в коже или пока обложка не пришла. */
    val art: SpineArt?,
)

/**
 * Серия на деревянной полке - первая книга стоит лицом к нам на стопке
 * остальных (30.11.2026, владелец: «серии книг должны быть стопками»; потом -
 * «первая книга серии стоит на стопке ан фас, а под ней лежат книги серии»).
 * Лежащие - корешками к нам, вторая сверху; у каждой свой рост, толщина по
 * страницам, цвет её обложки, название на корешке, чуть неровно. Стопка - в
 * перспективе камеры полки: ниже глаза сверху видна обложка верхней лежащей,
 * сбоку - обрез. Стоящая - та же книга объёмом, что на полке ([BookBody]),
 * стопка поднимает её: клетка выше обычной на толщину стопки.
 */
@Composable
internal fun SeriesPile(
    app: SlushalkaApp,
    books: List<Book>,
    pages: (Book) -> Int,
    progress: (Book) -> Progress,
    audio: (Book) -> Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val w = maxWidth
        val frontMax = w * (1f - EDGE_SHARE)
        val tallest = frontMax / COVER_RATIO
        val top = topRoom(w)
        val cam = rememberShelfCam()
        val origin = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
        val pagesTex = rememberTex("book_pages", books.firstOrNull()?.id?.hashCode() ?: 0)
        // Первая книга серии стоит наверху; под ней сверху вниз - остальные.
        val stand = books.firstOrNull()
        val pile = books.drop(1).take(PILE_MAX).map { b ->
            androidx.compose.runtime.key(b.id) {
                val seed = abs(b.id.hashCode())
                val bmp = rememberCover(app, b)
                val aspect = (bmp?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: COVER_RATIO).coerceIn(0.55f, 1.0f)
                val len = frontMax * (0.80f + 0.20f * (((seed / 13) % 101) / 100f))
                val depth = len * aspect
                val thick = ((3.5f + pages(b) / 32f).coerceIn(4f, 17f) * (depth.value / 85f)).dp * PILE_GAIN
                val room = (frontMax - len) / 2
                val dx = room + room * ((((seed / 7) % 21) - 10) / 10f) * 0.8f
                val coverTex = androidx.compose.runtime.remember(bmp) { bmp?.let { PerspTex(it.asImageBitmap()) } }
                val binding = rememberBinding(b)
                val art = rememberSpineArt(app, b).takeIf { binding?.leather != true }
                Lying(b, len, depth, thick, dx, spineColor(app, b), binding, coverTex, art)
            }
        }
        // Стопка под стоящей книгой - не выше трети её роста: ряд не должен
        // вырасти вдвое из-за длинной серии.
        val total = pile.fold(0.dp) { acc, l -> acc + l.thick }
        val maxH = tallest * PILE_UNDER
        if (total > maxH) pile.forEach { it.thick = it.thick * (maxH / total) }
        val pileH = pile.fold(0.dp) { acc, l -> acc + l.thick }
        val bottom = top + tallest + pileH
        // Верх каждой книги (dp от верха клетки): снизу вверх от последней.
        val tops = FloatArray(pile.size)
        run {
            var y = bottom
            for (i in pile.indices.reversed()) {
                y -= pile[i].thick
                tops[i] = y.value
            }
        }
        Box(
            Modifier
                .width(w)
                .height(top + tallest + pileH + BOOK_FOOT)
                .onGloballyPositioned { origin.value = it.positionInWindow() },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                if (pile.isEmpty()) return@Canvas
                val o = origin.value
                fun back(p: Offset, d: Float): Offset {
                    val b = cam.back(p + o, d) - o
                    return if (b.y < 1f) Offset(b.x, 1f) else b
                }
                class Px(val l: Lying, val xl: Float, val xr: Float, val yt: Float, val yb: Float, val d: Float)
                val px = pile.mapIndexed { i, l ->
                    val xl = l.dx.toPx()
                    val yt = tops[i].dp.toPx()
                    Px(l, xl, xl + l.len.toPx(), yt, yt + l.thick.toPx(), l.depth.toPx())
                }
                // Тень стопки на стенке - от люстры, как у стоящих книг.
                run {
                    val l = px.minOf { it.xl }
                    val r = px.maxOf { it.xr }
                    val t = px.first().yt
                    val b = px.last().yb
                    val c = cam.cast(o + Offset((l + r) / 2, (t + b) / 2), 1.dp.toPx())
                    clipRect(left = -size.width, top = -size.height, right = size.width * 2, bottom = b) {
                        softShadow(l + c.x, t + c.y, r + c.x, b + c.y, spread = 9.dp.toPx(), alpha = 0.65f, radius = 3.dp.toPx())
                    }
                }
                // Тень нижней книги на доске.
                px.last().let { b ->
                    val fbl = Offset(b.xl, b.yb)
                    val fbr = Offset(b.xr, b.yb)
                    drawPath(quad(fbl, fbr, back(fbr, b.d) + Offset(3.dp.toPx(), 0f), back(fbl, b.d)), Color.Black.copy(alpha = 0.42f))
                    drawRect(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), startY = b.yb, endY = b.yb + BOOK_FOOT.toPx()),
                        topLeft = Offset(b.xl, b.yb),
                        size = Size(b.xr - b.xl, BOOK_FOOT.toPx()),
                    )
                }
                // Порядок художника: ниже глаза верх и бока нижней книги закрывает
                // верхняя - рисуем снизу вверх; выше глаза - наоборот.
                val below = o.y + px.first().yt > cam.vp.y
                val order = if (below) px.asReversed() else px
                for (b in order) {
                    val ftl = Offset(b.xl, b.yt)
                    val ftr = Offset(b.xr, b.yt)
                    val fbl = Offset(b.xl, b.yb)
                    val fbr = Offset(b.xr, b.yb)
                    val btl = back(ftl, b.d)
                    val btr = back(ftr, b.d)
                    val bbl = back(fbl, b.d)
                    val bbr = back(fbr, b.d)
                    val board = androidx.compose.ui.graphics.lerp(b.l.spine, Color.Black, 0.3f)
                    // Торец книги (голова или хвост): листы лежат - линии вдоль глубины.
                    fun end(f0: Offset, f1: Offset, b1: Offset, b0: Offset, startX: Float, endX: Float) {
                        val face = quad(f0, b0, b1, f1)
                        val tex = pagesTex
                        val seed = abs(b.l.book.id.hashCode())
                        val sx = (seed % 401).toFloat()
                        val sy = ((seed / 401) % 233).toFloat()
                        if (tex != null && tex.map(sx, sy, sx + (b.yb - b.yt) * 1.1f, sy + b.d * 1.1f, f0, f1, b1, b0)) {
                            drawPath(face, tex.brush)
                        } else {
                            drawPath(face, Color(0xFFE2D6BE))
                        }
                        drawPath(face, Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.32f)), startX = startX, endX = endX))
                        // Крышки сверху и снизу, корешок спереди - цветом переплёта.
                        drawLine(board, f0, b0, strokeWidth = 1.3.dp.toPx())
                        drawLine(board, f1, b1, strokeWidth = 1.3.dp.toPx())
                        drawLine(b.l.spine, f0, f1, strokeWidth = 2.dp.toPx())
                    }
                    if (btr.x > b.xr + 0.5f) end(ftr, fbr, bbr, btr, b.xr, btr.x)
                    if (btl.x < b.xl - 0.5f) end(ftl, fbl, bbl, btl, b.xl, btl.x)
                    // Верх - обложка лицом вверх, корешком к нам (голова слева).
                    if (btl.y < b.yt - 0.5f) {
                        val face = quad(ftl, btl, btr, ftr)
                        val cov = b.l.cover
                        if (cov != null && cov.map(0f, 0f, cov.width.toFloat(), cov.height.toFloat(), ftl, btl, btr, ftr)) {
                            drawPath(face, cov.brush)
                        } else {
                            drawPath(face, board)
                            b.l.binding?.let { drawPath(face, it.tex.brush) }
                        }
                        drawPath(face, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.30f)), startY = b.yt, endY = btl.y))
                        drawLine(board, ftl, ftr, strokeWidth = 1.dp.toPx())
                    }
                }
                // Корешки спереди - ближе всего к глазу, их ничто не закрывает.
                // Цвета - с обложки (голова книги слева), углы чуть скруглены.
                for (b in px) {
                    val tl = Offset(b.xl, b.yt)
                    val sz = Size(b.xr - b.xl, b.yb - b.yt)
                    val r = 2.5.dp.toPx().coerceAtMost(sz.height / 3)
                    val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(b.xl, b.yt, b.xr, b.yb, CornerRadius(r, r))) }
                    clipPath(clip) {
                    val a = b.l.art
                    if (a != null) {
                        drawImage(
                            a.h,
                            srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                            srcSize = androidx.compose.ui.unit.IntSize(a.h.width, a.h.height),
                            dstOffset = androidx.compose.ui.unit.IntOffset(b.xl.toInt(), b.yt.toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize(sz.width.toInt().coerceAtLeast(1), sz.height.toInt().coerceAtLeast(1)),
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                        )
                    } else {
                        drawRect(b.l.spine, topLeft = tl, size = sz)
                    }
                    b.l.binding?.let { drawRect(it.tex.brush, topLeft = tl, size = sz, alpha = if (it.leather) 1f else CLOTH_ALPHA) }
                    // Корешок скруглён: верх и низ в тени, блик выше середины.
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.40f),
                            0.30f to Color.White.copy(alpha = 0.14f),
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.45f),
                            startY = b.yt, endY = b.yb,
                        ),
                        topLeft = tl,
                        size = sz,
                    )
                    }
                    if (b.l.binding?.leather == true) {
                        val dark = b.l.spine.luminance() < 0.42f
                        val band = if (dark) Color(0xFFD9B66A).copy(alpha = 0.7f) else Color(0xFF4A3520).copy(alpha = 0.5f)
                        val len = b.xr - b.xl
                        for (k in listOf(0.05f, 0.07f, 0.93f, 0.95f)) {
                            val x = b.xl + len * k
                            drawLine(band, Offset(x, b.yt + 1.5f), Offset(x, b.yb - 1.5f), strokeWidth = 1.dp.toPx())
                        }
                    }
                }
            }
            // Названия на корешках - целиком (30.11.2026: «надо умещать название
            // хотя бы»): кегль по толщине и длине, не влезает строкой - в две.
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val density = androidx.compose.ui.platform.LocalDensity.current
            pile.forEachIndexed { i, l ->
                if (l.thick >= 8.dp) {
                    val title = shownTitle(l.book.title)
                    val boxW = l.len * 0.86f
                    val fit = androidx.compose.runtime.remember(title, boxW, l.thick) { fitSpineTitle(measurer, density, title, boxW, l.thick) }
                    val ink = l.art?.ink ?: if (l.spine.luminance() < 0.42f) Color(0xFFF3E9D6) else Color(0xFF231A12)
                    Box(
                        Modifier
                            .offset(x = l.dx + l.len * 0.07f, y = tops[i].dp)
                            .width(boxW)
                            .height(l.thick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            shownTitle(l.book.title),
                            color = ink,
                            fontSize = fit.first.sp,
                            lineHeight = (fit.first * 1.05f).sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                            maxLines = fit.second,
                            softWrap = fit.second > 1,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                            style = androidx.compose.ui.text.TextStyle(
                                shadow = androidx.compose.ui.graphics.Shadow(
                                    color = (if (ink.luminance() > 0.5f) Color.Black else Color.White).copy(alpha = 0.55f), blurRadius = 3f,
                                ),
                            ),
                        )
                    }
                }
            }
            // Первая книга - стоит на стопке, низом на верхней лежащей.
            if (stand != null) {
                BookBody(
                    app, stand, progress(stand), pages(stand), audio(stand), downloading = null, eink = false,
                    modifier = Modifier.width(w), tilt = false, onShelf = true,
                )
            }
            if (books.size > 1) {
                Text(
                    "${books.size}",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    modifier = Modifier
                        .offset(x = frontMax - 18.dp, y = top - 8.dp)
                        .shadow(3.dp, RoundedCornerShape(50))
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF7A4A22))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * «Читаю» списком, как в стопке Б: обложка, название, автор и том, полоска,
 * «11% · сегодня» или «осталось 11 ч 20 мин» и круглая кнопка - продолжить
 * читать (книга) или слушать (пуск). Четыре книги, остальное - ссылкой.
 * [shelves] - на деревянных полках: каждая книга на своей полочке из светлого
 * дуба, подпись и кнопки - рядом на стенке (30.11.2026, владелец: «доска
 * некрасивая; отдельные полочки, чуть из другого дерева, чтобы отличались,
 * на каждой по одной книге» - вместо витрины за стеклом).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NowList(
    app: SlushalkaApp,
    books: List<Book>,
    total: Int,
    later: Int,
    progress: (Book) -> Progress,
    pages: (Book) -> Int,
    audio: (Book) -> Boolean,
    eink: Boolean,
    onCard: (Book) -> Unit,
    /** Читать и слушать - обе кнопки справа (30.11.2026: «не только читать, но и слушать»). */
    onRead: (Book) -> Unit,
    onListen: (Book) -> Unit,
    canRead: (Book) -> Boolean,
    canListen: (Book) -> Boolean,
    onLong: (Book) -> Unit,
    onMoreNow: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
    shelves: Boolean = false,
) {
    val c = MaterialTheme.colorScheme
    // На стенке светлые буквы - с тенью, как подписи полок.
    val shade = if (shelves) WoodTextShadow else null
    Column(modifier.fillMaxWidth()) {
        Text(
            "ЧИТАЮ · $total",
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold, shadow = shade),
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(top = 14.dp, bottom = if (shelves) 0.dp else 6.dp),
        )
        books.forEach { b ->
            val p = progress(b)
            val st = app.state.stateOf(b.id)
            val reading = b.hasText && (!b.hasAudio || st.readAt > st.listenAt)
            val row: @Composable () -> Unit = {
            Row(
                Modifier
                    .fillMaxWidth()
                    // На полочке книга стоит не у самого края, рамку нажатия не
                    // скругляем: она обрезала бы тень и верх книги.
                    .then(if (shelves) Modifier.padding(start = 14.dp, end = 4.dp) else Modifier.clip(RoundedCornerShape(12.dp)))
                    .combinedClickable(onClick = { onCard(b) }, onLongClick = { onLong(b) })
                    .padding(top = if (shelves) 2.dp else 6.dp, bottom = if (shelves) 0.dp else 6.dp),
                verticalAlignment = if (shelves) Alignment.Bottom else Alignment.CenterVertically,
            ) {
                BookBody(
                    app, b, p, pages(b), audio = false, downloading = null, eink = eink,
                    modifier = Modifier.width(if (shelves) NOW_SHELF_BOOK else 54.dp), tilt = false, onShelf = shelves,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(bottom = if (shelves) BOOK_FOOT + 10.dp else 0.dp)) {
                    Text(
                        shownTitle(b.title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, shadow = shade),
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val who = listOfNotNull(
                        b.author.takeIf { it.isNotBlank() },
                        b.seriesNum?.takeIf { it.isNotBlank() }?.let { "т. $it" },
                    ).joinToString(" · ")
                    if (who.isNotBlank()) {
                        Text(who, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(c.outlineVariant.copy(alpha = 0.6f)),
                    ) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(p.share.coerceIn(0.01f, 1f)).background(c.primary))
                    }
                    Spacer(Modifier.height(4.dp))
                    val pct = "${(p.share * 100).toInt().coerceAtLeast(1)}%"
                    val line = when {
                        // Следующая книга серии после дочитанной (06.12.2026).
                        p.after != null && !p.started -> "следующая в серии"
                        !reading && b.hasAudio && b.totalMs > 0 ->
                            pct + " · осталось " + formatLeft((b.totalMs - st.absMs).coerceAtLeast(0), st.speed.takeIf { it > 0 } ?: 1f)
                        p.touchedAt > 0 -> pct + " · " + dayWord(p.touchedAt)
                        else -> pct
                    }
                    Text(line, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                // Чем занимался последним - залито, второе - контуром.
                val canR = canRead(b)
                val canL = canListen(b)
                Row(
                    Modifier.padding(bottom = if (shelves) BOOK_FOOT + 6.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (canR) NowAction(Glyphs.AutoStories, "читать", filled = reading || !canL) { onRead(b) }
                    if (canL) NowAction(androidx.compose.material.icons.Icons.Filled.PlayArrow, "слушать", filled = !reading || !canR) { onListen(b) }
                }
            }
            }
            if (shelves) WoodRow(bookFoot(NOW_SHELF_BOOK), seed = abs(b.id.hashCode()), light = true) { row() } else row()
        }
        val more = total - books.size
        if (more > 0 || later > 0) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (more > 0) {
                    Text(
                        "ещё $more ${startedWord(more)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.primary,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onMoreNow).padding(vertical = 6.dp, horizontal = 2.dp),
                    )
                }
                if (more > 0 && later > 0) Text(" и ", style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
                if (later > 0) {
                    Text(
                        (if (more > 0) "" else "ещё ") + "$later ${laterWord(later)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.primary,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onLater).padding(vertical = 6.dp, horizontal = 2.dp),
                    )
                }
            }
        }
    }
}

/** Книга на полочке «Читаю» - мельче, чем на полках: рядом подпись и кнопки. */
private val NOW_SHELF_BOOK = 64.dp

private fun startedWord(n: Int) = plural(n, "начатая", "начатых", "начатых")
private fun laterWord(n: Int) = plural(n, "отложенная", "отложенных", "отложенных")

// ------------------------------------------------------------------ дерево

/** Цвета на дереве: светлые буквы, янтарные ссылки. */
internal val WoodScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFE2B26C),
    onPrimary = Color(0xFF2A1A0E),
    surface = Color(0xFF2E1D12),
    onSurface = Color(0xFFF1E6D3),
    onSurfaceVariant = Color(0xFFD2C1A6),
    outline = Color(0xFF8C6E50),
    outlineVariant = Color(0xFF6A4E36),
    secondaryContainer = Color(0xFF4A3220),
    onSecondaryContainer = Color(0xFFF1E6D3),
    surfaceContainerHighest = Color(0xFF4A3220),
)

/** Лист бумаги на дереве: «Читаю» лежит на нём. */
internal val PaperOnWood: ColorScheme = lightColorScheme(
    primary = Color(0xFF7A4A22),
    onPrimary = Color.White,
    surface = Color(0xFFF4ECDD),
    onSurface = Color(0xFF2A2119),
    onSurfaceVariant = Color(0xFF6E5F50),
    outline = Color(0xFFB9A88F),
    outlineVariant = Color(0xFFD9CCB7),
)

/**
 * Задняя стенка шкафа - текстурой настоящего дерева (`wood_wall`: вертикальные
 * доски ореха, сучки, стыки; картинка владельца, нарезка - `tools/shelf_textures.py`),
 * плиткой. Раньше волокна рисовались линиями и смотрелись обоями (владелец:
 * «дерево должно быть чуть более настоящим, со сколами, изменениями»).
 */
/**
 * Что прокрутили списки внутри - и вниз, и любой ряд вбок: по этому сдвигу
 * едут стенка шкафа и доски (30.11.2026, владелец: «листаю вниз - едет
 * бэкграунд, листаю вбок - едет бэкграунд всех полок, это же единый шкаф,
 * и сама полка»). Ничего не забирает себе - только запоминает.
 */
internal class ScrollPan : NestedScrollConnection {
    var x by androidx.compose.runtime.mutableFloatStateOf(0f)
    var y by androidx.compose.runtime.mutableFloatStateOf(0f)

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        x += consumed.x
        y += consumed.y
        return Offset.Zero
    }
}

/**
 * Свет над шкафом - люстра (30.11.2026, владелец: «добавил бы засветку
 * откуда-то, как люстру»): тёплое пятно сверху посередине, вниз и к краям -
 * сумрак; поверх всего - и стенок секций, и обложек.
 */
private fun DrawScope.lampOver(lampY: Float) {
    val w = size.width
    val h = size.height
    // Всё поверх: у каждой полки своя стенка, свет должен лечь на все сразу.
    drawRect(
        Brush.radialGradient(
            0f to Color(0xFFFFD39A).copy(alpha = 0.16f),
            0.45f to Color(0xFFFFB866).copy(alpha = 0.06f),
            1f to Color.Transparent,
            center = Offset(w * 0.5f, lampY),
            radius = maxOf(w, h) * 0.85f,
        )
    )
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.18f)), startY = h * 0.5f, endY = h))
    drawRect(
        Brush.radialGradient(
            0.55f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.30f),
            center = Offset(w * 0.5f, h * 0.30f),
            radius = maxOf(w, h) * 0.9f,
        )
    )
}

/**
 * [lamp] - над списком висит люстра (в карнизе, [woodCrown]): свет идёт от неё; без
 * люстры - просто сверху.
 */
@Composable
internal fun Modifier.woodBackground(lamp: Boolean = false): Modifier {
    // Доски ореха шириной сантиметров по восемь: картинка чуть мельче своих пикселей.
    val wall = rememberTexNamed("wood_wall")
    val pan = androidx.compose.runtime.remember { ScrollPan() }
    return this
        .nestedScroll(pan)
        .drawBehind {
            if (wall != null) {
                // Стенка едет вместе с прокруткой вниз - она часть шкафа, а не
                // обои за экраном. Вбок у каждой полки - своя секция (WoodRow).
                wall.tile(0.75f, 0f, pan.y)
                drawRect(wall.brush)
            } else {
                drawRect(Color(0xFF3A2416))
            }
        }
        .drawWithContent {
            drawContent()
            val h = size.height
            lampOver(if (lamp) LAMP_BULBS.toPx() else -h * 0.04f)
        }
}

/** Где у люстры огни - от верха списка (люстра выше него, в карнизе): центр света. */
private val LAMP_BULBS = (-40).dp

/**
 * Люстра над шкафом (30.11.2026, владелец: «развесистую люстру наверху по
 * центру, чтобы свисала и оттуда освещала, как в библиотеке»; потом -
 * «к самому верху экрана, висеть над всем, что прокручивается», «урезать
 * цепь, начинаться прямо наверху», «висит не так низко»). Рисуется карнизом
 * главной ([woodCrown] с lamp): огрызок цепи - от верхнего края экрана,
 * люстра - позади названия и кнопок (они видны на любом экране), ниже карниза
 * свисает поверх полок и не уезжает при прокрутке. Картинка владельца
 * `lamp_chandelier`, цепь срезана ([lampTop]). Вокруг плафонов - тёплое
 * свечение; общий свет - [lampOver]. Выключается в «⋮».
 */
private fun DrawScope.chandelier(img: androidx.compose.ui.graphics.ImageBitmap, cut: Int, edgeY: Float) {
    val w = lampWidth(size.width.toDp()).toPx()
    val h = w * (img.height - cut) / img.width
    val x0 = (size.width - w) / 2
    // Где висит: верх карниза пересекает люстру на LAMP_CROSS её высоты - как на
    // развёрнутом Fold, где она висит от самого верха (30.11.2026, владелец: «в
    // сложенном виде люстру свисающей ниже, чтобы её пересекала деревяшка там
    // же, где в разложенном»). Узкая люстра короче - висит ниже, на цепи длиннее.
    val drop = (edgeY - h * LAMP_CROSS).coerceAtLeast(0f)
    val c = Offset(size.width / 2, drop + h * 0.38f)
    drawCircle(
        Brush.radialGradient(
            0f to Color(0xFFFFD9A0).copy(alpha = 0.50f),
            0.35f to Color(0xFFFFC070).copy(alpha = 0.18f),
            1f to Color.Transparent,
            center = c,
            radius = w * 0.95f,
        ),
        radius = w * 0.95f,
        center = c,
    )
    // Цепь выше люстры - та же цепь с картинки (её верх, срезанный [lampTop]),
    // кусками снизу вверх до верхнего края экрана: звенья продолжают друг друга.
    if (drop > 0.5f && cut > 0) {
        val k = w / img.width
        val chainH = cut * k
        val side = img.width / 16
        val sx = img.width / 2 - side
        val dw = (side * 2 * k).toInt().coerceAtLeast(1)
        val dx = (size.width / 2 - side * k).toInt()
        var y = drop - chainH
        while (y + chainH > 0f) {
            drawImage(
                img,
                srcOffset = androidx.compose.ui.unit.IntOffset(sx, 0),
                srcSize = androidx.compose.ui.unit.IntSize(side * 2, cut),
                dstOffset = androidx.compose.ui.unit.IntOffset(dx, y.toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(dw, chainH.toInt().coerceAtLeast(1) + 1),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
            )
            y -= chainH
        }
    }
    drawImage(
        img,
        srcOffset = androidx.compose.ui.unit.IntOffset(0, cut),
        srcSize = androidx.compose.ui.unit.IntSize(img.width, img.height - cut),
        dstOffset = androidx.compose.ui.unit.IntOffset(x0.toInt(), drop.toInt()),
        dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()),
        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
    )
}

/**
 * На какой доле высоты люстры (от верха огрызка цепи) её пересекает верх
 * карниза: 0,65 - снято со скрина развёрнутого Fold владельца, где люстра
 * висит от верхнего края и ему нравится.
 */
private const val LAMP_CROSS = 0.65f

/** Кнопок справа в карнизе главной: поиск, Флибуста, статистика, «⋮». */
internal const val BAR_BUTTONS = 4

/** Самая узкая кнопка карниза рядом с люстрой: значок 24 dp и по 4 по бокам. */
private val BAR_BUTTON_MIN = 32.dp

/** Справа у панели отступ 4 dp, и 4 dp - зазор между люстрой и кнопками. */
private val BAR_GAP = 8.dp

/**
 * Ширина люстры при ширине карниза [w]: треть с небольшим (150-280 dp), но
 * не шире, чем оставляют кнопки справа, сжатые до [BAR_BUTTON_MIN], - люстра
 * висит посередине, и слева у неё столько же места (30.11.2026, владелец:
 * «уплотнить справа кнопки, чтобы они были не на люстре, а рядом»).
 */
internal fun lampWidth(w: Dp): Dp {
    val want = (w * 0.36f).coerceIn(150.dp, 280.dp)
    val room = w - (BAR_BUTTON_MIN * BAR_BUTTONS + BAR_GAP) * 2
    return (if (room < want) room else want).coerceAtLeast(110.dp)
}

/**
 * Ширина кнопки карниза, когда висит люстра: всё место справа от неё -
 * поровну на [BAR_BUTTONS], но не шире обычных 48 dp. На узком телефоне
 * кнопки сжимаются до 32 dp и встают вплотную к люстре, на широком - как были.
 */
internal fun barButtonWidth(w: Dp): Dp =
    (((w - lampWidth(w)) / 2 - BAR_GAP) / BAR_BUTTONS).coerceIn(BAR_BUTTON_MIN, 48.dp)

/**
 * Где у картинки люстры кончается цепь: первая строка, где что-то есть в
 * стороне от середины (верхние рожки и огни), минус шестнадцатая ширины:
 * кольцо с огрызком цепи остаётся - от него люстра висит у верхнего края.
 */
private fun lampTop(img: androidx.compose.ui.graphics.ImageBitmap): Int {
    val bmp = img.asAndroidBitmap()
    val w = bmp.width
    val row = IntArray(w)
    val mid = w / 2
    val side = w / 16
    for (y in 0 until bmp.height) {
        bmp.getPixels(row, 0, w, 0, y, w, 1)
        for (x in 0 until w) {
            if (x in (mid - side)..(mid + side)) continue
            if ((row[x] ushr 24) > 80) return (y - bmp.width / 16).coerceAtLeast(0)
        }
    }
    return 0
}

/**
 * Верх шкафа над полками - вместо чёрной панели (30.11.2026, владелец: «верх,
 * где написано "Слушалка", чёрный - выглядит не очень»): карниз из той же
 * стенки ореха, темнее, снизу - дубовая кромка и тень на полки.
 */
@Composable
internal fun Modifier.woodCrown(lamp: Boolean = false): Modifier {
    val wall = rememberTexNamed("wood_wall")
    val edge = rememberTex("wood_plank", 7)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val lampImg = androidx.compose.runtime.remember(lamp) { if (lamp) ShelfTex.get(ctx, "lamp_chandelier") else null }
    val lampCut = androidx.compose.runtime.remember(lampImg) { lampImg?.let { lampTop(it) } ?: 0 }
    return this.drawBehind {
        if (wall != null) {
            wall.tile(0.75f, 0f, 0f)
            drawRect(wall.brush)
        } else {
            drawRect(Color(0xFF2E1D12))
        }
        drawRect(Color.Black.copy(alpha = 0.36f))
        drawRect(Brush.verticalGradient(listOf(Color(0xFFFFD39A).copy(alpha = 0.07f), Color.Transparent)))
        val k = 7.dp.toPx()
        val y0 = size.height - k
        if (edge != null) {
            translate(0f, y0) {
                edge.tile(1f, 0f, -60f)
                drawRect(edge.brush, size = Size(size.width, k))
            }
        }
        drawRect(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.45f)), startY = y0, endY = size.height),
            topLeft = Offset(0f, y0),
            size = Size(size.width, k),
        )
        drawLine(Color(0xFFE8B983).copy(alpha = 0.5f), Offset(0f, y0), Offset(size.width, y0), strokeWidth = 1.2f)
        drawRect(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent), startY = size.height, endY = size.height + 14.dp.toPx()),
            topLeft = Offset(0f, size.height),
            size = Size(size.width, 14.dp.toPx()),
        )
        // Люстра: позади названия и кнопок, ниже карниза - поверх полок.
        lampImg?.let { chandelier(it, lampCut, y0) }
    }
}

/** Глубина доски, отступ книг от края и высота кромки - в пикселях глубины камеры. */
private val SHELF_D = 96.dp
private val RECESS_D = 22.dp
private val PLANK_FRONT = 13.dp

/** Место под доской: кромка, днище (если полка выше глаза) и тень. */
private val SHELF_SPACE = 30.dp

/** Полочка «Читаю»: мельче доски шкафа, кромка тоньше, между полочками - меньше места. */
private val LIGHT_D = 60.dp
private val LIGHT_RECESS = 12.dp
private val LIGHT_FRONT = 9.dp
private val LIGHT_SPACE = 20.dp

/** Медовая дымка поверх дуба полочки «Читаю»: светлее досок шкафа, чтобы отличались. */
private val LIGHT_OAK = Color(0xFFFFE2B4).copy(alpha = 0.32f)

/**
 * Ряд книг на полке - в перспективе камеры полки ([ShelfCam]). Книги стоят
 * низом на верхе доски, на глубине [RECESS_D]: кромка доски ниже их тем
 * больше, чем ниже полка относительно глаза. Ниже глаза видно верх доски -
 * тем глубже, чем дальше от глаза; выше глаза верх скрыт, видно днище, а
 * кромка закрывает низ книг (поэтому кромка рисуется поверх ряда). [foot] -
 * сколько под низом книги в её клетке. [seed] - доска (из четырёх дубовых)
 * и сколы у каждой полки свои.
 */
@Composable
internal fun WoodRow(
    foot: Dp,
    modifier: Modifier = Modifier,
    seed: Int = 0,
    /** Подпись полки - внутри секции шкафа, над книгами. */
    header: (@Composable () -> Unit)? = null,
    /**
     * Своя задняя стенка у секции: едет вбок вместе с рядом, соседние секции
     * сверху и снизу стоят (30.11.2026, владелец: «полка должна ехать со своим
     * бэкграундом, не трогая другие полки»). Между секциями - стык панелей.
     */
    ownWall: Boolean = false,
    /**
     * Полочка «Читаю»: светлый дуб, тоньше и мельче доски шкафа, тень под ней
     * мягкая со всех сторон - она висит на стенке сама по себе (30.11.2026).
     */
    light: Boolean = false,
    content: @Composable () -> Unit,
) {
    val cam = rememberShelfCam()
    val board = if (light) rememberTexNamed("wood_oak_panel") else rememberTex("wood_plank", seed)
    val edge = if (light) rememberTexNamed("wood_oak_panel") else rememberTex("wood_plank", seed)
    val wall = rememberTexNamed("wood_wall")
    val origin = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    // Доска едет вместе со своими книгами, когда ряд листают вбок (30.11.2026,
    // владелец: «и сама полка - все отметины»).
    val pan = androidx.compose.runtime.remember { ScrollPan() }
    val wx = (abs(seed) % 768).toFloat()
    val wy = (abs(seed / 7) % 768).toFloat()
    Column(
        modifier
            .fillMaxWidth()
            .nestedScroll(pan)
            .then(
                if (ownWall && wall != null) Modifier.drawBehind {
                    wall.tile(0.75f, wx + pan.x, wy)
                    drawRect(wall.brush)
                    // Стык панелей сверху и снизу секции.
                    val j = 1.5.dp.toPx()
                    drawRect(Color.Black.copy(alpha = 0.55f), size = Size(size.width, j))
                    drawRect(Color.White.copy(alpha = 0.06f), topLeft = Offset(0f, j), size = Size(size.width, 1f))
                    drawRect(Color.Black.copy(alpha = 0.55f), topLeft = Offset(0f, size.height - j), size = Size(size.width, j))
                } else Modifier
            ),
    ) {
        header?.invoke()
        Box(Modifier.fillMaxWidth().onGloballyPositioned { origin.value = it.positionInWindow() }) {
            Canvas(Modifier.matchParentSize()) { shelf(cam, origin.value, foot, board, edge, seed, pan.x, front = false, light = light) }
            content()
            Canvas(Modifier.matchParentSize()) { shelf(cam, origin.value, foot, board, edge, seed, pan.x, front = true, light = light) }
        }
        Spacer(Modifier.height(if (light) LIGHT_SPACE else SHELF_SPACE))
    }
}

/**
 * Доска в перспективе. [front] = false - то, что позади книг (верх доски,
 * сумрак стенки); true - кромка, днище и тень: они перед книгами. Верх и
 * днище - дубовая доска, натянутая в перспективе: волокно сходится к точке
 * схода, как у настоящей.
 */
private fun DrawScope.shelf(
    cam: ShelfCam,
    o: Offset,
    foot: Dp,
    board: PerspTex?,
    edge: PerspTex?,
    seed: Int,
    panX: Float,
    front: Boolean,
    light: Boolean = false,
) {
    val vy = cam.vp.y
    val z0 = cam.z0
    val rec = (if (light) LIGHT_RECESS else RECESS_D).toPx()
    val depth = (if (light) LIGHT_D else SHELF_D).toPx()
    val s = z0 / (z0 + depth)
    // Низ книг (на глубине rec) - в координатах окна.
    val ybW = o.y + size.height - foot.toPx()
    // Переднее ребро верха доски (глубина 0) и дальнее (у стенки).
    val yF = vy + (ybW - vy) * (z0 + rec) / z0
    val yBack = vy + (yF - vy) * s
    val face = (if (light) LIGHT_FRONT else PLANK_FRONT).toPx()
    val yFb = yF + face
    val yUnder = vy + (yFb - vy) * s
    val w = size.width
    fun l(y: Float) = y - o.y
    // Дальняя точка для точки переднего ребра (локальный x).
    fun bx(x: Float) = cam.vp.x + (o.x + x - cam.vp.x) * s - o.x
    val ox = (abs(seed) % 700).toFloat()
    // Плоскость доски (верх или днище) от переднего ребра yFront до дальнего
    // yFar. Доска шириной ряда: её боковые края уходят в точку схода, как у
    // настоящей полки (торцы не видны - оба края дальше от середины, чем глаз).
    fun plane(yFront: Float, yFar: Float) {
        val left = 0f
        val right = w
        val fl = Offset(left, l(yFront))
        val fr = Offset(right, l(yFront))
        val bl = Offset(bx(left), l(yFar))
        val br = Offset(bx(right), l(yFar))
        val path = quad(bl, br, fr, fl)
        if (board != null && board.map(ox - panX, 0f, ox - panX + (right - left), depth, bl, br, fr, fl)) {
            drawPath(path, board.brush)
        } else {
            drawPath(path, Color(0xFF7A5232))
        }
        if (light) drawPath(path, LIGHT_OAK)
    }
    if (!front) {
        // Задняя стенка темнеет к полке (у полочки «Читаю» - нет: она уже
        // экрана, и прямоугольник сумрака встал бы на стенке коробкой).
        val wallTo = l(minOf(yBack, yF))
        if (!light) drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f)), startY = wallTo - 70.dp.toPx(), endY = wallTo),
            topLeft = Offset(0f, wallTo - 70.dp.toPx()),
            size = Size(w, 70.dp.toPx()),
        )
        if (yF > vy + 0.5f) {
            // Ниже глаза: верх доски; у стенки - в тени.
            plane(yF, yBack)
            val t0 = l(yBack)
            val hh = (yF - yBack).coerceAtLeast(0.5f)
            drawRect(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.12f), Color.Transparent), startY = t0, endY = t0 + hh),
                topLeft = Offset(0f, t0),
                size = Size(w, hh),
            )
        }
        return
    }
    val f0 = l(yF)
    if (light) {
        // Полочка висит на стенке сама по себе: тень под ней мягкая со всех
        // сторон, рисуется до кромки - кромка ложится поверх её верха.
        val under = l(if (yFb < vy - 0.5f) vy + (yFb - vy) * s else yFb)
        softShadow(4.dp.toPx(), under - 3.dp.toPx(), w - 4.dp.toPx(), under + 5.dp.toPx(), spread = 12.dp.toPx(), alpha = 0.6f, radius = 6.dp.toPx())
    }
    // Кромка - та же доска; текстура привязана к кромке и не плывёт при прокрутке.
    translate(0f, f0) {
        if (edge != null) {
            edge.tile(1f, -ox + panX, -(abs(seed) % 300).toFloat() - 140f)
            drawRect(edge.brush, size = Size(w, face))
        } else {
            drawRect(Color(0xFF6A4528), size = Size(w, face))
        }
        if (light) drawRect(LIGHT_OAK, size = Size(w, face))
        drawRect(
            Brush.verticalGradient(
                if (light) listOf(Color.Black.copy(alpha = 0.04f), Color.Black.copy(alpha = 0.30f))
                else listOf(Color.Black.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.42f)),
                startY = 0f, endY = face,
            ),
            size = Size(w, face),
        )
        drawLine(Color(0xFFE8B983).copy(alpha = 0.55f), Offset(0f, 0f), Offset(w, 0f), strokeWidth = 1.4f)
        // Сколы и вмятины - постоянные для этой доски.
        var r = (seed and 0x7fffffff) or 1
        fun next(): Int {
            r = (r * 1103515245 + 12345) and 0x7fffffff
            return r
        }
        // Узор сколов повторяется через PERIOD и едет вместе с доской.
        val period = 3000f
        var x0 = (next() % 90).toFloat()
        while (x0 < period) {
            val kind = next() % 5
            val cw = (3 + next() % 9).dp.toPx() * 0.6f
            val chh = (2 + next() % 4).dp.toPx() * 0.6f
            val r1 = (next() % 30) / 100f
            val r2 = (next() % 40) / 100f
            var x = (x0 + panX) % period
            if (x < 0f) x += period
            if (x < w + 20f) when (kind) {
                0, 1 -> {
                    drawPath(Path().apply {
                        moveTo(x, -0.5f); lineTo(x + cw, -0.5f); lineTo(x + cw * (0.4f + r1), chh); close()
                    }, Color(0xFFCFA06C).copy(alpha = 0.75f))
                    drawLine(Color.Black.copy(alpha = 0.35f), Offset(x + cw * 0.5f, chh), Offset(x + cw, 0f), strokeWidth = 0.8f)
                }
                2 -> drawOval(Color.Black.copy(alpha = 0.25f), topLeft = Offset(x, face * (0.3f + r2)), size = Size(cw, chh * 0.7f))
                3 -> drawPath(Path().apply {
                    moveTo(x, face); lineTo(x + cw, face); lineTo(x + cw * 0.5f, face - chh); close()
                }, Color(0xFFB98A58).copy(alpha = 0.7f))
                else -> Unit
            }
            x0 += (50 + next() % 160).dp.toPx() * 0.5f
        }
    }
    var shadowFrom = l(yFb)
    if (yFb < vy - 0.5f) {
        // Выше глаза: днище доски уходит вглубь вниз.
        plane(yFb, yUnder)
        val u0 = l(yFb)
        val uh = (yUnder - yFb).coerceAtLeast(0.5f)
        drawRect(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.40f), Color.Black.copy(alpha = 0.72f)), startY = u0, endY = u0 + uh),
            topLeft = Offset(0f, u0),
            size = Size(w, uh),
        )
        shadowFrom = u0 + uh
    }
    if (light) return
    // Тень доски на стенке под ней: свет сверху, тень длинная и мягкая -
    // плотная у самой доски, дальше тает (было 10 dp и обрывалось полосой).
    // Длиннее нельзя: под доской 30 dp до следующей секции, её стенка обрезала бы тень.
    val shadowH = 16.dp.toPx()
    drawRect(
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.55f),
            0.25f to Color.Black.copy(alpha = 0.30f),
            0.6f to Color.Black.copy(alpha = 0.10f),
            1f to Color.Transparent,
            startY = shadowFrom,
            endY = shadowFrom + shadowH,
        ),
        topLeft = Offset(0f, shadowFrom),
        size = Size(w, shadowH),
    )
}

/** Круглая кнопка «читать» или «слушать» с подписью - у книги в «Читаю». */
@Composable
private fun NowAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, filled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(42.dp)
                // Залитая кнопка выпуклая - с тенью, контурная лежит на дубе.
                .then(if (filled) Modifier.shadow(3.dp, CircleShape) else Modifier)
                .clip(CircleShape)
                .then(if (filled) Modifier.background(c.primary) else Modifier.border(BorderStroke(1.4.dp, c.primary), CircleShape))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = if (filled) c.onPrimary else c.primary, modifier = Modifier.size(20.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Лист бумаги на дереве - под «Читаю». */
@Composable
internal fun PaperCardOnWood(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PaperOnWood) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(6.dp),
            color = PaperOnWood.surface,
            contentColor = PaperOnWood.onSurface,
            shadowElevation = 8.dp,
        ) {
            Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { content() }
        }
    }
}

/** Тень светлых букв на дереве: вниз, мягкая - подписи полок и название в карнизе. */
internal val WoodTextShadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.6f), offset = Offset(0f, 3f), blurRadius = 7f)

/** Подпись ряда на дереве: светлым по тёмному, как табличка на полке. */
@Composable
internal fun WoodLabel(title: String, more: String?, onMore: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            // Светлые буквы на орехе - с тенью, как надпись на табличке.
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp, shadow = WoodTextShadow),
            color = WoodScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (more != null && onMore != null) {
            Text(
                more,
                style = MaterialTheme.typography.labelLarge.copy(shadow = WoodTextShadow),
                color = WoodScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onMore).padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

/** Книга на деревянной полке: без подписи - обложка и есть подпись; тап - карточка, долгое - меню. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WoodBook(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    pages: Int,
    audio: Boolean,
    downloading: Float?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        BookBody(app, book, progress, pages, audio, downloading, eink = false, modifier = Modifier.fillMaxWidth(), tilt = false, onShelf = true)
    }
}

/**
 * Сетка страницы деревянными полками: ряды по ширине экрана, каждый на своей
 * доске; заголовки групп - табличками.
 */
@Composable
internal fun WoodGrid(
    cells: List<ShelfCell>,
    cellView: @Composable (ShelfCell, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().woodBackground()) {
        val gap = 14.dp
        val cols = ((maxWidth - 32.dp + gap) / (112.dp + gap)).toInt().coerceAtLeast(2)
        val tileW = (maxWidth - 32.dp - gap * (cols - 1)) / cols
        // Ряды: заголовок - отдельной строкой, книги - по cols на доску.
        val rows = remember(cells, cols) {
            val out = ArrayList<List<ShelfCell>>()
            var cur = ArrayList<ShelfCell>()
            for (c in cells) {
                if (c is ShelfCell.Head) {
                    if (cur.isNotEmpty()) { out += cur; cur = ArrayList() }
                    out += listOf(c)
                } else {
                    cur += c
                    if (cur.size == cols) { out += cur; cur = ArrayList() }
                }
            }
            if (cur.isNotEmpty()) out += cur
            out
        }
        MaterialTheme(colorScheme = WoodScheme) {
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            ) {
                items(rows.size) { i ->
                    val row = rows[i]
                    val head = row.singleOrNull() as? ShelfCell.Head
                    if (head != null) {
                        WoodLabel(head.title, head.note.takeIf { it.isNotBlank() }, null)
                    } else {
                        WoodRow(bookFoot(tileW), seed = i * 7919 + 17) {
                            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
                                row.forEach { c -> cellView(c, Modifier.width(tileW)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> remember(a: Any?, b: Any?, calc: () -> T): T = androidx.compose.runtime.remember(a, b) { calc() }

// ---------------------------------------------------------------- корешки

/*
 * Корешками (29.11.2026, владелец: «может, сделаем ещё вид, когда они
 * корешками стоят? И там тоже нужна толщина и цветность обложек»): книги
 * стоят на доске вплотную, как в шкафу. Толщина корешка - по числу страниц,
 * цвет - главный цвет обложки (тот же [coverTone], что у переплёта в
 * читалке), название - снизу вверх, как печатают на русских корешках. Высота
 * у книг чуть разная - постоянная, от названия: ровный забор из одинаковых
 * корешков на полку не похож. Начатая - с бумажной закладкой, торчащей сверху.
 */

/** Высота самого высокого корешка; остальные - от 84% до 100%. */
internal val SPINE_H = 178.dp

/** Место над корешком под торчащую закладку. */
private val SPINE_TOP = 26.dp

/** Глубина книги, стоящей корешком, - доля высоты корешка (книга ~2/3 высоты в ширину). */
private const val SPINE_DEPTH = 0.36f

/** Место под корешком: тень на доске. */
internal val SPINE_FOOT = 6.dp

/** Толщина корешка: 18 dp у тонкой книжки, до 54 у тысячи страниц - толще настоящей, чтобы читалось. */
internal fun spineWidth(pages: Int): Dp = (20f + pages / 15f).coerceIn(22f, 62f).dp

/** Цвета корешков по книге - считаются один раз, обложки качаются полкой и так. */
private object SpineTones {
    val cache = android.util.LruCache<String, Int>(1024)
}

/** Запасной цвет, пока обложка не пришла или её нет: тёмные переплётные тона. */
private fun fallbackSpine(book: Book): Color {
    val tones = longArrayOf(0xFF6B2737, 0xFF23395B, 0xFF2F5233, 0xFF7A5A2B, 0xFF4A3B5C, 0xFF5C3A21, 0xFF2B2B2B, 0xFF7B3F2A)
    return Color(tones[abs(book.title.hashCode()) % tones.size])
}

@Composable
private fun spineColor(app: SlushalkaApp, book: Book): Color {
    val tone by androidx.compose.runtime.produceState<Int?>(SpineTones.cache.get(book.id), book.id) {
        if (value != null) return@produceState
        val tree = app.state.treeOf(book)
        val bmp = Covers.cached(book.id) ?: tree?.let { runCatching { Covers.load(app, it, book, app.texts) }.getOrNull() }
        val t = bmp?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coverTone(it) ?: coverAverage(it) } }
        if (t != null) {
            SpineTones.cache.put(book.id, t)
            value = t
        }
    }
    // Главный цвет обложки, чуть темнее (владелец, 29.11.2026: переплёт - ткань
    // или картон, а не глянец; 30.11 - «главный господствующий цвет»): крышки
    // и торцы - того же цвета, что корешок ([SpineArt]).
    return tone?.let { androidx.compose.ui.graphics.lerp(Color(it), Color.Black, 0.22f) } ?: fallbackSpine(book)
}

/** Средний цвет обложки - по уменьшенной копии; поля почти белые и почти чёрные весят меньше. */
private fun coverAverage(b: android.graphics.Bitmap): Int? = runCatching {
    val side = 24
    val small = android.graphics.Bitmap.createScaledBitmap(b, side, side, true)
    val px = IntArray(side * side)
    small.getPixels(px, 0, side, 0, 0, side, side)
    if (small !== b) small.recycle()
    var r = 0.0
    var g = 0.0
    var bl = 0.0
    var w = 0.0
    for (p in px) {
        val pr = (p shr 16) and 0xFF
        val pg = (p shr 8) and 0xFF
        val pb = p and 0xFF
        val lum = (pr + pg + pb) / 3
        val k = if (lum > 235 || lum < 18) 0.25 else 1.0
        r += pr * k; g += pg * k; bl += pb * k; w += k
    }
    if (w <= 0) null else android.graphics.Color.rgb((r / w).toInt(), (g / w).toInt(), (bl / w).toInt())
}.getOrNull()

/** Текст снизу вверх: раскладка поворачивается вместе с ним. */
private fun Modifier.upward(): Modifier = this
    .layout { measurable, constraints ->
        val p = measurable.measure(
            androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxHeight, maxHeight = constraints.maxWidth)
        )
        layout(p.height, p.width) { p.place(-(p.width - p.height) / 2, (p.width - p.height) / 2) }
    }
    .graphicsLayer { rotationZ = -90f }

/** Высота корешка этой книги - постоянная, от названия. */
private fun spineHeight(book: Book): Dp = SPINE_H * (0.84f + 0.16f * ((abs(book.id.hashCode()) % 97) / 96f))

/** Полная высота клетки корешка: корешок, закладка над ним и тень под ним. */
internal val SPINE_CELL_H: Dp get() = SPINE_H + SPINE_TOP + SPINE_FOOT

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpineBook(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    pages: Int,
    audio: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val w = spineWidth(pages)
    val h = spineHeight(book)
    val base = spineColor(app, book)
    val dark = base.luminance() < 0.42f
    val binding = rememberBinding(book)
    // Корешок по обложке (30.11.2026: «корешки должны пытаться повторить
    // обложку, иначе средневековая библиотека»); кожа с золотом - у старых изданий.
    val classic = binding?.leather == true
    val art = rememberSpineArt(app, book).takeIf { !classic }
    val ink = art?.ink ?: if (dark) Color(0xFFF3E9D6) else Color(0xFF231A12)
    val reading = progress.started && !progress.done && marksOn(app)
    val cam = rememberShelfCam()
    val origin = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    val pagesTex = rememberTex("book_pages", abs(book.id.hashCode()) / 3)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val gold = androidx.compose.runtime.remember(book.id) {
        val g = abs(book.id.hashCode() / 11)
        if (g % 10 < 7) ShelfTex.pick(ctx, "gold", g) to ShelfTex.pick(ctx, "gold", g / 10 + 4) else null
    }
    Box(
        modifier
            .width(w)
            .height(SPINE_CELL_H)
            .onGloballyPositioned { origin.value = it.positionInWindow() }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = shownTitle(book.title) },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val o = origin.value
            val bottom = size.height - SPINE_FOOT.toPx()
            val top = bottom - h.toPx()
            val sw = size.width
            val hp = h.toPx()
            // Тень на доске под книгой.
            drawRect(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent), startY = bottom, endY = size.height),
                topLeft = Offset(-1f, bottom),
                size = Size(sw + 2f, size.height - bottom),
            )
            // Сам корешок: цвета обложки сверху вниз (или цвет кожи), поверх -
            // ткань или кожа рельефом; углы чуть скруглены.
            val r = 2.5.dp.toPx()
            val spinePath = Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, top, sw, bottom, CornerRadius(r, r)))
            }
            clipPath(spinePath) {
                val a = art
                if (a != null) {
                    drawImage(
                        a.v,
                        srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                        srcSize = androidx.compose.ui.unit.IntSize(a.v.width, a.v.height),
                        dstOffset = androidx.compose.ui.unit.IntOffset(0, top.toInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(sw.toInt().coerceAtLeast(1), hp.toInt().coerceAtLeast(1)),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                    )
                } else {
                    drawRect(base, topLeft = Offset(0f, top), size = Size(sw, hp))
                }
                binding?.let { drawRect(it.tex.brush, topLeft = Offset(0f, top), size = Size(sw, hp), alpha = if (it.leather) 1f else CLOTH_ALPHA) }
            // Объём: корешок скруглён - края в тени, блик левее середины.
            drawRect(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.42f),
                    0.16f to Color.Black.copy(alpha = 0.08f),
                    0.36f to Color.White.copy(alpha = 0.16f),
                    0.58f to Color.Transparent,
                    0.86f to Color.Black.copy(alpha = 0.14f),
                    1f to Color.Black.copy(alpha = 0.45f),
                ),
                topLeft = Offset(0f, top),
                size = Size(sw, hp),
            )
            }
            // Тиснение у старых изданий в коже: двойные линии у краёв и золотые
            // узоры под ними (`gold_*`, вырезанные с синего льна и чёрной кожи).
            val band = if (dark) Color(0xFFD9B66A).copy(alpha = 0.7f) else Color(0xFF4A3520).copy(alpha = 0.5f)
            if (classic) listOf(top + hp * 0.035f, top + hp * 0.05f, bottom - hp * 0.05f, bottom - hp * 0.035f).forEach { y ->
                drawLine(band, Offset(2f, y), Offset(sw - 2f, y), strokeWidth = 1.1.dp.toPx())
            }
            fun ornament(img: androidx.compose.ui.graphics.ImageBitmap?, cy: Float) {
                img ?: return
                val ow = sw * 0.84f
                val oh = ow * img.height / img.width
                drawImage(
                    img,
                    srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                    srcSize = androidx.compose.ui.unit.IntSize(img.width, img.height),
                    dstOffset = androidx.compose.ui.unit.IntOffset(((sw - ow) / 2).toInt(), (cy - oh / 2).toInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(ow.toInt().coerceAtLeast(1), oh.toInt().coerceAtLeast(1)),
                    alpha = if (dark) 0.95f else 0.8f,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                )
            }
            if (classic) gold?.let { (a, b) ->
                ornament(a, top + hp * 0.078f)
                ornament(b, bottom - hp * 0.078f)
            }
            // Верх книги - в перспективе камеры полки: ниже глаза он виден,
            // уходит в точку схода (левее глаза - вправо, правее - влево).
            val depth = hp * SPINE_DEPTH
            fun back(p: Offset): Offset {
                val b = cam.back(p + o, depth) - o
                return if (b.y < 1f) Offset(b.x, 1f) else b
            }
            val ftl = Offset(0f, top)
            val ftr = Offset(sw, top)
            val btl = back(ftl)
            val btr = back(ftr)
            val cover = androidx.compose.ui.graphics.lerp(base, Color.Black, 0.25f)
            if (btl.y < top - 0.5f) {
                val face = quad(ftl, btl, btr, ftr)
                val seed = abs(book.id.hashCode())
                val sx = (seed % 311).toFloat()
                val sy = ((seed / 311) % 257).toFloat()
                val tex = pagesTex
                // Книга стоит корешком к нам: листы идут от корешка вглубь -
                // линии картинки ложатся вдоль глубины.
                if (tex != null && tex.map(sx, sy, sx + sw * 1.1f, sy + depth * 1.1f, ftl, ftr, btr, btl)) {
                    drawPath(face, tex.brush)
                } else {
                    drawPath(face, Brush.verticalGradient(listOf(Color(0xFFEFE6D4), Color(0xFFCDBEA2)), startY = top, endY = btl.y))
                }
                drawPath(face, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.26f)), startY = top, endY = btl.y))
                // Торец корешка спереди и крышки по бокам - цветом переплёта.
                val capF = (2.dp.toPx() / (top - btl.y).coerceAtLeast(1f)).coerceIn(0.04f, 0.2f)
                val capQ = quad(ftl, ftr, lerpO(ftr, btr, capF), lerpO(ftl, btl, capF))
                drawPath(capQ, cover)
                binding?.let { drawPath(capQ, it.tex.brush) }
                drawLine(cover, ftl, btl, strokeWidth = 1.6.dp.toPx())
                drawLine(cover, ftr, btr, strokeWidth = 1.6.dp.toPx())
                drawLine(Color.Black.copy(alpha = 0.3f), ftl, ftr, strokeWidth = 1f)
                if (reading) {
                    val baseP = lerpO(lerpO(ftl, btl, 0.5f), lerpO(ftr, btr, 0.5f), 0.55f)
                    val bw = 4.dp.toPx()
                    val tip = (baseP.y - 8.dp.toPx()).coerceAtLeast(1f)
                    drawPath(Path().apply {
                        moveTo(baseP.x - bw / 2, baseP.y + 1f)
                        lineTo(baseP.x - bw / 2, tip + 1.5.dp.toPx())
                        quadraticTo(baseP.x - bw / 2, tip, baseP.x, tip)
                        quadraticTo(baseP.x + bw / 2, tip, baseP.x + bw / 2, tip + 1.5.dp.toPx())
                        lineTo(baseP.x + bw / 2, baseP.y + 1f)
                        close()
                    }, Color(0xFFB3362C))
                }
            } else if (reading) {
                val bw = 4.dp.toPx()
                drawRect(Color(0xFFB3362C), topLeft = Offset(sw * 0.55f - bw / 2, (top - 7.dp.toPx()).coerceAtLeast(1f)), size = Size(bw, 8.dp.toPx()))
            }
        }
        // Название и фамилия - снизу вверх, двумя строками (29.11.2026: «помельче
        // и двумя строками, чтобы влезало всё»). Кегль подбирается по корешку:
        // самый крупный, при котором и название, и фамилия влезают целиком.
        val title = shownTitle(book.title)
        val surname = book.author.trim().split(' ').lastOrNull()?.takeIf { it.isNotBlank() && it.length < 28 }
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        // 30.11.2026: «надо умещать название хотя бы» - если строкой не влезает,
        // название в две строки (с фамилией, если корешок толстый, иначе без неё).
        val plan = androidx.compose.runtime.remember(title, surname, w, h) {
            val lenPx = with(density) { (h * 0.80f).roundToPx() }
            val thickPx = with(density) { (w - 3.dp).toPx() }
            fun st(sz: Float, bold: Boolean) = androidx.compose.ui.text.TextStyle(
                fontSize = sz.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            )
            fun lineH(sz: Float) = with(density) { (sz * 1.08f).sp.toPx() }
            fun one(t: String, sz: Float, bold: Boolean) = measurer.measure(t, st(sz, bold), softWrap = false, maxLines = 1).size.width <= lenPx
            fun two(t: String, sz: Float) = !measurer.measure(
                t, st(sz, true), maxLines = 2, constraints = androidx.compose.ui.unit.Constraints(maxWidth = lenPx),
            ).hasVisualOverflow
            val sizes = listOf(10.5f, 10f, 9.5f, 9f, 8.5f, 8f, 7.5f, 7f, 6.5f)
            val single = sizes.firstOrNull { sz ->
                one(title, sz, true) && (surname == null || one(surname, sz * 0.88f, false)) && lineH(sz) * (if (surname != null) 2 else 1) <= thickPx
            }
            val withName = if (single == null && surname != null) sizes.firstOrNull { sz ->
                two(title, sz) && one(surname, sz * 0.88f, false) && lineH(sz) * 3 <= thickPx
            } else null
            val bare = if (single == null && withName == null) sizes.firstOrNull { sz -> two(title, sz) && lineH(sz) * 2 <= thickPx } else null
            when {
                single != null -> Triple(single, 1, surname != null)
                withName != null -> Triple(withName, 2, true)
                bare != null -> Triple(bare, 2, false)
                else -> Triple(6.5f, 1, surname != null && lineH(6.5f) * 2 <= thickPx)
            }
        }
        val fit = plan.first
        // Тень под буквами: корешок по обложке бывает пёстрым.
        val halo = androidx.compose.ui.graphics.Shadow(
            color = (if (ink.luminance() > 0.5f) Color.Black else Color.White).copy(alpha = 0.55f), blurRadius = 3f,
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = SPINE_FOOT + h * 0.10f)
                .width(w)
                .height(h * 0.80f),
            contentAlignment = Alignment.Center,
        ) {
            Column(Modifier.upward(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    title,
                    color = ink,
                    fontSize = fit.sp,
                    lineHeight = (fit * 1.08f).sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                    maxLines = plan.second,
                    softWrap = plan.second > 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.ui.text.TextStyle(shadow = halo),
                )
                if (surname != null && plan.third) {
                    Text(
                        surname,
                        color = ink.copy(alpha = 0.8f),
                        fontSize = (fit * 0.88f).sp,
                        lineHeight = (fit * 1.0f).sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = androidx.compose.ui.text.TextStyle(shadow = halo),
                    )
                }
            }
        }
        if (audio && w >= 19.dp) {
            Icon(
                Glyphs.Headphones,
                contentDescription = null,
                tint = ink.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = SPINE_FOOT + 2.dp).size(9.dp),
            )
        }
    }
}

/** Серия корешками вплотную - тап по любому открывает серию. */
@Composable
internal fun SpineSet(
    app: SlushalkaApp,
    books: List<Book>,
    progress: (Book) -> Progress,
    pages: (Book) -> Int,
    audio: (Book) -> Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        books.take(SET_MAX).forEach { b ->
            SpineBook(app, b, progress(b), pages(b), audio(b), onClick = onOpen, onLongClick = onOpen)
        }
    }
}

private const val SET_MAX = 8

/** Ширина клетки корешками - для раскладки рядов по ширине экрана. */
internal fun spineCellWidth(cell: ShelfCell, pages: (Book) -> Int): Dp = when (cell) {
    is ShelfCell.One -> spineWidth(pages(cell.book))
    is ShelfCell.Stack -> cell.books.take(SET_MAX).fold(0.dp) { acc, b -> acc + spineWidth(pages(b)) }
    is ShelfCell.Head -> 0.dp
    is ShelfCell.Thing -> decorWidth(cell.kind, SPINE_H)
}

/**
 * Страница корешками: ряды набираются по ширине экрана (корешки разной
 * толщины), каждый ряд - на своей доске.
 */
@Composable
internal fun SpineGrid(
    cells: List<ShelfCell>,
    widthOf: (ShelfCell) -> Dp,
    cellView: @Composable (ShelfCell, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().woodBackground()) {
        val avail = maxWidth - 32.dp
        val rows = remember(cells, avail) {
            val out = ArrayList<List<ShelfCell>>()
            var cur = ArrayList<ShelfCell>()
            var used = 0.dp
            for (c in cells) {
                if (c is ShelfCell.Head) {
                    if (cur.isNotEmpty()) { out += cur; cur = ArrayList(); used = 0.dp }
                    out += listOf(c)
                    continue
                }
                val w = widthOf(c) + 2.dp
                if (cur.isNotEmpty() && used + w > avail) { out += cur; cur = ArrayList(); used = 0.dp }
                cur += c
                used += w
            }
            if (cur.isNotEmpty()) out += cur
            out
        }
        MaterialTheme(colorScheme = WoodScheme) {
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            ) {
                items(rows.size) { i ->
                    val row = rows[i]
                    val head = row.singleOrNull() as? ShelfCell.Head
                    if (head != null) {
                        WoodLabel(head.title, head.note.takeIf { it.isNotBlank() }, null)
                    } else {
                        WoodRow(SPINE_FOOT, seed = i * 7919 + 29) {
                            Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.Bottom) {
                                row.forEach { c -> cellView(c, Modifier) }
                            }
                        }
                    }
                }
            }
        }
    }
}
