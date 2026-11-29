package ru.zf.slushalka.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.ask.Lens
import ru.zf.slushalka.ask.LensItem
import ru.zf.slushalka.ask.Razbor
import ru.zf.slushalka.ask.RazborChapter
import ru.zf.slushalka.ask.RazborEngine
import ru.zf.slushalka.ask.RazborIdea
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.text.BookText

/**
 * Заказ разбора у сервера: цена прикидкой, кнопка, а пока сервер считает -
 * кто заказал и когда. Сервер пишет статус в файл заказа, движок читает его
 * раз в минуту и, когда готово, сам перечитывает разбор и справочник.
 */
@Composable
fun RazborOrderPanel(app: SlushalkaApp, book: Book, text: BookText) {
    val orders by app.razbor.orders.collectAsState()
    val razbors by app.razbor.states.collectAsState()
    val order = orders[book.id]
    val again = razbors[book.id] != null
    // Разбор до v3: заказ ещё раз посчитает у сервера только новое - дешевле и ничего готового не теряет
    val add = razbors[book.id]?.isOld == true
    val coroutine = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Открыли - заказ с сервера: его могли положить с другого телефона или из
    // панели «Книги». Считается - движок следит сам, раз в минуту.
    LaunchedEffect(book.id) { app.razbor.checkOrder(book, text) }

    if (order?.waiting == true) {
        PaperCard {
            Text(
                (if (order.status == RazborEngine.QUEUED) "Заказан" else "Готовится") +
                    " - заказал ${order.who}, ${stamp(order.at)}. Сервер считает 5–10 минут; " +
                    "готовое появится в Слушалке само.",
                style = MaterialTheme.typography.bodyMedium,
            )
            PaperBusy(if (order.status == RazborEngine.QUEUED) "В очереди у сервера" else "Сервер читает книгу")
        }
        return
    }
    Text(
        if (add) {
            "Этот разбор сделан до 17.10. Сервер дочитает книгу и добавит новое: книгу за 30 и за 60 минут " +
                "(текстом), лучшие цитаты, что читать дальше и линзу по жанру. Готовое не пересчитывается."
        } else {
            "Сервер библиотеки прочтёт книгу целиком (${Settings.modelLabel(ru.zf.slushalka.ask.Models.OPUS_ID)}) " +
                "и положит в её папку разбор: о книге, книга за 15 минут - текстом и голосом, за 30 и за 60 " +
                "минут - текстом, идеи, цитаты, что читать дальше, линзы по жанру, «что было раньше» по главам - " +
                "и полный справочник: главы, герои, связи, хронология."
        },
        style = bookBody(),
    )
    if (order?.failed == true) {
        Spacer(Modifier.height(8.dp))
        PaperError("Прошлый заказ не вышел (${stamp(order.at)}): ${order.error.ifBlank { "сервер не сказал почему" }}")
    }
    Spacer(Modifier.height(12.dp))
    val usd = remember(text, add) { if (add) app.razbor.estimateAdd(text) else app.razbor.estimate(text) }
    PaperButton(
        when {
            busy -> "Кладу заказ…"
            add -> "Дополнить разбор · ≈ %.2f $".format(usd)
            again -> "Разобрать заново · ≈ %.2f $".format(usd)
            else -> "Разобрать книгу · ≈ %.2f $".format(usd)
        },
        icon = Glyphs.Lightbulb,
        primary = !again || add,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        busy = true
        error = null
        coroutine.launch {
            app.razbor.order(book, text).onFailure { error = it.message ?: "Не вышло заказать" }
            busy = false
        }
    }
    PaperNote("Займёт 5–10 минут, само появится в Слушалке.", Modifier.padding(top = 6.dp))
    error?.let { PaperError(it) }
}

