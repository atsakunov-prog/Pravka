package ru.zf.slushalka.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/*
 * Вещи на полках между книгами (29.11.2026, владелец: «на полках должно быть
 * больше артефактов: лего-постройки между книжками, вазы, очки, маленькие
 * статуэтки - всё, что стоит на полках для дизайна»). Рисуются кодом в той же
 * проекции, что книги и доска: сверху видны верх горшка, вазы, кубиков;
 * тень ложится на доску вглубь-вправо. Какая вещь где стоит - постоянно, от
 * названия ряда и места: полка не перетасовывается при каждом открытии.
 */

/** Что стоит на полке. */
internal enum class Decor { VASE, PLANT, GLASSES, LEGO, OWL, HOURGLASS, STACK, GLOBE, FRAME, CANDLE, TOY, CAMERA, LIGHTHOUSE }

/** Ширина и высота вещи при высоте книги [bookH]. */
internal fun decorSize(kind: Decor, bookH: Dp): Pair<Dp, Dp> = when (kind) {
    Decor.VASE -> bookH * 0.40f to bookH * 0.52f
    Decor.PLANT -> bookH * 0.46f to bookH * 0.58f
    Decor.GLASSES -> bookH * 0.46f to bookH * 0.14f
    Decor.LEGO -> bookH * 0.40f to bookH * 0.46f
    Decor.OWL -> bookH * 0.26f to bookH * 0.34f
    Decor.HOURGLASS -> bookH * 0.20f to bookH * 0.40f
    Decor.STACK -> bookH * 0.50f to bookH * 0.46f
    Decor.GLOBE -> bookH * 0.36f to bookH * 0.54f
    Decor.FRAME -> bookH * 0.44f to bookH * 0.48f
    Decor.CANDLE -> bookH * 0.18f to bookH * 0.30f
    Decor.TOY -> bookH * 0.48f to bookH * 0.40f
    Decor.CAMERA -> bookH * 0.48f to bookH * 0.30f
    Decor.LIGHTHOUSE -> bookH * 0.30f to bookH * 0.68f
}

/** Ширина клетки вещи с полями по бокам. */
internal fun decorWidth(kind: Decor, bookH: Dp): Dp = decorSize(kind, bookH).first + 14.dp

/**
 * Вещи в ряду: после каждых 3-6 книг - вещь, своя для ряда и места. Ряд
 * короче четырёх книг - без вещей: две книги и ваза - уже не полка с книгами.
 */
internal fun withDecor(cells: List<ShelfCell>, rowKey: String, kinds: List<Decor> = Decor.entries): List<ShelfCell> {
    val books = cells.count { it !is ShelfCell.Head }
    if (books < 4 || kinds.isEmpty()) return cells
    val out = ArrayList<ShelfCell>(cells.size + cells.size / 3)
    var seed = abs(rowKey.hashCode())
    var gap = 2 + seed % 3
    var since = 0
    var last = -1
    var n = 0
    for (c in cells) {
        if (c is ShelfCell.Head) {
            out += c
            since = 0
            continue
        }
        out += c
        since++
        if (since >= gap) {
            seed = (seed * 1103515245 + 12345) and 0x7fffffff
            var k = seed % kinds.size
            if (k == last && kinds.size > 1) k = (k + 1) % kinds.size
            last = k
            out += ShelfCell.Thing(kinds[k], seed, "$rowKey:${n++}")
            since = 0
            gap = 3 + (seed / 7) % 4
        }
    }
    return out
}

