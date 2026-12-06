package ru.zf.slushalka.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.library.Book

/*
 * Куски полки (29.11.2026, ревизия «полка мне не очень нравится»): чистая
 * обложка (П4), «Читаю сейчас» крупно и рядом (П1), серия стопкой (П9),
 * полка страницами на электронной бумаге (П8), быстрое меню по долгому
 * нажатию (Л1), тонкая строка о связи с библиотекой (П6).
 */

/** Пропорция плитки - книжная, 2:3: на полке стоят книги, а не альбомы. */
internal const val COVER_RATIO = 2f / 3f

/** Что стоит на полке: книга или серия стопкой. */
internal sealed interface ShelfCell {
    val key: String

    class One(val book: Book) : ShelfCell {
        override val key get() = book.id
    }

    class Stack(val name: String, val books: List<Book>) : ShelfCell {
        override val key get() = "s:" + name
    }

    class Head(val title: String, val note: String) : ShelfCell {
        override val key get() = "h:" + title
    }

    /** Вещь на деревянной полке между книгами (ваза, очки, лего) - только для вида. */
    class Thing(val kind: Decor, val seed: Int, val id: String) : ShelfCell {
        override val key get() = "t:" + id
    }
}

/**
 * Обложка без ряби (П4): тонкая полоска пройденного, наушники у книги со
 * звуком, кружок доли - пока качается. Остальное (скачана ли, есть ли разбор,
 * текст) - в карточке: значок «текст» стоял на 231 книге из 243 и ничего не
 * различал. На электронной бумаге - без тени, чёрной рамкой.
 */
@Composable
internal fun CleanCover(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    audio: Boolean,
    downloading: Float?,
    eink: Boolean,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .aspectRatio(COVER_RATIO)
            .then(if (eink) Modifier.border(1.dp, MaterialTheme.colorScheme.onSurface, shape) else Modifier.shadow(4.dp, shape))
            .clip(shape),
    ) {
        CoverTile(app, book, Modifier.fillMaxSize())
        if (progress.started || progress.done) {
            ProgressStrip(if (progress.done) 1f else progress.share, Modifier.align(Alignment.BottomStart), 4.dp)
        }
        if (audio) {
            Icon(
                Glyphs.Headphones,
                contentDescription = "Есть звук",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 5.dp, bottom = 9.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = if (eink) 0.85f else 0.5f))
                    .padding(3.dp)
                    .size(12.dp),
            )
        }
        if (downloading != null) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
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

