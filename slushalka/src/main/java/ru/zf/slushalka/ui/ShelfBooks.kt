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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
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

/** Высота книги объёмом при ширине [width]: обложка 2:3 и место под ленточку снизу. */
internal fun bookHeight(width: Dp): Dp = (width * (1f - EDGE_SHARE)) / COVER_RATIO + ribbonRoom(width)

private fun ribbonRoom(width: Dp): Dp = (width * 0.09f).coerceIn(6.dp, 12.dp)

/**
 * Книга объёмом: обложка с тенью корешка, справа срез страниц - толщина по
 * числу страниц, прочитанные чуть темнее; ленточка-закладка свисает снизу
 * там, где ты в книге; сама книга стоит чуть неровно - у каждой свой наклон,
 * постоянный (от названия), чтобы полка не дрожала. На электронной бумаге -
 * плоская обложка в рамке: градиенты там - растр.
 */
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
) {
    if (eink) {
        CleanCover(app, book, progress, audio, downloading, eink = true, modifier = modifier)
        return
    }
    BoxWithConstraints(modifier) {
        val w = maxWidth
        val coverW = w * (1f - EDGE_SHARE)
        val coverH = coverW / COVER_RATIO
        val room = ribbonRoom(w)
        val seed = abs(book.id.hashCode())
        val angle = if (tilt) ((seed % 9) - 4) * 0.32f else 0f
        val lift = if (tilt) (((seed / 9) % 5) - 2) * 0.5f else 0f
        val share = if (progress.done) 1f else progress.share.coerceIn(0f, 1f)
        val reading = progress.started && !progress.done
        Box(
            Modifier
                .width(w)
                .height(coverH + room)
                .offset(y = lift.dp)
                .graphicsLayer {
                    rotationZ = angle
                    transformOrigin = TransformOrigin(0.5f, 0.95f)
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cw = coverW.toPx()
                val ch = coverH.toPx()
                val maxE = w.toPx() - cw - 1f
                // Толщина: 3 dp у тонкой, до всей ширины поля у кирпича в тысячу страниц.
                val e = ((3.2f + pages / 45f) * (w.value / 98f)).dp.toPx().coerceIn(3f, maxE)
                // Тень под книгой - мягкая, тремя слоями.
                for (i in 0..2) {
                    val g = (i + 1) * 1.6f
                    drawRoundRect(
                        Color.Black.copy(alpha = 0.10f - i * 0.025f),
                        topLeft = Offset(g * 0.6f, g),
                        size = Size(cw + e, ch),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
                // Срез страниц: трапеция - дальний край чуть ниже и короче.
                val k = e * 0.22f
                val block = Path().apply {
                    moveTo(cw - 1f, 1f)
                    lineTo(cw + e, k)
                    lineTo(cw + e, ch - k * 0.5f)
                    lineTo(cw - 1f, ch - 1f)
                    close()
                }
                drawPath(block, Brush.horizontalGradient(listOf(Color(0xFFF3ECDE), Color(0xFFCBBB9E)), startX = cw, endX = cw + e))
                // Кромки блока - верх и низ: на светлом фоне без них срез сливался.
                drawLine(Color(0xFF7D6A50).copy(alpha = 0.55f), Offset(cw - 1f, 1f), Offset(cw + e, k), strokeWidth = 1f)
                drawLine(Color(0xFF7D6A50).copy(alpha = 0.55f), Offset(cw - 1f, ch - 1f), Offset(cw + e, ch - k * 0.5f), strokeWidth = 1f)
                // Прочитанное - чуть темнее и теплее: страницы, которые уже листали.
                if (share > 0f) {
                    val rx = cw + e * share
                    val read = Path().apply {
                        moveTo(cw - 1f, 1f)
                        lineTo(rx, k * share)
                        lineTo(rx, ch - k * 0.5f * share)
                        lineTo(cw - 1f, ch - 1f)
                        close()
                    }
                    drawPath(read, Color(0xFFB08A50).copy(alpha = 0.22f))
                }
                // Листы - тонкими штрихами.
                val step = 1.4.dp.toPx()
                var x = cw + step
                var n = 0
                while (x < cw + e - 0.5f) {
                    val t = (x - cw) / e
                    drawLine(
                        Color.Black.copy(alpha = if (n % 3 == 0) 0.13f else 0.06f),
                        Offset(x, k * t + 1f),
                        Offset(x, ch - k * 0.5f * t - 1f),
                        strokeWidth = 0.7f,
                    )
                    x += step
                    n++
                }
                // Задняя крышка - тёмной кромкой.
                drawLine(Color(0xFF3B3129).copy(alpha = 0.75f), Offset(cw + e, k), Offset(cw + e, ch - k * 0.5f), strokeWidth = 1.2.dp.toPx())
                // Ленточка-закладка: там, где ты в книге, свисает снизу.
                if (reading) {
                    val rx = (cw + e * share).coerceIn(cw + 1.5.dp.toPx(), cw + e - 0.5f)
                    val rw = 3.4.dp.toPx()
                    val top = ch - 3.dp.toPx()
                    val bottom = ch + room.toPx() - 1.dp.toPx()
                    val ribbon = Path().apply {
                        moveTo(rx - rw / 2, top)
                        lineTo(rx + rw / 2, top)
                        lineTo(rx + rw / 2, bottom)
                        lineTo(rx, bottom - rw * 0.7f)
                        lineTo(rx - rw / 2, bottom)
                        close()
                    }
                    drawPath(ribbon, Color(0xFFB3362C))
                    drawLine(Color.White.copy(alpha = 0.25f), Offset(rx - rw * 0.2f, top), Offset(rx - rw * 0.2f, bottom - rw), strokeWidth = 0.8f)
                }
            }
            Box(
                Modifier
                    .width(coverW)
                    .height(coverH)
                    .clip(RoundedCornerShape(topStart = 1.5.dp, bottomStart = 1.5.dp, topEnd = 3.dp, bottomEnd = 3.dp)),
            ) {
                CoverTile(app, book, Modifier.fillMaxSize())
                // Корешок: тень сгиба и блик переплёта у левого края.
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(coverW * 0.075f)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Black.copy(alpha = 0.30f), Color.White.copy(alpha = 0.14f), Color.Black.copy(alpha = 0.10f), Color.Transparent),
                            )
                        ),
                )
                // Лёгкий глянец сверху слева.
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

/** Серия на полке без подписи (дерево): три книги веером и число - той же высоты, что книга. */
@Composable
internal fun StackBody(app: SlushalkaApp, books: List<Book>, eink: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val w = maxWidth
        val coverW = w * (1f - EDGE_SHARE)
        val coverH = coverW / COVER_RATIO
        Box(Modifier.width(w).height(coverH + ribbonRoom(w))) {
            val shift = w * 0.07f
            val bw = coverW - shift * 2
            val shown = books.take(3)
            shown.indices.reversed().forEach { i ->
                Box(
                    Modifier
                        .offset(x = shift * i, y = (coverH - bw / COVER_RATIO) - shift * i * 0.35f)
                        .width(bw)
                        .height(bw / COVER_RATIO)
                        .then(if (eink) Modifier.border(1.dp, Color.Black) else Modifier.drawBehind {
                            drawRoundRect(Color.Black.copy(alpha = 0.22f), topLeft = Offset(2f, 3f), size = size, cornerRadius = CornerRadius(4f))
                        })
                        .clip(RoundedCornerShape(2.dp)),
                ) { CoverTile(app, shown[i], Modifier.fillMaxSize()) }
            }
            Text(
                "${books.size}",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = ribbonRoom(w))
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF7A4A22))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * «Читаю» списком, как в стопке Б: обложка, название, автор и том, полоска,
 * «11% · сегодня» или «осталось 11 ч 20 мин» и круглая кнопка - продолжить
 * читать (книга) или слушать (пуск). Четыре книги, остальное - ссылкой.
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
    onContinue: (Book) -> Unit,
    onLong: (Book) -> Unit,
    onMoreNow: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Text(
            "ЧИТАЮ · $total",
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold),
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
        )
        books.forEach { b ->
            val p = progress(b)
            val st = app.state.stateOf(b.id)
            val reading = b.hasText && (!b.hasAudio || st.readAt > st.listenAt)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(onClick = { onCard(b) }, onLongClick = { onLong(b) })
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookBody(app, b, p, pages(b), audio = false, downloading = null, eink = eink, modifier = Modifier.width(54.dp), tilt = false)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        shownTitle(b.title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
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
                        !reading && b.hasAudio && b.totalMs > 0 ->
                            pct + " · осталось " + formatLeft((b.totalMs - st.absMs).coerceAtLeast(0), st.speed.takeIf { it > 0 } ?: 1f)
                        p.touchedAt > 0 -> pct + " · " + dayWord(p.touchedAt)
                        else -> pct
                    }
                    Text(line, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .border(BorderStroke(1.4.dp, c.primary), CircleShape)
                        .clickable { onContinue(b) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (reading) Glyphs.AutoStories else androidx.compose.material.icons.Icons.Filled.PlayArrow,
                        contentDescription = if (reading) "Читать дальше" else "Слушать дальше",
                        tint = c.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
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
 * Тёмное дерево: тёплый коричневый, волокна - тонкими неровными линиями,
 * каждая на своём месте (без случайности между кадрами).
 */
internal fun Modifier.woodBackground(): Modifier = drawBehind {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF3A2416), Color(0xFF2C1B10), Color(0xFF34200F))))
    var y = 0f
    var i = 0
    val h = size.height
    while (y < h) {
        val r = ((i * 7919) % 97) / 97f
        val a = 0.04f + 0.08f * r
        val c = if (i % 5 == 0) Color(0xFF8A5A34).copy(alpha = a * 0.8f) else Color.Black.copy(alpha = a)
        val wave = 3f + 6f * r
        val path = Path().apply {
            moveTo(0f, y)
            var x = 0f
            while (x < size.width) {
                val nx = x + 90f
                quadraticTo(x + 45f, y + if ((x / 90f).toInt() % 2 == 0) wave else -wave, nx, y)
                x = nx
            }
        }
        drawPath(path, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.8f + 1.6f * r))
        y += 5f + 9f * r
        i++
    }
}