/** Вещь на полке: стоит низом на той же линии, что книги; [foot] - место под тень. */
@Composable
internal fun DecorItem(kind: Decor, seed: Int, bookH: Dp, foot: Dp, modifier: Modifier = Modifier) {
    val (w, h) = decorSize(kind, bookH)
    val side = 7.dp
    // Картинка вещи, если она есть в приложении (decor_vase_1.webp и т.п.) -
    // рисованная кодом остаётся запасом.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val sprite = androidx.compose.runtime.remember(kind, seed) { Sprites.pick(ctx, kind, seed) }
    if (sprite != null) {
        val aspect = sprite.width.toFloat() / sprite.height.coerceAtLeast(1)
        val sw = (h * aspect).coerceAtMost(bookH * 0.9f)
        val sh = sw / aspect
        Canvas(modifier.size(width = sw + side * 2, height = sh + foot)) {
            val x0 = side.toPx()
            val base = size.height - foot.toPx()
            drawShadow(x0, base, sw.toPx())
            drawImage(
                sprite,
                dstOffset = androidx.compose.ui.unit.IntOffset(x0.toInt(), (base - sh.toPx()).toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(sw.toPx().toInt(), sh.toPx().toInt()),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
            )
        }
        return
    }
    Canvas(modifier.size(width = w + side * 2, height = h + foot)) {
        val x0 = side.toPx()
        val bw = w.toPx()
        val bh = h.toPx()
        val base = size.height - foot.toPx()
        // Тень на доске: вглубь-вправо, как у книг.
        drawShadow(x0, base, bw)
        when (kind) {
            Decor.VASE -> vase(x0, base, bw, bh, seed)
            Decor.PLANT -> plant(x0, base, bw, bh, seed)
            Decor.GLASSES -> glasses(x0, base, bw, bh)
            Decor.LEGO -> lego(x0, base, bw, bh, seed)
            Decor.OWL -> owl(x0, base, bw, bh, seed)
            Decor.HOURGLASS -> hourglass(x0, base, bw, bh)
            Decor.STACK -> stack(x0, base, bw, bh, seed)
            Decor.GLOBE -> globe(x0, base, bw, bh)
            Decor.FRAME -> frame(x0, base, bw, bh, seed)
            Decor.CANDLE -> candle(x0, base, bw, bh)
            // Эти только картинками; без картинки - стопка книг.
            Decor.TOY, Decor.CAMERA, Decor.LIGHTHOUSE -> stack(x0, base, bw, bh * 0.5f, seed)
        }
    }
}

private fun DrawScope.drawShadow(x0: Float, base: Float, bw: Float) {
    val d = 5.dp.toPx()
    val p = Path().apply {
        moveTo(x0 + bw * 0.1f, base)
        lineTo(x0 + bw * 0.1f + d * 1.4f, base - d)
        lineTo(x0 + bw + d * 1.4f, base - d)
        lineTo(x0 + bw, base + 1.dp.toPx())
        close()
    }
    drawPath(p, Color.Black.copy(alpha = 0.30f))
}

/** Объём: края в тени, блик левее середины. */
private fun roundShade(x: Float, w: Float) = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0.35f),
    0.3f to Color.White.copy(alpha = 0.18f),
    0.45f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.40f),
    startX = x, endX = x + w,
)

private fun pick(seed: Int, vararg c: Long) = Color(c[abs(seed / 3) % c.size])

private fun DrawScope.vase(x0: Float, base: Float, bw: Float, bh: Float, seed: Int) {
    val glaze = pick(seed, 0xFF8FB3A2, 0xFF2F4F8F, 0xFFB5603A, 0xFFE6DCC6, 0xFF2B2B2B, 0xFF7B2E3A)
    val cx = x0 + bw / 2
    val top = base - bh
    val p = Path().apply {
        moveTo(cx - bw * 0.22f, base)
        cubicTo(cx - bw * 0.62f, base - bh * 0.30f, cx - bw * 0.48f, base - bh * 0.62f, cx - bw * 0.16f, base - bh * 0.80f)
        lineTo(cx - bw * 0.14f, top + bh * 0.06f)
        lineTo(cx - bw * 0.22f, top)
        lineTo(cx + bw * 0.22f, top)
        lineTo(cx + bw * 0.14f, top + bh * 0.06f)
        lineTo(cx + bw * 0.16f, base - bh * 0.80f)
        cubicTo(cx + bw * 0.48f, base - bh * 0.62f, cx + bw * 0.62f, base - bh * 0.30f, cx + bw * 0.22f, base)
        close()
    }
    drawPath(p, glaze)
    drawPath(p, roundShade(x0, bw))
    // Горлышко сверху - овалом: смотрим сверху.
    drawOval(Color.Black.copy(alpha = 0.55f), topLeft = Offset(cx - bw * 0.2f, top - bh * 0.025f), size = Size(bw * 0.4f, bh * 0.05f))
    // Блик глазури.
    drawLine(Color.White.copy(alpha = 0.35f), Offset(cx - bw * 0.24f, base - bh * 0.55f), Offset(cx - bw * 0.30f, base - bh * 0.25f), strokeWidth = 2.dp.toPx())
}

