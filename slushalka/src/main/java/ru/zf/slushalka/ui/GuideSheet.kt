package ru.zf.slushalka.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.ask.GuideChapter
import ru.zf.slushalka.ask.GuideEntry
import ru.zf.slushalka.ask.GuideState
import ru.zf.slushalka.ask.Prompts
import ru.zf.slushalka.data.Settings

/**
 * Справочник по книге - вместе с разбором сервера (29.11.2026, владелец:
 * «справочник и разбор надо вместе делать одной кнопкой и объединить в
 * справочник»).
 *
 * Вкладки: о книге, пересказ за 15 / 30 / 60 минут (текстом и голосом),
 * главы, герои, места, словарь, хронология, идеи, цитаты, линзы по жанру и
 * что читать дальше - каких данных нет, той вкладки нет. Заказ один: книгу
 * домашней библиотеки сервер разбирает целиком, и справочник приходит вместе
 * с разбором; книгу только с телефона составляет свой пакет Claude.
 *
 * «Справочник» и разбор - всегда вместе (03.12.2026, владелец: «разбор должен
 * запускаться ровно тогда же, когда нажимаю "Справочник"»): книгу, которой
 * на сервере ещё нет, заказывает впрок - заказ уйдёт, как только телефон её
 * выгрузит ([ru.zf.slushalka.ask.RazborEngine.want]); у справочника без
 * разбора сверху кнопка «Добавить разбор». Своим пакетом телефон считает
 * только без облака.
 *
 * Статьи героев, мест и слов и хронология показывают только дочитанное
 * (текущая глава ещё не прочитана); тумблер «всё» снимает это руками. У
 * разбора барьера нет (08.10.2026, владелец: «он вообще не помогает»).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuideSheet(
    app: SlushalkaApp,
    /** Где читатель: по этому месту считается «текущая глава». */
    cutoffChar: Int,
    /** С чего начать поиск - имя героя из абзаца, например. */
    initialQuery: String = "",
    onAsk: (question: String) -> Unit,
    /** Перейти к началу главы (номер с единицы); null - перейти некуда (плеер). */
    onGoChapter: ((chapter: Int) -> Unit)? = null,
    /** К месту из разбора: знак и найден ли он по цитате; null - некуда. */
    onGo: ((charOffset: Int, exact: Boolean) -> Unit)? = null,
    /** С какой вкладки открыть: «short» - пересказ, «card» - о книге. */
    initialTab: String? = null,
    onClose: () -> Unit,
) {
    val book by app.state.current.collectAsState()
    val text by app.state.text.collectAsState()
    val prefs by app.state.prefs.collectAsState()
    val states by app.guide.states.collectAsState()
    val razbors by app.razbor.states.collectAsState()
    val orders by app.razbor.orders.collectAsState()
    val wanted by app.razbor.wanted.collectAsState()
    val coroutine = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf(initialQuery) }
    var tab by remember { mutableStateOf(initialTab ?: if (initialQuery.isNotBlank()) TAB_HEROES else "") }
    var showAll by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<GuideEntry?>(null) }
    var openChapter by remember { mutableStateOf<GuideChapter?>(null) }
    // Заказ разбора у сервера - страницей в том же листе, как статья.
    var ordering by remember { mutableStateOf(false) }
    /** О чём спрашивают и какого оно вида: 0 герой, 1 место, 2 слово, 3 глава. */
    var askFor by remember { mutableStateOf<Pair<GuideEntry, Int>?>(null) }
    // Придуманные моделью вопросы про статью - на время листа, чтобы второе
    // открытие той же статьи не стоило второго запроса.
    val suggestCache = remember { HashMap<String, List<String>>() }
    var minutes by remember { mutableStateOf(15) }

    val b = book
    val t = text
    val r = b?.let { razbors[it.id] }

    // При открытии: своё состояние с диска, чужой файл из папки книги, проверка
    // пакета - всё одним вызовом; разбор сервера - тоже.
    LaunchedEffect(b?.id, t) {
        val bk = b ?: return@LaunchedEffect
        app.guide.sync(bk, t).onFailure { e -> error = e.message }
        // Разбор, заказанный впрок, - книга уже на сервере? Тогда заказ уходит сейчас.
        app.razbor.placeWanted(listOf(bk))
        if (t != null) {
            app.razbor.sync(bk, t)
            app.razbor.checkOrder(bk, t)
        }
    }
    val st = b?.let { states[it.id] }
    // Справочник уже кто-то готовит (Марианна, Boox, сервер ночью) - видно до
    // кнопки заказа: второй пакет - вторая оплата.
    var claim by remember(b?.id) { mutableStateOf<ru.zf.slushalka.ask.GuideEngine.Claim?>(null) }
    LaunchedEffect(b?.id, st?.status) {
        claim = if (b != null && st == null) app.guide.claimOf(b) else null
    }

    // Пакет считается - проверяем раз в минуту, пока лист открыт.
    LaunchedEffect(st?.status, b?.id) {
        val bk = b ?: return@LaunchedEffect
        if (st?.status != GuideState.Status.PENDING) return@LaunchedEffect
        while (true) {
            delay(60_000)
            app.guide.refresh(bk, t).onFailure { error = it.message }
        }
    }

    // Дочитанные главы: текущая не в счёт.
    val readChapters = t?.chapterIndexAt(cutoffChar) ?: 0
    val upTo = if (showAll) Int.MAX_VALUE else readChapters
    val here = readChapters + 1

    val ready = st?.status == GuideState.Status.READY
    val guide = st?.guide?.takeIf { ready }
    val filled = guide != null || r != null
    // Статья, глава и вопрос открываются в том же листе, а не диалогом
    // поверх него: стрелка назад возвращает к списку на том же месте.
    val detailTitle = when {
        ordering -> if (r?.isOld == true) "Дополнить разбор" else if (r != null) "Разобрать заново" else "Справочник на сервере"
        askFor != null -> "Спросить про «${askFor!!.first.name}»"
        open != null -> open!!.name
        openChapter != null -> "Глава ${openChapter!!.chapter}" +
            (if (openChapter!!.title.isNotBlank()) ". ${openChapter!!.title}" else "")
        else -> null
    }
    fun back() {
        when {
            ordering -> ordering = false
            askFor != null -> askFor = null
            open != null -> open = null
            else -> openChapter = null
        }
    }

    PaperSheet(
        app = app,
        onClose = onClose,
        icon = if (detailTitle != null) null else Glyphs.MenuBook,
        title = detailTitle ?: "Справочник",
        subtitle = if (detailTitle != null) null
        else if (b != null && t != null) "${b.title} · глава $here из ${t.chapters.size}" else null,
        // Во весь рост - только когда есть что листать; предложение заказать
        // во весь экран смотрелось бы пустым.
        tall = filled,
        scroll = !filled,
        // Со страницы героя или места стрелка в шапке ведёт на шаг назад.
        onBack = if (detailTitle != null) { { back() } } else null,
    ) {
        if (b == null || t == null) {
            PaperBusy("Текст книги ещё разбирается…")
            return@PaperSheet
        }
        Spacer(Modifier.height(12.dp))

        // Книга домашней библиотеки: её разбирает сервер - справочник придёт
        // вместе с разбором, и это лучше своего пакета (сервер читает книгу
        // целиком и делает всё разом).
        val server = app.razbor.canOrder(b)
        if (ordering) {
            // Лист во весь рост не листается сам - панели нужна своя прокрутка; пустой листается целиком.
            if (filled) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { RazborOrderPanel(app, b, t) }
            else RazborOrderPanel(app, b, t)
            return@PaperSheet
        }

        // Статья, глава, вопрос - страницей в листе.
        val a = askFor
        val e = open
        val ch = openChapter
        if (guide != null && a != null) {
            AskPage(app, b, a.first, a.second, upTo, readChapters, suggestCache) { q ->
                askFor = null
                onAsk(Prompts.aboutEntry(a.first.name, a.first.aliases, q))
            }
            return@PaperSheet
        }
        if (guide != null && e != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                EntryPage(e, guide, upTo, showAll) { other -> open = other }
                Spacer(Modifier.height(16.dp))
                PaperButton("Спросить Claude", icon = Glyphs.QuestionAnswer, primary = true, modifier = Modifier.fillMaxWidth()) {
                    askFor = e to guide.kindOf(e)
                }
                Spacer(Modifier.height(8.dp))
            }
            return@PaperSheet
        }
        if (ch != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(ch.summary, style = bookBody())
                // Разбор сервера знает и то, что было до этой главы.
                r?.chapter(ch.chapter)?.before?.takeIf { it.isNotBlank() }?.let { before ->
                    PaperLabel("Что было раньше")
                    Text(before, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onGoChapter != null) {
                        PaperButton("К главе", icon = Glyphs.AutoStories, modifier = Modifier.weight(1f)) {
                            openChapter = null
                            onGoChapter(ch.chapter)
                        }
                    }
                    // Глава для вопроса притворяется статьёй: имя - номер и
                    // название, роль - содержание.
                    PaperButton("Спросить", icon = Glyphs.QuestionAnswer, primary = true, modifier = Modifier.weight(1f)) {
                        askFor = GuideEntry(
                            name = "Глава ${ch.chapter}" + (if (ch.title.isNotBlank()) " («${ch.title}»)" else ""),
                            aliases = emptyList(),
                            chapter = ch.chapter,
                            role = ch.summary,
                            notes = emptyList(),
                        ) to 3
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            return@PaperSheet
        }

        // ---------------------------------------------------- пусто: заказ
        if (!filled) {
            GuideOrder(app, b, t, st, server, prefs.cloudReady, wanted.containsKey(b.id), claim, busy, prefs.guideModel,
                orders[b.id]?.waiting == true,
                onBusy = { busy = it }, onError = { error = it }, onClaim = { claim = it })
            error?.let { PaperError(it) }
            return@PaperSheet
        }

        // Справочник есть, разбора нет (справочник считал телефон) - разбор
        // одной кнопкой: сервер положит его рядом, а справочник заменит своим, полным.
        if (r == null && guide != null) {
            val wait = orders[b.id]?.waiting == true
            when {
                wait -> PaperNote("Разбор готовится на сервере - появится здесь сам.", Modifier.padding(bottom = 8.dp))
                wanted.containsKey(b.id) && !server ->
                    PaperNote("Разбор закажется сам, как только книга доедет до домашней библиотеки.", Modifier.padding(bottom = 8.dp))
                server -> {
                    val usd = remember(t) { app.razbor.estimate(t) }
                    PaperButton(
                        if (busy) "Кладу заказ…" else "Добавить разбор · ≈ %.2f $".format(usd),
                        icon = Glyphs.Lightbulb,
                        primary = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        busy = true
                        error = null
                        coroutine.launch {
                            app.razbor.order(b, t).onFailure { error = it.message ?: "Не вышло заказать" }
                            busy = false
                        }
                    }
                    PaperNote(
                        "О книге, пересказы за 15, 30 и 60 минут, идеи, цитаты, что читать дальше. Сервер, 5–10 минут.",
                        Modifier.padding(top = 4.dp, bottom = 10.dp),
                    )
                }
            }
        }

        // ---------------------------------------------------- вкладки
        val lists = guide?.let { g -> listOf(g.characters, g.places, g.terms) }
        val visible = lists?.map { list -> list.mapNotNull { it.visibleAt(upTo) }.filter { it.matches(query) } }
        val chapters = guide?.chapters?.filter { it.chapter <= upTo && it.matches(query) }
        val events = guide?.events?.filter { it.chapter <= upTo && it.matches(query) }
        val tabs = buildList {
            if (r != null && r.card.about.isNotBlank()) add(Triple(TAB_CARD, "О книге", Glyphs.LibraryBooks))
            if (r != null && r.summaries.isNotEmpty()) add(Triple(TAB_SHORT, "Пересказ", Glyphs.Headphones))
            if (chapters != null || r?.chapters?.isNotEmpty() == true) add(Triple(TAB_CHAPTERS, "Главы", Glyphs.Toc))
            if (visible != null && events != null) {
                add(Triple(TAB_HEROES, "Герои · ${visible[0].size}", Icons.Default.Person))
                add(Triple(TAB_PLACES, "Места · ${visible[1].size}", Icons.Default.Place))
                add(Triple(TAB_WORDS, "Словарь · ${visible[2].size}", Glyphs.Translate))
                add(Triple(TAB_TIME, "Хронология", Glyphs.Timeline))
            }
            if (r != null) {
                if (r.ideas.isNotEmpty()) add(Triple(TAB_IDEAS, "Идеи", Glyphs.Lightbulb))
                if (r.quotes.isNotEmpty()) add(Triple(TAB_QUOTES, "Цитаты", Glyphs.FormatQuote))
                r.lenses.forEach { add(Triple(it.key, it.title, lensIcon(it.key))) }
                if (!r.next.isEmpty) add(Triple(TAB_NEXT, "Дальше", Glyphs.MenuBook))
            }
        }
        // Ничего ещё не дочитано - справочник пуст до первой главы: начинаем с «О книге».
        val current = tabs.firstOrNull { it.first == tab }?.first
            ?: tabs.firstOrNull { it.first == TAB_CHAPTERS && guide != null && readChapters > 0 }?.first
            ?: tabs.firstOrNull { it.first == TAB_CARD }?.first
            ?: tabs.first().first
        val guideTab = current in GUIDE_TABS && guide != null

        if (guideTab) {
            PaperField(
                value = query,
                onValue = { query = it },
                placeholder = "Имя, место, слово",
                maxLines = 1,
                leading = Icons.Default.Search,
            ) {
                PaperIconButton(
                    if (showAll) Glyphs.LockOpen else Icons.Default.Lock,
                    if (showAll) "Спрятать спойлеры" else "Показать всё",
                    active = showAll,
                ) { showAll = !showAll }
            }
            PaperNote(
                when {
                    showAll -> "Вся книга - со спойлерами. Замок - спрятать обратно."
                    readChapters == 0 -> "Первая глава ещё не дочитана - пока пусто."
                    else -> "Главы 1–$readChapters, без спойлеров."
                },
                Modifier.padding(start = 6.dp, top = 6.dp, bottom = 8.dp),
                color = if (showAll) MaterialTheme.colorScheme.tertiary else Color.Unspecified,
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEach { (key, label, icon) -> PaperChip(label, selected = current == key, icon = icon) { tab = key } }
        }
        Spacer(Modifier.height(10.dp))

        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        // Вкладка сменилась - с начала, а главы разбора - с той, где читатель.
        LaunchedEffect(current) {
            val at = if (current == TAB_CHAPTERS && guide == null && r != null) {
                r.chapters.indexOfFirst { it.chapter >= here }.coerceAtLeast(0)
            } else 0
            list.scrollToItem(at)
        }
        val go: (Int, Boolean) -> Unit = { at, exact -> onGo?.invoke(at, exact) ?: onGoChapter?.invoke(t.chapterIndexAt(at) + 1) }
        val finished = app.positions.get(b.id).finished || cutoffChar >= t.length * 0.97

        val empty = when (current) {
            TAB_CHAPTERS -> chapters?.isEmpty() ?: false
            TAB_HEROES -> visible?.get(0)?.isEmpty() == true
            TAB_PLACES -> visible?.get(1)?.isEmpty() == true
            TAB_WORDS -> visible?.get(2)?.isEmpty() == true
            TAB_TIME -> events?.isEmpty() == true
            else -> false
        }
        if (empty) {
            PaperNote(
                when {
                    current == TAB_TIME && guide?.events?.isEmpty() == true ->
                        "Этот справочник составлен до того, как в нём появилась хронология и связи героев. " +
                            "«Разобрать заново» внизу закажет его заново - с ними."
                    query.isNotBlank() -> "Ничего похожего в дочитанных главах."
                    readChapters == 0 -> "Откроется, когда дочитаешь первую главу."
                    else -> "В дочитанных главах здесь пока пусто."
                },
                Modifier.padding(vertical = 12.dp),
            )
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (current) {
                TAB_CARD -> item { if (r != null) CardPage(r) }
                TAB_SHORT -> if (r != null) retellTab(app, b, r, minutes) { minutes = it }
                TAB_CHAPTERS -> if (chapters != null) {
                    items(chapters) { c ->
                        PaperCard(onClick = { openChapter = c }, highlight = !finished && c.chapter == here) {
                            Text(
                                "Глава ${c.chapter}" + (if (c.title.isNotBlank()) ". ${c.title}" else ""),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(c.summary, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else if (r != null) {
                    items(r.chapters, key = { it.chapter }) { c -> ChapterCard(c, here = !finished && c.chapter == here, t, go) }
                }
                TAB_TIME -> items(events.orEmpty()) { ev ->
                    // Хронология: по главам, где о событии узнаёт читатель;
                    // «когда» - время книги, если она его называет.
                    PaperCard(onClick = onGoChapter?.let { goCh -> { goCh(ev.chapter) } }) {
                        Row {
                            Column(Modifier.width(70.dp)) {
                                Text("гл. ${ev.chapter}", style = MaterialTheme.typography.labelLarge)
                                if (ev.whenText.isNotBlank()) {
                                    Text(ev.whenText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(ev.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
                TAB_HEROES, TAB_PLACES, TAB_WORDS -> {
                    val k = GUIDE_TABS.indexOf(current) - 1
                    items(visible?.getOrNull(k).orEmpty()) { en ->
                        PaperCard(onClick = { open = en }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(en.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Text("гл. ${en.chapter}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (en.aliases.isNotEmpty()) PaperNote(en.aliases.joinToString(", "))
                            Text(en.role, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                TAB_IDEAS -> items(r?.ideas.orEmpty()) { idea -> IdeaCard(idea, t, go) }
                TAB_QUOTES -> items(r?.quotes.orEmpty()) { q ->
                    PaperCard {
                        PaperQuote(q.text, maxLines = 12)
                        if (q.why.isNotBlank()) PaperNote(q.why, Modifier.padding(top = 4.dp))
                        q.ref?.let { ref ->
                            Row {
                                Spacer(Modifier.weight(1f))
                                MiniAction(Glyphs.AutoStories, "К месту · гл. ${ref.chapter}") { go(ref.at(t), ref.quote.isNotBlank()) }
                            }
                        }
                    }
                }
                TAB_NEXT -> if (r != null) {
                    if (r.next.library.isNotEmpty()) item { PaperLabel("Уже есть в библиотеке") }
                    items(r.next.library) { (folder, why) ->
                        // Книга по имени папки - тем же путём, что ссылка из веба «Книг».
                        PaperCard(onClick = { onClose(); app.state.requestFolder(folder) }) {
                            Text(folder, style = MaterialTheme.typography.titleMedium)
                            if (why.isNotBlank()) PaperNote(why, Modifier.padding(top = 4.dp))
                        }
                    }
                    if (r.next.outside.isNotEmpty()) item { PaperLabel("Найти и скачать") }
                    items(r.next.outside) { (author, title, why) -> WishCard(app, author, title, why) }
                }
                else -> r?.lenses?.firstOrNull { it.key == current }?.let { lens ->
                    if (lens.items.isEmpty()) item { PaperNote("Здесь пока пусто.", Modifier.padding(vertical = 12.dp)) }
                    items(lens.items) { item -> LensCard(item, t, go) }
                }
            }
        }

        // Откуда справочник и одна кнопка «заново»: сервер - разбором (справочник
        // придёт с ним), книга с телефона - своим пакетом.
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull(
                    if (r != null) "сервер" else null,
                    (r?.model ?: st?.model)?.takeIf { it.isNotBlank() }?.let { Settings.modelLabel(it) },
                    (r?.created ?: st?.createdAt)?.takeIf { it > 0 }?.let { stamp(it) },
                    ((r?.usd ?: 0.0) + (st?.costUsd ?: 0.0)).takeIf { it > 0 }?.let { "%.2f $".format(it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            when {
                server && r != null -> MiniAction(Icons.Default.Refresh, if (r.isOld) "Дополнить" else "Разобрать заново") { ordering = true }
                guide != null -> MiniAction(Icons.Default.Refresh, "Пересобрать") { app.guide.forget(b) }
            }
        }
        error?.let { PaperError(it) }
    }
}

/**
 * Пересказ «за 15 / 30 / 60 минут»: длина переключателем, «Слушать» - голосом
 * сервера (мини-плеер, шторка), текст абзацами; абзац, который сейчас звучит,
 * подсвечен.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.retellTab(
    app: SlushalkaApp,
    book: ru.zf.slushalka.library.Book,
    r: ru.zf.slushalka.ask.Razbor,
    minutes: Int,
    onMinutes: (Int) -> Unit,
) {
    val sums = r.summaries
    val (len, body) = sums.firstOrNull { it.first == minutes } ?: sums.first()
    val paragraphs = body.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    item {
        val speech by app.readAloud.state.collectAsState()
        val on = speech.active && speech.bookId == book.id && speech.retell == len
        Column {
            if (sums.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sums.forEach { (m, _) -> PaperChip("$m минут", selected = m == len) { onMinutes(m) } }
                }
                Spacer(Modifier.height(8.dp))
            }
            PaperButton(
                when {
                    on && speech.speaking -> "Пауза"
                    on -> "Продолжить"
                    else -> "Слушать за $len минут"
                },
                icon = if (on && speech.speaking) Glyphs.StopCircle else Glyphs.Headphones,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            ) { app.retelling.play(book, len) }
            PaperNote(
                if (app.readAloud.server.available()) "Читает голос сервера; управлять - мини-плеером на полке и шторкой."
                else "Читает голос телефона; управлять - мини-плеером на полке и шторкой.",
                Modifier.padding(top = 4.dp),
            )
        }
    }
    // Где в пересказе голос: его знаки - в тексте из этих же абзацев через перевод строки.
    val starts = paragraphs.runningFold(0) { acc, p -> acc + p.length + 1 }
    items(paragraphs.indices.toList()) { i ->
        val speech by app.readAloud.state.collectAsState()
        val on = speech.active && speech.bookId == book.id && speech.retell == len &&
            speech.charOffset >= starts[i] && speech.charOffset < starts[i + 1]
        Text(
            paragraphs[i],
            style = bookBody(),
            modifier = if (on) Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                .padding(6.dp)
            else Modifier,
        )
    }
}

/**
 * Справочника ещё нет - заказать. Книга домашней библиотеки - одной кнопкой
 * на сервер (справочник придёт вместе с разбором). Книга только с телефона -
 * тоже на сервер, впрок: телефон её выгрузит, и заказ уйдёт сам ([cloud]).
 * Без облака - своим пакетом Claude; пакет уже считается - его статус.
 */
@Composable
private fun ColumnScope.GuideOrder(
    app: SlushalkaApp,
    b: ru.zf.slushalka.library.Book,
    t: ru.zf.slushalka.text.BookText,
    st: GuideState?,
    server: Boolean,
    /** Облако настроено: книгу можно отдать серверу, даже если её там ещё нет. */
    cloud: Boolean,
    /** Разбор уже заказан впрок - ждёт, когда книга доедет до сервера. */
    wanted: Boolean,
    claim: ru.zf.slushalka.ask.GuideEngine.Claim?,
    busy: Boolean,
    model: String,
    serverWaiting: Boolean,
    onBusy: (Boolean) -> Unit,
    onError: (String?) -> Unit,
    onClaim: (ru.zf.slushalka.ask.GuideEngine.Claim?) -> Unit,
) {
    val coroutine = rememberCoroutineScope()
    when (st?.status) {
        GuideState.Status.PENDING -> {
            Text("Готовится…", style = MaterialTheme.typography.titleMedium)
            PaperNote("Заказан ${stamp(st.createdAt)}, проверено ${stamp(st.checkedAt)}. Обычно час; лист проверяет сам, пока открыт.")
            PaperBusy(if (busy) "Проверяю…" else "Жду пакет")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PaperButton("Проверить сейчас", icon = Icons.Default.Refresh, enabled = !busy, modifier = Modifier.weight(1f)) {
                    onBusy(true)
                    coroutine.launch {
                        app.guide.refresh(b, t).onFailure { onError(it.message) }
                        onBusy(false)
                    }
                }
                PaperButton("Забыть заказ", icon = Icons.Default.Delete, modifier = Modifier.weight(1f)) { app.guide.forget(b) }
            }
            return
        }
        GuideState.Status.FAILED -> {
            Text("Прошлый заказ не вышел", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            PaperCard {
                Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                    Text(st.error.ifBlank { "Причина неизвестна" }, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (!server) {
                PaperButton("Заказать заново", icon = Icons.Default.Refresh, primary = true) { app.guide.forget(b) }
                return
            }
        }
        else -> Unit
    }
    // Лист без справочника листается целиком (scroll): своей прокрутки и веса здесь не надо -
    // во вложенной прокрутке вес схлопывает колонку в ноль.
    Column {
        if (server) {
            // Одна кнопка: сервер прочтёт книгу целиком и положит и справочник, и разбор.
            RazborOrderPanel(app, b, t)
            return@Column
        }
        val est = remember(t, model) { app.guide.estimate(t, model) }
        if (cloud && st == null) {
            // Книги ещё нет на сервере (только что скачана на телефон): заказ -
            // впрок, сервер всё равно сделает лучше - и справочник, и разбор разом.
            val usd = remember(t) { app.razbor.estimate(t) }
            if (wanted) {
                PaperCard {
                    Text(
                        "Заказано. Телефон выгружает книгу в домашнюю библиотеку (по Wi-Fi) - как только сервер её " +
                            "примет, разбор со справочником закажется сам и через 5–10 минут появится здесь.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    PaperBusy("Жду книгу на сервере")
                }
                Spacer(Modifier.height(10.dp))
                PaperButton(
                    "Не ждать: только справочник телефоном · ≈ %.2f $".format(est.usd),
                    icon = Glyphs.AutoAwesome,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    app.razbor.unwant(b)
                    onBusy(true)
                    onError(null)
                    coroutine.launch {
                        app.guide.start(b, t, force = true).onFailure { e -> onError(e.message ?: "Не вышло заказать") }
                        onBusy(false)
                    }
                }
                return@Column
            }
            Text(
                "Справочник и разбор составит сервер домашней библиотеки: прочтёт книгу целиком и положит " +
                    "справочник (главы, герои, места, словарь, хронология) и разбор (о книге, пересказы за 15, 30 " +
                    "и 60 минут, идеи, цитаты, что читать дальше).",
                style = bookBody(),
            )
            Spacer(Modifier.height(10.dp))
            PaperNote(
                "Книги в домашней библиотеке ещё нет: телефон сам выгрузит её туда, и заказ уйдёт, как только " +
                    "сервер её примет. Обычно это минуты.",
            )
            Spacer(Modifier.height(16.dp))
            PaperButton(
                if (busy) "Заказываю…" else "Справочник и разбор · ≈ %.2f $".format(usd),
                icon = Glyphs.Lightbulb,
                primary = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                onBusy(true)
                onError(null)
                coroutine.launch {
                    app.razbor.want(b).onFailure { onError(it.message ?: "Не вышло заказать") }
                    onBusy(false)
                }
            }
            return@Column
        }
        Text(
            "Справочника по этой книге ещё нет. ${Settings.modelLabel(model)} прочтёт её " +
                "целиком - ${est.pages} стр." + (if (est.parts > 1) " в ${est.parts} частях" else "") +
                " - и составит краткое содержание каждой главы и статьи о героях, местах и словах, " +
                "каждую с привязкой к главе. Ты увидишь только то, что уже дочитал.",
            style = bookBody(),
        )
        Spacer(Modifier.height(10.dp))
        PaperNote(
            "Книги нет в домашней библиотеке, поэтому считает телефон - пакетным запросом: вдвое дешевле, " +
                "готово обычно в течение часа. Приложение можно закрыть - справочник заберётся при следующем " +
                "открытии книги.",
        )
        Spacer(Modifier.height(16.dp))
        if (claim != null) {
            PaperCard {
                Text(
                    "Справочник уже готовит ${claim.by}" +
                        (if (claim.device.isNotBlank() && claim.device != claim.by) " (${claim.device})" else "") +
                        ", заказан ${stamp(claim.at)}. Он придёт сам.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        PaperButton(
            when {
                busy -> "Отправляю книгу…"
                claim != null -> "Заказать всё равно · ≈ %.2f $".format(est.usd)
                else -> "Составить справочник · ≈ %.2f $".format(est.usd)
            },
            icon = Glyphs.AutoAwesome,
            primary = claim == null,
            enabled = !busy && !serverWaiting,
            modifier = Modifier.fillMaxWidth(),
        ) {
            onBusy(true)
            onError(null)
            coroutine.launch {
                app.guide.start(b, t, force = claim != null).onFailure { e ->
                    if (e is ru.zf.slushalka.ask.GuideEngine.ClaimedException) onClaim(e.claim)
                    else onError(e.message ?: "Не вышло заказать")
                }
                onBusy(false)
            }
        }
    }
}

private const val TAB_CARD = "card"
private const val TAB_SHORT = "short"
private const val TAB_CHAPTERS = "chapters"
private const val TAB_HEROES = "heroes"
private const val TAB_PLACES = "places"
private const val TAB_WORDS = "words"
private const val TAB_TIME = "time"
private const val TAB_IDEAS = "ideas"
private const val TAB_QUOTES = "quotes"
private const val TAB_NEXT = "next"

/** Вкладки справочника, у которых поиск и барьер спойлеров. Порядок важен: герои, места, слова - по индексу. */
private val GUIDE_TABS = listOf(TAB_CHAPTERS, TAB_HEROES, TAB_PLACES, TAB_WORDS, TAB_TIME)

/** Статья справочника: имена, роль книжным шрифтом, связи, записи по главам. */
@Composable
private fun EntryPage(e: GuideEntry, guide: ru.zf.slushalka.ask.Guide, upTo: Int, showAll: Boolean, onOpen: (GuideEntry) -> Unit) {
    val visibleNotes = e.notes.filter { it.chapter <= upTo }
    val visibleLinks = e.links.filter { it.chapter <= upTo }
    if (e.aliases.isNotEmpty()) {
        PaperNote(e.aliases.joinToString(", "))
        Spacer(Modifier.height(8.dp))
    }
    Text(e.role, style = bookBody())
    if (visibleLinks.isNotEmpty()) {
        // Связи - как в семейном древе на форзаце: кто кому кем приходится.
        // Тап по имени - статья того героя.
        PaperLabel("Связи")
        visibleLinks.forEach { l ->
            val other = guide.characters.firstOrNull { c ->
                c.names.any { it.equals(l.to, ignoreCase = true) }
            }?.visibleAt(upTo)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = other != null) { other?.let(onOpen) }
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(l.kind, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
                Text(
                    l.to,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (other != null) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
                if (other != null) Icon(Glyphs.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    visibleNotes.forEach { n ->
        PaperLabel("Глава ${n.chapter}")
        Text(n.text, style = MaterialTheme.typography.bodyLarge)
    }
    if (!showAll) {
        // Одна и та же строка у всех статей: сказать «дальше о нём ещё три
        // записи» - значит выдать, что герой ещё сыграет.
        PaperNote("Записи о следующих главах откроются по мере чтения.", Modifier.padding(top = 14.dp))
    }
}

/**
 * Что именно спросить про статью: свой вопрос сверху, ниже - три вопроса,
 * которые модель придумала по этой статье (урезанной до дочитанных глав);
 * пока думает или не вышло - готовые по виду статьи.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.AskPage(
    app: SlushalkaApp,
    b: ru.zf.slushalka.library.Book,
    e: GuideEntry,
    kind: Int,
    upTo: Int,
    readChapters: Int,
    suggestCache: HashMap<String, List<String>>,
    go: (String) -> Unit,
) {
    var own by remember(e) { mutableStateOf("") }
    val key = "${e.name}|$upTo"
    var suggested by remember(e, upTo) { mutableStateOf(suggestCache[key]) }
    var thinking by remember(e, upTo) { mutableStateOf(false) }
    LaunchedEffect(e, upTo) {
        if (suggested != null) return@LaunchedEffect
        thinking = true
        app.ask.suggest(b, e.visibleAt(upTo) ?: e, kind, readChapters)
            .onSuccess { list -> if (list.isNotEmpty()) { suggestCache[key] = list; suggested = list } }
        thinking = false
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        PaperField(value = own, onValue = { own = it }, placeholder = "Свой вопрос", maxLines = 4) {
            val can = own.isNotBlank()
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (can) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(enabled = can) { go(own) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Спросить",
                    tint = if (can) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        val list = suggested
        when {
            list != null -> {
                PaperLabel("Или один из этих")
                list.forEach { q ->
                    PaperCard(onClick = { go(q) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(q, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Icon(Glyphs.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            thinking -> PaperBusy("Придумываю вопросы по статье…")
            else -> {
                PaperLabel("Готовые")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Prompts.guidePresets(kind).forEach { q -> PaperChip(q, selected = false) { go(q) } }
                }
            }
        }
        PaperNote("Вопрос уйдёт с текстом книги до этого места, без спойлеров.", Modifier.padding(top = 10.dp))
    }
}

private fun stamp(ms: Long): String =
    if (ms <= 0) "—" else SimpleDateFormat("d.MM HH:mm", Locale("ru")).format(Date(ms))