/** Доска под рядом книг: верхняя грань светлее, передняя темнее, тень вниз. */
@Composable
internal fun Plank(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(PLANK_H)) {
        val top = 6.dp.toPx()
        val front = 12.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(Color(0xFFB07B4C), Color(0xFF8E5F3A)), startY = 0f, endY = top), size = Size(size.width, top))
        drawRect(
            Brush.verticalGradient(listOf(Color(0xFF74492C), Color(0xFF4A2C18)), startY = top, endY = top + front),
            topLeft = Offset(0f, top),
            size = Size(size.width, front),
        )
        // Волокна на передней грани.
        for (i in 0..3) {
            val y = top + front * (0.25f + i * 0.2f)
            drawLine(Color.Black.copy(alpha = 0.10f), Offset(0f, y), Offset(size.width, y + (i - 1.5f) * 2f), strokeWidth = 1f)
        }
        drawLine(Color(0xFFD8A06A).copy(alpha = 0.6f), Offset(0f, top), Offset(size.width, top), strokeWidth = 1.4f)
        drawRect(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent), startY = top + front, endY = size.height),
            topLeft = Offset(0f, top + front),
            size = Size(size.width, size.height - top - front),
        )
    }
}

private val PLANK_H = 30.dp

/**
 * Ряд книг на доске: книги стоят нижним краем обложки на верхней грани, их
 * ленточки свисают на переднюю. [content] - сам ряд (LazyRow или Row).
 */
@Composable
internal fun WoodRow(bookWidth: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val room = ribbonRoom(bookWidth)
    // Верх доски - на 6 dp выше низа обложек: книги стоят у переднего края.
    Box(modifier.fillMaxWidth().padding(bottom = 26.dp)) {
        Plank(Modifier.align(Alignment.BottomStart).offset(y = PLANK_H - 6.dp - room))
        content()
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

/** Подпись ряда на дереве: светлым по тёмному, как табличка на полке. */
@Composable
internal fun WoodLabel(title: String, more: String?, onMore: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp),
            color = WoodScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (more != null && onMore != null) {
            Text(
                more,
                style = MaterialTheme.typography.labelLarge,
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
        BookBody(app, book, progress, pages, audio, downloading, eink = false, modifier = Modifier.fillMaxWidth())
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
        val cols = ((maxWidth - 32.dp + gap) / (96.dp + gap)).toInt().coerceAtLeast(2)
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
                        WoodRow(tileW) {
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