private fun DrawScope.plant(x0: Float, base: Float, bw: Float, bh: Float, seed: Int) {
    val cx = x0 + bw / 2
    val potH = bh * 0.38f
    val potTop = base - potH
    // Листья - до горшка, чтобы горшок лежал поверх.
    val greens = listOf(Color(0xFF3F6B3A), Color(0xFF5A8A4A), Color(0xFF2E5530), Color(0xFF6E9A55))
    val leaves = 7
    for (i in 0 until leaves) {
        val ang = -70f + 140f * i / (leaves - 1) + ((seed shr i) % 9 - 4)
        val len = bh * (0.42f + 0.18f * ((seed shr (i + 2)) % 5) / 4f)
        rotate(ang, pivot = Offset(cx, potTop)) {
            val leaf = Path().apply {
                moveTo(cx, potTop)
                quadraticTo(cx - bw * 0.16f, potTop - len * 0.5f, cx, potTop - len)
                quadraticTo(cx + bw * 0.16f, potTop - len * 0.5f, cx, potTop)
                close()
            }
            drawPath(leaf, greens[i % greens.size])
            drawLine(Color.Black.copy(alpha = 0.2f), Offset(cx, potTop), Offset(cx, potTop - len * 0.9f), strokeWidth = 0.8f)
        }
    }
    val pot = Path().apply {
        moveTo(cx - bw * 0.38f, potTop)
        lineTo(cx + bw * 0.38f, potTop)
        lineTo(cx + bw * 0.28f, base)
        lineTo(cx - bw * 0.28f, base)
        close()
    }
    val clay = pick(seed, 0xFFB4623E, 0xFFDAD2C2, 0xFF4B5563)
    drawPath(pot, clay)
    drawPath(pot, roundShade(cx - bw * 0.38f, bw * 0.76f))
    drawRect(Color.Black.copy(alpha = 0.18f), topLeft = Offset(cx - bw * 0.40f, potTop), size = Size(bw * 0.80f, potH * 0.16f))
    drawOval(Color(0xFF3A2A1E), topLeft = Offset(cx - bw * 0.34f, potTop - potH * 0.05f), size = Size(bw * 0.68f, potH * 0.12f))
}

private fun DrawScope.glasses(x0: Float, base: Float, bw: Float, bh: Float) {
    val frame = Color(0xFF2A1E16)
    val lensW = bw * 0.36f
    val lensH = bh * 0.85f
    val y = base - lensH
    val stroke = Stroke(width = 2.2.dp.toPx())
    // Дужки уходят вглубь-вправо.
    drawLine(frame, Offset(x0 + bw * 0.05f, y + lensH * 0.3f), Offset(x0 + bw * 0.30f, y - lensH * 0.15f), strokeWidth = 1.6.dp.toPx())
    drawLine(frame, Offset(x0 + bw * 0.95f, y + lensH * 0.3f), Offset(x0 + bw * 1.05f, y - lensH * 0.15f), strokeWidth = 1.6.dp.toPx())
    for (lx in listOf(x0 + bw * 0.06f, x0 + bw * 0.58f)) {
        drawOval(Color(0xFF9FB8C8).copy(alpha = 0.35f), topLeft = Offset(lx, y), size = Size(lensW, lensH))
        drawOval(frame, topLeft = Offset(lx, y), size = Size(lensW, lensH), style = stroke)
        drawLine(Color.White.copy(alpha = 0.5f), Offset(lx + lensW * 0.25f, y + lensH * 0.3f), Offset(lx + lensW * 0.45f, y + lensH * 0.2f), strokeWidth = 1.dp.toPx())
    }
    drawLine(frame, Offset(x0 + bw * 0.42f, y + lensH * 0.35f), Offset(x0 + bw * 0.58f, y + lensH * 0.35f), strokeWidth = 2.dp.toPx())
}