/** Книга плиткой: обложка и подпись в две строки - название и автор (П4). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfTile(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    audio: Boolean,
    downloading: Float?,
    eink: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Страниц в книге - толщина среза (29.11.2026). */
    pages: Int = 220,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        BookBody(app, book, progress, pages, audio, downloading, eink, Modifier.fillMaxWidth())
        Spacer(Modifier.height(4.dp))
        Text(
            shownTitle(book.title),
            style = MaterialTheme.typography.titleSmall,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            book.author.ifBlank { " " },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Книга строкой (вид «списком» и стопка Б на электронной бумаге): маленькая
 * обложка, название, автор и строка состояния - процент и когда трогали.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfRow(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    audio: Boolean,
    downloading: Float?,
    eink: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CleanCover(app, book, progress, audio, downloading, eink, Modifier.width(44.dp), corner = 5.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(shownTitle(book.title), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (book.author.isNotBlank()) {
                Text(
                    book.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val line = rowLine(book, progress)
            if (line.isNotBlank()) {
                Text(
                    line,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (progress.started) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        trailing?.invoke()
    }
}

/** «11% · вчера», «прочитано», «12 ч» - строка под книгой в списке. */
internal fun rowLine(book: Book, progress: Progress): String = when {
    progress.done -> if (book.hasAudio) "дослушано" else "прочитано"
    progress.started -> "${(progress.share * 100).toInt().coerceAtLeast(1)}%" +
        (progress.touchedAt.takeIf { it > 0 }?.let { " · " + dayWord(it) } ?: "")
    book.hasAudio && book.totalMs > 0 -> formatSpan(book.totalMs)
    else -> ""
}

/** «сегодня», «вчера», «3 дня назад» - когда трогали книгу. */
internal fun dayWord(at: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    return when (java.time.temporal.ChronoUnit.DAYS.between(day, today)) {
        0L -> "сегодня"
        1L -> "вчера"
        else -> formatAgo(at)
    }
}

/**
 * Серия стопкой (П9): три верхние обложки веером и число книг; тап - вся
 * серия по номерам. Раньше сетка резалась заголовками серий на обрывки по
 * одной-две обложки.
 */
@Composable
internal fun StackTile(app: SlushalkaApp, name: String, books: List<Book>, eink: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(COVER_RATIO)) {
            val shift = maxWidth * 0.08f
            val w = maxWidth - shift * 2
            val shown = books.take(3)
            shown.indices.reversed().forEach { i ->
                val b = shown[i]
                Box(
                    Modifier
                        .offset(x = shift * i, y = shift * (2 - i) * 0.5f)
                        .width(w)
                        .aspectRatio(COVER_RATIO)
                        .then(
                            if (eink) Modifier.border(1.dp, c.onSurface, RoundedCornerShape(6.dp))
                            else Modifier.shadow(3.dp, RoundedCornerShape(6.dp))
                        )
                        .clip(RoundedCornerShape(6.dp)),
                ) { CoverTile(app, b, Modifier.fillMaxSize()) }
            }
            Text(
                "${books.size}",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = if (eink) Color.White else c.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (eink) Color.Black else c.primary)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(name, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            booksCount(books.size),
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

internal fun booksCount(n: Int): String {
    val tail = n % 100
    val one = n % 10
    val word = when {
        tail in 11..14 -> "книг"
        one == 1 -> "книга"
        one in 2..4 -> "книги"
        else -> "книг"
    }
    return "$n $word"
}

/** Подпись ряда витрины: название, справа - ссылка «все N». */
@Composable
internal fun ShelfLabel(title: String, more: String? = null, onMore: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (more != null && onMore != null) {
            Text(
                more,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onMore).padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Последняя книга крупно (П1): обложка, когда трогали, название, автор,
 * полоска, где ты, и две кнопки - читать и слушать. Слушать есть у любой
 * книги с текстом: без записи читает голос сервера (З1).
 */
@Composable
internal fun HeroCard(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    eink: Boolean,
    canListen: Boolean,
    canRead: Boolean,
    onCard: () -> Unit,
    onRead: () -> Unit,
    onListen: () -> Unit,
    onRemind: (() -> Unit)?,
) {
    val st = app.state.stateOf(book.id)
    val reading = canRead && (!book.hasAudio || st.readAt > st.listenAt)
    val c = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.surfaceContainerLowest,
        border = BorderStroke(if (eink) 1.dp else 0.6.dp, if (eink) c.onSurface else c.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.clickable(onClick = onCard).padding(14.dp), verticalAlignment = Alignment.Top) {
            CleanCover(app, book, progress, audio = false, downloading = null, eink = eink, modifier = Modifier.width(92.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                val at = maxOf(st.readAt, st.listenAt)
                val after = progress.after?.takeIf { !progress.started }
                if (after != null) {
                    // Следующая книга серии после дочитанной (06.12.2026).
                    Text(
                        "следующая в серии · после «${shownTitle(after)}»",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (at > 0) {
                    Text(
                        (if (reading) "читал " else "слушал ") + dayWord(at),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant,
                    )
                }
                Text(shownTitle(book.title), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotBlank()) {
                    Text(book.author, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { progress.share }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(heroLine(book, progress, reading, st), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val pad = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    if (canRead) {
                        val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                            Icon(Glyphs.AutoStories, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Читать")
                        }
                        if (reading) Button(onClick = onRead, contentPadding = pad, content = content)
                        else OutlinedButton(onClick = onRead, contentPadding = pad, content = content)
                    }
                    if (canListen) {
                        val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                            Icon(Glyphs.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Слушать")
                        }
                        if (!reading) Button(onClick = onListen, contentPadding = pad, content = content)
                        else OutlinedButton(onClick = onListen, contentPadding = pad, content = content)
                    }
                    if (onRemind != null && !eink) {
                        IconButton(onClick = onRemind) {
                            Icon(Glyphs.History, contentDescription = "Напомнить, на чём остановился", tint = c.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

private fun heroLine(book: Book, progress: Progress, reading: Boolean, st: ru.zf.slushalka.data.BookState): String {
    val pct = "${(progress.share * 100).toInt()}%"
    return when {
        reading && st.readChar >= 0 -> pct + " · " + ru.zf.slushalka.data.PageCounts.label(book.id, st.readChar, st.textChars)
        book.hasAudio && book.totalMs > 0 ->
            pct + " · осталось " + formatLeft((book.totalMs - st.absMs).coerceAtLeast(0), st.speed.takeIf { it > 0 } ?: 1f)
        else -> pct
    }
}

/**
 * Начатая книга в ряду «Читаю сейчас»: обложка с полоской и сколько осталось.
 * Тап - продолжить тем, чем занимался последним; долгое - быстрое меню.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NowMini(
    app: SlushalkaApp,
    book: Book,
    progress: Progress,
    audio: Boolean,
    eink: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    width: Dp,
) {
    Column(
        Modifier
            .width(width)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        CleanCover(app, book, progress, audio, null, eink, Modifier.fillMaxWidth())
        Spacer(Modifier.height(5.dp))
        Text(shownTitle(book.title), style = MaterialTheme.typography.labelMedium, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            "${(progress.share * 100).toInt().coerceAtLeast(1)}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * Связь с библиотекой - одной тонкой строкой под шапкой (П6), а не красным
 * абзацем посреди полки: полка работает и по вчерашнему оглавлению.
 * Подробности и «Подключить домашнюю библиотеку» - по нажатию.
 */
@Composable
internal fun ServerLine(text: String, trouble: Boolean, loading: Boolean, onRetry: (() -> Unit)?, onDetails: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onDetails)
                .background(if (trouble) c.errorContainer.copy(alpha = 0.35f) else c.surfaceContainerLow)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (trouble) Glyphs.Cloud else Glyphs.CloudDownload,
                contentDescription = null,
                tint = if (trouble) c.error else c.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            )
            if (onRetry != null) TextButton(onClick = onRetry) { Text("Повторить") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
    }
}

/** Действие быстрого меню. */
internal class Quick(val icon: ImageVector, val label: String, val run: () -> Unit)

/**
 * Быстрое меню по долгому нажатию на книгу (Л1): читать, слушать, отложить,
 * прочитано, скачать, о книге. Раньше долгое нажатие делало то же, что тап.
 */
@Composable
internal fun QuickSheet(app: SlushalkaApp, book: Book, actions: List<Quick>, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(vertical = 14.dp)) {
                Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    CoverTile(app, book, Modifier.width(36.dp).aspectRatio(COVER_RATIO).clip(RoundedCornerShape(4.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(shownTitle(book.title), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (book.author.isNotBlank()) {
                            Text(book.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                actions.forEach { a ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onClose(); a.run() }
                            .padding(horizontal = 18.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(a.icon, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(a.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/**
 * Полка страницами для электронной бумаги (П8): ни прокрутки, ни шлейфа -
 * столько рядов, сколько влезает, и «‹ стр. 1 из 8 ›» внизу; листается
 * кнопками и смахиванием, как в KOReader и на Kobo. Заголовок группы - свой
 * ряд во всю ширину.
 */
@Composable
internal fun PagedShelf(
    cells: List<ShelfCell>,
    columns: Int,
    /** Высота ряда книг (плитка с подписью или строка списка). */
    rowHeight: Dp,
    resetKey: Any,
    modifier: Modifier = Modifier,
    cell: @Composable (ShelfCell, Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val headH = 40.dp
        val pagerH = 48.dp
        val avail = maxHeight - pagerH
        // Ряды: заголовок - один ряд, книги - по [columns] в ряд.
        val rows = remember(cells, columns) {
            val out = ArrayList<List<ShelfCell>>()
            var cur = ArrayList<ShelfCell>()
            cells.forEach { c ->
                if (c is ShelfCell.Head) {
                    if (cur.isNotEmpty()) { out.add(cur); cur = ArrayList() }
                    out.add(listOf(c))
                } else {
                    cur.add(c)
                    if (cur.size == columns) { out.add(cur); cur = ArrayList() }
                }
            }
            if (cur.isNotEmpty()) out.add(cur)
            out
        }
        val pages = remember(rows, avail) {
            val out = ArrayList<List<List<ShelfCell>>>()
            var cur = ArrayList<List<ShelfCell>>()
            var used = 0.dp
            rows.forEach { r ->
                val h = if (r.singleOrNull() is ShelfCell.Head) headH else rowHeight
                if (cur.isNotEmpty() && used + h > avail) { out.add(cur); cur = ArrayList(); used = 0.dp }
                // Заголовок последним на странице - без своих книг: переносим.
                cur.add(r)
                used += h
            }
            if (cur.isNotEmpty()) out.add(cur)
            out.ifEmpty { listOf(emptyList()) }
        }
        var page by remember(resetKey) { mutableIntStateOf(0) }
        LaunchedEffect(pages.size) { if (page > pages.lastIndex) page = pages.lastIndex }
        val density = LocalDensity.current
        Column(
            Modifier.fillMaxSize().pointerInput(pages.size) {
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragEnd = {
                        val step = with(density) { 60.dp.toPx() }
                        if (dx < -step && page < pages.lastIndex) page++
                        if (dx > step && page > 0) page--
                    },
                ) { _, d -> dx += d }
            },
        ) {
            Column(Modifier.weight(1f)) {
                pages[page.coerceIn(0, pages.lastIndex)].forEach { r ->
                    val head = r.singleOrNull() as? ShelfCell.Head
                    if (head != null) {
                        Row(Modifier.fillMaxWidth().height(headH), verticalAlignment = Alignment.Bottom) {
                            Text(head.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(bottom = 6.dp))
                            Text(head.note, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(bottom = 8.dp))
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().height(rowHeight), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            r.forEach { c -> cell(c, Modifier.weight(1f)) }
                            repeat(columns - r.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (pages.size > 1) {
                Row(Modifier.fillMaxWidth().height(pagerH), verticalAlignment = Alignment.CenterVertically) {
                    PagerKey("‹", "Предыдущая страница", enabled = page > 0) { page-- }
                    Text(
                        "стр. ${page + 1} из ${pages.size}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    PagerKey("›", "Следующая страница", enabled = page < pages.lastIndex) { page++ }
                }
            }
        }
    }
}

@Composable
private fun PagerKey(text: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(width = 72.dp, height = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, if (enabled) c.onSurface else c.outlineVariant, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) c.onSurface else c.outlineVariant,
            modifier = Modifier.semantics { contentDescription = description },
        )
    }
}