@Composable
internal fun CardPage(r: Razbor) = Column {
    val c = r.card
    if (c.about.isNotBlank()) Text(c.about, style = bookBody())
    listOf("Жанр" to c.genre, "Для кого" to c.age, "Эпоха" to c.era, "Серия" to c.series)
        .filter { it.second.isNotBlank() }
        .forEach { (label, value) ->
            PaperLabel(label)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
    if (r.lenses.isNotEmpty()) {
        PaperLabel("Линзы")
        PaperNote(r.lenses.joinToString(" · ") { it.title })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IdeaCard(idea: RazborIdea, text: BookText, onGo: (Int, Boolean) -> Unit) {
    PaperCard {
        if (idea.title.isNotBlank()) Text(idea.title, style = MaterialTheme.typography.titleMedium)
        if (idea.idea.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(idea.idea, style = MaterialTheme.typography.bodyLarge)
        }
        if (idea.why.isNotBlank()) {
            PaperLabel("Почему неочевидно")
            Text(idea.why, style = MaterialTheme.typography.bodyMedium)
        }
        if (idea.question.isNotBlank()) {
            PaperLabel("Вопрос")
            Text(idea.question, style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic))
        }
        if (idea.links.isNotEmpty()) {
            PaperLabel("К месту")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                idea.links.forEach { ref ->
                    PaperChip("гл. ${ref.chapter}", selected = false, icon = Glyphs.AutoStories) {
                        onGo(ref.at(text), ref.quote.isNotBlank())
                    }
                }
            }
        }
    }
}

/**
 * Глава: что в ней, а по тапу - и что было до неё. Глава, где читатель, -
 * закрашена, с меткой «ты здесь» и «что было раньше» сразу: за ним сюда и
 * приходят, вернувшись к книге.
 */
@Composable
internal fun ChapterCard(ch: RazborChapter, here: Boolean, text: BookText, onGo: (Int, Boolean) -> Unit) {
    var expanded by remember(ch.chapter) { mutableStateOf(false) }
    PaperCard(onClick = { expanded = !expanded }, highlight = here) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Глава ${ch.chapter}" + if (ch.title.isNotBlank()) ". ${ch.title}" else "",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (here) {
                Text(
                    "ты здесь",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        if (ch.summary.isNotBlank()) {
            Text(
                ch.summary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (ch.before.isNotBlank() && (expanded || here)) {
            PaperLabel("Что было раньше")
            Text(
                ch.before,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            val at = text.chapters.getOrNull(ch.chapter - 1)?.start ?: ch.pos.coerceAtLeast(0)
            PaperButton("К главе", icon = Glyphs.AutoStories) { onGo(at, false) }
        }
    }
}

/** Запись линзы: заголовок с приговором, текст, строки, цитата и «К месту». */
@Composable
internal fun LensCard(item: LensItem, text: BookText, onGo: (Int, Boolean) -> Unit) {
    val ref = item.ref
    PaperCard {
        if (item.title.isNotBlank() || item.verdict.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (item.verdict.isNotBlank()) {
                    PaperChip(item.verdict, selected = true, warn = item.verdict.lowercase() == "выдумка") {}
                }
            }
        }
        if (item.text.isNotBlank()) {
            if (item.title.isNotBlank()) Spacer(Modifier.height(4.dp))
            Text(item.text, style = MaterialTheme.typography.bodyLarge)
        }
        item.lines.forEach { (label, value) ->
            PaperLabel(label)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
        if (ref != null) {
            if (ref.quote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                PaperQuote(ref.quote, maxLines = 3)
            }
            Row {
                Spacer(Modifier.weight(1f))
                MiniAction(Glyphs.AutoStories, "К месту · гл. ${ref.chapter}") { onGo(ref.at(text), ref.quote.isNotBlank()) }
            }
        }
    }
}

/**
 * Книга вне библиотеки из «Что читать дальше»: «Найти на Флибусте» кладёт в
 * корень сервера файл заказа `Найти - <автор> - <название>.txt` - тот же, что
 * понимает сортировщик (`booksorter\flibusta.py`): он найдёт книгу в каталоге,
 * скачает и разложит в библиотеку, итог придёт владельцу в Telegram.
 */
@Composable
internal fun WishCard(app: SlushalkaApp, author: String, title: String, why: String) {
    val wish = listOf(author, title).filter { it.isNotBlank() }.joinToString(" — ")
    val coroutine = rememberCoroutineScope()
    var state by remember(wish) { mutableStateOf<String?>(null) }
    var busy by remember(wish) { mutableStateOf(false) }
    PaperCard {
        Text(wish, style = MaterialTheme.typography.titleMedium)
        if (why.isNotBlank()) PaperNote(why, Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        when {
            state != null -> PaperNote(state!!)
            !app.settings.now().cloudReady -> PaperNote("Заказать можно, когда настроена домашняя библиотека")
            else -> PaperButton("Найти на Флибусте", icon = Glyphs.CloudDownload, enabled = !busy) {
                busy = true
                coroutine.launch {
                    val name = "Найти - " + wish.replace(Regex("[\\\\/:*?\"<>|—]+"), " ").replace(Regex("\\s+"), " ").trim().take(120) + ".txt"
                    state = app.cloud.putText(name, wish + "\n").fold(
                        { "Заказано: сервер найдёт и разложит книгу сам, итог придёт в Telegram" },
                        { "Не вышло положить заказ: ${it.message ?: "нет связи с облаком"}" },
                    )
                    busy = false
                }
            }
        }
    }
}

internal fun lensIcon(key: String) = when (key) {
    "evenings" -> Glyphs.Bedtime
    "practice" -> Glyphs.Tune
    "check" -> Glyphs.ManageSearch
    "forks" -> Glyphs.History
    "themes" -> Glyphs.AutoAwesome
    "discuss" -> Glyphs.Forum
    "finance" -> Glyphs.Timeline
    "myths" -> Glyphs.Psychology
    "world" -> Glyphs.TravelExplore
    "rulers" -> Glyphs.History
    "science" -> Glyphs.AutoAwesome
    "print" -> Glyphs.Brush
    "kids.questions" -> Glyphs.QuestionAnswer
    "kids.words" -> Glyphs.Translate
    Lens.SCARY -> Glyphs.ChildCare
    else -> Glyphs.Visibility
}


private fun stamp(ms: Long): String =
    if (ms <= 0) "—" else SimpleDateFormat("d.MM HH:mm", Locale("ru")).format(Date(ms))