private fun DrawScope.lego(x0: Float, base: Float, bw: Float, bh: Float, seed: Int) {
    val colors = listOf(Color(0xFFC91A09), Color(0xFFF2CD37), Color(0xFF0055BF), Color(0xFF237841), Color(0xFFF4F4F4), Color(0xFFFE8A18))
    val rows = 4
    val brickH = bh / rows * 0.82f
    var y = base
    var s = seed
    for (r in 0 until rows) {
        s = (s * 1103515245 + 12345) and 0x7fffffff
        val c = colors[s % colors.size]
        val wFrac = when (r) { 0 -> 1f; 1 -> 0.82f; 2 -> 0.64f; else -> 0.42f }
        val bwR = bw * wFrac
        val bx = x0 + (bw - bwR) * (if (r % 2 == 0) 0.2f else 0.6f)
        val top = y - brickH
        drawRect(c, topLeft = Offset(bx, top), size = Size(bwR, brickH))
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Black.copy(alpha = 0.22f)), startY = top, endY = y), topLeft = Offset(bx, top), size = Size(bwR, brickH))
        drawLine(Color.Black.copy(alpha = 0.35f), Offset(bx, y), Offset(bx + bwR, y), strokeWidth = 1f)
        // Шипы сверху у верхнего кирпича и там, где верх открыт.
        val studs = (bwR / (brickH * 0.9f)).toInt().coerceAtLeast(1)
        val sw = brickH * 0.5f
        for (k in 0 until studs) {
            val sx = bx + (k + 0.5f) * bwR / studs - sw / 2
            drawRect(c, topLeft = Offset(sx, top - sw * 0.35f), size = Size(sw, sw * 0.4f))
            drawOval(Color.White.copy(alpha = 0.25f), topLeft = Offset(sx, top - sw * 0.5f), size = Size(sw, sw * 0.3f))
        }
        y = top
    }
}

private fun DrawScope.owl(x0: Float, base: Float, bw: Float, bh: Float, seed: Int) {
    val body = pick(seed, 0xFF8C6A3A, 0xFFE9E2D2, 0xFF3C3C3C)
    val cx = x0 + bw / 2
    drawOval(body, topLeft = Offset(x0, base - bh * 0.72f), size = Size(bw, bh * 0.72f))
    drawOval(body, topLeft = Offset(x0 + bw * 0.1f, base - bh), size = Size(bw * 0.8f, bh * 0.45f))
    // Уши-пёрышки.
    for (sgn in listOf(-1f, 1f)) {
        val ear = Path().apply {
            moveTo(cx + sgn * bw * 0.18f, base - bh * 0.92f)
            lineTo(cx + sgn * bw * 0.38f, base - bh * 1.04f)
            lineTo(cx + sgn * bw * 0.34f, base - bh * 0.84f)
            close()
        }
        drawPath(ear, body)
        drawOval(Color(0xFFF3EBD8), topLeft = Offset(cx + sgn * bw * 0.2f - bw * 0.14f, base - bh * 0.82f), size = Size(bw * 0.28f, bw * 0.28f))
        drawCircle(Color(0xFF1B1B1B), radius = bw * 0.07f, center = Offset(cx + sgn * bw * 0.2f, base - bh * 0.82f + bw * 0.14f))
    }
    drawPath(Path().apply {
        moveTo(cx - bw * 0.05f, base - bh * 0.66f); lineTo(cx + bw * 0.05f, base - bh * 0.66f); lineTo(cx, base - bh * 0.58f); close()
    }, Color(0xFFC8962E))
    drawOval(roundShade(x0, bw), topLeft = Offset(x0, base - bh * 0.72f), size = Size(bw, bh * 0.72f))
}

private fun DrawScope.hourglass(x0: Float, base: Float, bw: Float, bh: Float) {
    val wood = Color(0xFF6B4226)
    val disc = bh * 0.07f
    drawRoundRect(wood, topLeft = Offset(x0, base - disc), size = Size(bw, disc), cornerRadius = CornerRadius(2f))
    drawRoundRect(wood, topLeft = Offset(x0, base - bh), size = Size(bw, disc), cornerRadius = CornerRadius(2f))
    val cx = x0 + bw / 2
    val gTop = base - bh + disc
    val gBot = base - disc
    val mid = (gTop + gBot) / 2
    val glass = Path().apply {
        moveTo(x0 + bw * 0.12f, gTop)
        lineTo(x0 + bw * 0.88f, gTop)
        quadraticTo(x0 + bw * 0.9f, mid - (mid - gTop) * 0.3f, cx + bw * 0.06f, mid)
        quadraticTo(x0 + bw * 0.9f, mid + (gBot - mid) * 0.3f, x0 + bw * 0.88f, gBot)
        lineTo(x0 + bw * 0.12f, gBot)
        quadraticTo(x0 + bw * 0.1f, mid + (gBot - mid) * 0.3f, cx - bw * 0.06f, mid)
        quadraticTo(x0 + bw * 0.1f, mid - (mid - gTop) * 0.3f, x0 + bw * 0.12f, gTop)
        close()
    }
    drawPath(glass, Color(0xFFCFE3EA).copy(alpha = 0.35f))
    // Песок: внизу горкой, сверху остаток.
    drawPath(Path().apply {
        moveTo(x0 + bw * 0.16f, gBot); lineTo(x0 + bw * 0.84f, gBot); lineTo(cx, gBot - (gBot - mid) * 0.55f); close()
    }, Color(0xFFD9B26A))
    drawPath(Path().apply {
        moveTo(x0 + bw * 0.3f, mid - (mid - gTop) * 0.45f); lineTo(x0 + bw * 0.7f, mid - (mid - gTop) * 0.45f); lineTo(cx, mid - 2f); close()
    }, Color(0xFFD9B26A))
    drawPath(glass, Color.White.copy(alpha = 0.5f), style = Stroke(width = 1.dp.toPx()))
    for (px in listOf(x0 + bw * 0.08f, x0 + bw * 0.86f)) {
        drawRect(wood, topLeft = Offset(px, gTop), size = Size(bw * 0.06f, gBot - gTop))
    }
}

private fun DrawScope.stack(x0: Float, base: Float, bw: Float, bh: Float, seed: Int) {
    val colors = listOf(Color(0xFF6B2737), Color(0xFF23395B), Color(0xFF2F5233), Color(0xFF7A5A2B), Color(0xFF3B3B3B), Color(0xFF8A4B2A))
    var y = base
    var s = seed
    val each = bh / 3
    for (i in 0 until 3) {
        s = (s * 1103515245 + 12345) and 0x7fffffff
        val c = colors[s % colors.size]
        val w = bw * (0.86f + 0.14f * ((s shr 4) % 10) / 9f)
        val x = x0 + (bw - w) * ((s shr 8) % 10) / 9f
        val top = y - each
        // Страницы сверху (лежит плашмя - видна обрезная сторона справа).
        drawRect(Color(0xFFEDE4D0), topLeft = Offset(x + w * 0.04f, top), size = Size(w * 0.92f, each))
        for (k in 1..3) drawLine(Color.Black.copy(alpha = 0.08f), Offset(x + w * 0.04f, top + each * k / 4), Offset(x + w * 0.96f, top + each * k / 4), strokeWidth = 0.7f)
        // Корешок спереди - цветом переплёта.
        drawRect(c, topLeft = Offset(x, top), size = Size(w * 0.9f, each))
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.15f), Color.Black.copy(alpha = 0.3f)), startY = top, endY = y), topLeft = Offset(x, top), size = Size(w * 0.9f, each))
        drawLine(Color(0xFFD9B66A).copy(alpha = 0.6f), Offset(x + w * 0.08f, top + each * 0.5f), Offset(x + w * 0.5f, top + each * 0.5f), strokeWidth = 1.dp.toPx())
        y = top
    }
}

private fun DrawScope.globe(x0: Float, base: Float, bw: Float, bh: Float) {
    val cx = x0 + bw / 2
    val r = bw * 0.48f
    val cy = base - bh + r
    val wood = Color(0xFF5A3A22)
    drawRoundRect(wood, topLeft = Offset(cx - bw * 0.3f, base - bh * 0.06f), size = Size(bw * 0.6f, bh * 0.06f), cornerRadius = CornerRadius(3f))
    drawRect(wood, topLeft = Offset(cx - 1.5.dp.toPx(), cy + r * 0.8f), size = Size(3.dp.toPx(), base - bh * 0.06f - cy - r * 0.8f))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF7FA7C4), Color(0xFF2E5B7E)), center = Offset(cx - r * 0.3f, cy - r * 0.3f), radius = r * 1.4f), radius = r, center = Offset(cx, cy))
    // Материки - пятнами.
    val land = Color(0xFF9C8A5A)
    drawOval(land, topLeft = Offset(cx - r * 0.6f, cy - r * 0.5f), size = Size(r * 0.7f, r * 0.45f))
    drawOval(land, topLeft = Offset(cx + r * 0.05f, cy - r * 0.1f), size = Size(r * 0.45f, r * 0.75f))
    drawOval(land, topLeft = Offset(cx - r * 0.4f, cy + r * 0.25f), size = Size(r * 0.35f, r * 0.3f))
    drawCircle(Color.Black.copy(alpha = 0.25f), radius = r, center = Offset(cx, cy), style = Stroke(width = 1.dp.toPx()))
    // Меридиан.
    drawArc(Color(0xFFB08A4A), startAngle = 200f, sweepAngle = 230f, useCenter = false, topLeft = Offset(cx - r * 1.12f, cy - r * 1.12f), size = Size(r * 2.24f, r * 2.24f), style = Stroke(width = 1.6.dp.toPx()))
    drawCircle(Color.White.copy(alpha = 0.25f), radius = r * 0.25f, center = Offset(cx - r * 0.4f, cy - r * 0.45f))
}

private fun DrawScope.frame(x0: Float, base: Float, bw: Float, bh: Float, seed: Int) {
    val wood = pick(seed, 0xFF3A2516, 0xFFB08850, 0xFF1E1E1E)
    // Рамка чуть откинута назад: верх уже низа.
    val inset = bw * 0.06f
    val p = Path().apply {
        moveTo(x0, base); lineTo(x0 + bw, base); lineTo(x0 + bw - inset, base - bh); lineTo(x0 + inset, base - bh); close()
    }
    drawPath(p, wood)
    val m = bw * 0.12f
    val photo = Rect(x0 + m, base - bh + m, x0 + bw - m, base - m)
    drawRect(Brush.verticalGradient(listOf(Color(0xFF9DB8CF), Color(0xFFE3D3B0), Color(0xFF6F8F5A)), startY = photo.top, endY = photo.bottom), topLeft = photo.topLeft, size = photo.size)
    // Холмы на фото.
    drawPath(Path().apply {
        moveTo(photo.left, photo.bottom); quadraticTo(photo.left + photo.width * 0.3f, photo.top + photo.height * 0.45f, photo.left + photo.width * 0.6f, photo.top + photo.height * 0.7f)
        quadraticTo(photo.left + photo.width * 0.8f, photo.top + photo.height * 0.55f, photo.right, photo.top + photo.height * 0.68f); lineTo(photo.right, photo.bottom); close()
    }, Color(0xFF4F6E45))
    drawRect(Color.White.copy(alpha = 0.10f), topLeft = photo.topLeft, size = Size(photo.width, photo.height * 0.4f))
}

private fun DrawScope.candle(x0: Float, base: Float, bw: Float, bh: Float) {
    val wax = Color(0xFFEFE6D2)
    val top = base - bh * 0.92f
    drawRect(wax, topLeft = Offset(x0, top), size = Size(bw, base - top))
    drawRect(roundShade(x0, bw), topLeft = Offset(x0, top), size = Size(bw, base - top))
    drawOval(Color(0xFFF7F0E0), topLeft = Offset(x0, top - bw * 0.12f), size = Size(bw, bw * 0.24f))
    // Подтёк и фитиль.
    drawRoundRect(wax, topLeft = Offset(x0 + bw * 0.62f, top), size = Size(bw * 0.14f, bh * 0.22f), cornerRadius = CornerRadius(4f))
    drawLine(Color(0xFF2A2A2A), Offset(x0 + bw / 2, top), Offset(x0 + bw / 2 + 1f, base - bh), strokeWidth = 1.2.dp.toPx())
}

/**
 * Картинки вещей: `res/drawable-nodpi/decor_<вещь>_<1..6>.webp|png` (vase,
 * plant, glasses, lego, owl, hourglass, stack, globe, frame, candle) -
 * прозрачный фон, вид чуть сверху, свет слева сверху. Нет картинки - вещь
 * рисуется кодом. Какая из нескольких - от места на полке.
 */
internal object Sprites {
    private val cache = HashMap<Int, androidx.compose.ui.graphics.ImageBitmap>()

    /**
     * Вещи, у которых есть картинки. Когда их хотя бы три, на полке стоят
     * только они: фотографичные рядом с рисованными смотрелись бы аппликацией.
     */
    fun kinds(ctx: android.content.Context): List<Decor> {
        val with = Decor.entries.filter { k ->
            ctx.resources.getIdentifier("decor_${k.name.lowercase()}_1", "drawable", ctx.packageName) != 0
        }
        return if (with.size >= 3) with else Decor.entries
    }

    fun pick(ctx: android.content.Context, kind: Decor, seed: Int): androidx.compose.ui.graphics.ImageBitmap? {
        val name = kind.name.lowercase()
        val ids = (1..6).map { ctx.resources.getIdentifier("decor_${name}_$it", "drawable", ctx.packageName) }.filter { it != 0 }
        if (ids.isEmpty()) return null
        val id = ids[abs(seed / 13) % ids.size]
        return synchronized(cache) {
            cache.getOrPut(id) {
                android.graphics.BitmapFactory.decodeResource(ctx.resources, id, android.graphics.BitmapFactory.Options().apply { inScaled = false })
                    .asImageBitmap()
            }
        }
    }
}
