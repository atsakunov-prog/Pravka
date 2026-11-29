package ru.zf.slushalka.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.data.Bookmark

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    app: SlushalkaApp,
    onBack: () -> Unit,
    onAsk: (charOffset: Int?, question: String?) -> Unit,
    onRead: () -> Unit,
    onSettings: () -> Unit,
    /** Разговор о книге; место считает сам лист по позиции. */
    onTalk: () -> Unit,
) {
    val state = app.state
    val book by state.current.collectAsState()
    val play by app.player.state.collectAsState()
    val prefs by state.prefs.collectAsState()
    val busy by state.busy.collectAsState()
    val recapOffer by state.recapOffer.collectAsState()
    val alignment by state.alignment.collectAsState()
    val markup by state.markupProgress.collectAsState()
    val bookText by state.text.collectAsState()
    val recapRequest by state.recapRequest.collectAsState()
    val razbors by app.razbor.states.collectAsState()
    val serverIndex by app.server.index.collectAsState()
    val razborRequest by state.razborRequest.collectAsState()
    val scope = rememberCoroutineScope()

    var showChapters by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showMarks by remember { mutableStateOf(false) }
    var showRecap by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showRazbor by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    var fullPicture by remember { mutableStateOf<ShownPicture?>(null) }

    val b = book
    // «Напомнить» с полки: пересказ открывается, как только разобран текст.
    LaunchedEffect(recapRequest, bookText, b?.id) {
        val id = b?.id ?: return@LaunchedEffect
        if (bookText != null && state.takeRecapRequest(id)) showRecap = true
    }
    // «Разбор» с полки - как только разбор прочитан (он ждёт текста книги).
    val razbor = b?.let { razbors[it.id] }
    LaunchedEffect(razborRequest, razbor, b?.id) {
        val id = b?.id ?: return@LaunchedEffect
        if (razbor != null && state.takeRazborRequest(id)) showRazbor = true
    }
    if (b == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Книга не выбрана") }
        return
    }
    // Сюда книга без записи попадать не должна - её открывают читалкой. Но если
    // всё-таки попала, честно сказать и увести читать лучше пустого плеера.
    if (!b.hasAudio) {
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(b.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    "У этой книги нет записи - только текст.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRead) { Text("Читать") }
                TextButton(onClick = onBack) { Text("К библиотеке") }
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        b.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "К библиотеке")
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Настройки")
                    }
                },
            )
        },
    ) { padding ->
        // Картинка этого места книги: становится текущей за страницу до того,
        // как до неё дойдёт текст. Нет такой - на месте остаётся обложка.
        val livePicture = remember(bookText, play.absMs / 5000, alignment) {
            val at = alignment?.charAt(play.absMs)
            if (at == null) null else bookText?.pictureAt(at)?.takeIf { it.file.isNotBlank() }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            // Разложенный Fold - две колонки: обложке не место в узкой полоске
            // сверху, когда рядом полэкрана пустует.
            val wide = maxWidth > 620.dp
            val controls: @Composable () -> Unit = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.widthIn(max = 520.dp),
                ) {
                    Text(
                        b.title,
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (b.author.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            b.author,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Машинный голос - так и сказано, мелко: живая запись и
                    // нейросеть звучат по-разному, и слушатель вправе знать.
                    if (serverIndex?.byFolder(b.folderName)?.machineVoiced == true) {
                        Text(
                            "озвучено нейросетью",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    // Файл с сервера - так и сказано: если звук задумался, понятно почему.
                    val remote = b.files.getOrNull(play.fileIndex)?.isRemote == true
                    Text(
                        "${play.fileName.substringBeforeLast('.')} · " +
                            "${play.fileIndex + 1} из ${b.files.size}" +
                            when {
                                remote && play.buffering -> " · качаю с сервера…"
                                remote -> " · с сервера"
                                else -> ""
                            },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(14.dp))
                    PositionBar(app, play.absMs, b.totalMs, play.speed)
                    // Тёмным по тёмному: видно, только если приглядеться.
                    LoveLine(alpha = 0.09f, size = 10, modifier = Modifier.fillMaxWidth())

                    Spacer(Modifier.height(10.dp))
                    // Сон слева, скорость справа, посередине - то, чем
                    // пользуются каждую минуту. Всё в одну строку, а не кучей
                    // одинаковых плашек под ней.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        SleepButton(play.sleepLeftMs, size = 42.dp) { showSleep = true }
                        Spacer(Modifier.width(2.dp))
                        SkipButton(prefs.skipSec, forward = false, size = 66.dp) {
                            app.player.skip(-prefs.skipSec)
                        }
                        Spacer(Modifier.width(2.dp))
                        PlayPauseButton(play.playing, size = 74.dp) { app.player.playPause() }
                        Spacer(Modifier.width(2.dp))
                        SkipButton(prefs.skipSec, forward = true, size = 66.dp) {
                            app.player.skip(prefs.skipSec)
                        }
                        Spacer(Modifier.width(2.dp))
                        SpeedButton(play.speed, size = 42.dp) { showSpeed = true }
                    }

                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        // Те же слова, что в читалке: одна вещь - одно имя на обоих экранах.
                        TextButton(onClick = { showChapters = true }) { Text("Содержание") }
                        TextButton(onClick = { showMarks = true }) { Text("Закладки") }
                        if (b.hasText) {
                            TextButton(onClick = { showRecap = true }) {
                                Text("Напомнить")
                            }
                            TextButton(onClick = { showGuide = true }) { Text("Справочник") }
                            TextButton(onClick = onTalk) { Text("Поговорить о книге") }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { onAsk(null, null) },
                            modifier = Modifier.weight(1f).height(54.dp),
                        ) {
                            Text(
                                if (b.hasText) "Спросить" else "Спросить (нет текста)",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        if (b.hasText) {
                            OutlinedButton(
                                onClick = onRead,
                                modifier = Modifier.weight(1f).height(54.dp),
                            ) {
                                Text("Читать", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }

                    // Разметка: без неё переход между звуком и текстом
                    // приблизительный, с ней - мгновенный и точный.
                    val needsMarkup = b.hasText && alignment != null &&
                        !state.isMarkedUp() && app.recognizer.supported
                    if (markup != null || needsMarkup) {
                        Spacer(Modifier.height(12.dp))
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                val m = markup
                                when {
                                    m != null && m.running -> {
                                        Text(
                                            "Размечаю книгу: ${m.done} из ${m.total}, " +
                                                "нашлось ${m.hits}",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        LinearProgressIndicator(
                                            progress = {
                                                if (m.total > 0) m.done.toFloat() / m.total else 0f
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        TextButton(onClick = { state.cancelMarkup() }) {
                                            Text("Остановить")
                                        }
                                    }
                                    m != null && m.note.isNotBlank() -> {
                                        Text(m.note, style = MaterialTheme.typography.bodyMedium)
                                        Row {
                                            TextButton(onClick = { state.dismissMarkupNote() }) {
                                                Text("Понятно")
                                            }
                                            TextButton(onClick = { state.testProbe() }) {
                                                Text("Ещё проба")
                                            }
                                        }
                                    }
                                    else -> {
                                        Text(
                                            "Книга не размечена: переход между звуком и текстом " +
                                                "попадёт примерно. Разметка пройдёт по записи " +
                                                "пробами прямо на телефоне и ляжет файлом рядом " +
                                                "с книгой.",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Row {
                                            TextButton(onClick = { state.markupBook() }) {
                                                Text("Разметить книгу")
                                            }
                                            TextButton(onClick = { state.testProbe() }) {
                                                Text("Одна проба")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (recapOffer) {
                        Spacer(Modifier.height(12.dp))
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            // Разбор сервера знает, что было до этой главы, - это
                            // даром и сразу; пересказ Claude - «подробнее».
                            val chapterNo = remember(bookText, alignment, play.absMs / 10_000) {
                                val at = alignment?.charAt(play.absMs)
                                if (at == null) 0 else (bookText?.chapterIndexAt(at) ?: -1) + 1
                            }
                            val before = razbor?.chapter(chapterNo)?.before?.takeIf { it.isNotBlank() }
                            Column(Modifier.padding(14.dp)) {
                                if (before != null) {
                                    var expanded by remember { mutableStateOf(false) }
                                    Row(
                                        Modifier.fillMaxWidth().clickable { expanded = !expanded },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "Что было раньше · до главы $chapterNo",
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                            contentDescription = if (expanded) "Свернуть" else "Раскрыть",
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        before,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clickable { expanded = !expanded },
                                    )
                                    Row {
                                        TextButton(onClick = {
                                            showRecap = true
                                            state.dismissRecap()
                                        }) { Text("Напомни подробнее") }
                                        TextButton(onClick = { state.dismissRecap() }) { Text("Понятно") }
                                    }
                                } else {
                                    Text(
                                        "Возвращаешься после перерыва. Напомнить, чем кончилось?",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Row {
                                        TextButton(onClick = {
                                            showRecap = true
                                            state.dismissRecap()
                                        }) { Text("Напомни") }
                                        TextButton(onClick = { state.dismissRecap() }) { Text("Не надо") }
                                    }
                                }
                            }
                        }
                    }

                    play.error?.let { err ->
                        Spacer(Modifier.height(10.dp))
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    busy?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (wide) {
                Row(
                    Modifier.fillMaxSize().padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    BookArt(
                        app, b, livePicture,
                        Modifier.weight(1f).aspectRatio(1f).clip(MaterialTheme.shapes.large),
                        textSize = 20,
                        onTap = { openArt(app, b, livePicture, { fullPicture = it }, { showGallery = true }) },
                    )
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { controls() }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BookArt(
                        app, b, livePicture,
                        Modifier
                            .fillMaxWidth(0.72f)
                            .aspectRatio(1f)
                            .clip(MaterialTheme.shapes.large),
                        textSize = 18,
                        onTap = { openArt(app, b, livePicture, { fullPicture = it }, { showGallery = true }) },
                    )
                    Spacer(Modifier.height(16.dp))
                    controls()
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (showChapters) {
        ChaptersDialog(app, onDismiss = { showChapters = false })
    }
    if (showSpeed) {
        SpeedDialog(app, play.speed, onDismiss = { showSpeed = false })
    }
    if (showSleep) {
        SleepDialog(app, play.sleepLeftMs, onDismiss = { showSleep = false })
    }
    if (showMarks) {
        BookmarksDialog(app, onDismiss = { showMarks = false })
    }
    if (showRecap) {
        val cutoff = alignment?.charAt(play.absMs) ?: 0
        RecapSheet(app, cutoffChar = cutoff, absMs = play.absMs, onClose = { showRecap = false })
    }
    if (showGuide) {
        // Справочник - по месту записи, с тем же запасом против спойлера, что у вопроса.
        val margin = prefs.spoilerMarginSec * 1000L
        val cutoff = alignment?.charAt((play.absMs - margin).coerceAtLeast(0L)) ?: 0
        GuideSheet(
            app = app,
            cutoffChar = cutoff,
            onAsk = { q -> showGuide = false; onAsk(null, q) },
            // К месту из разбора - как «Слушать отсюда»: запись встаёт туда по разметке.
            onGo = { at, _ -> showGuide = false; state.listenFrom(at) },
            onClose = { showGuide = false },
        )
    }
    if (showRazbor) {
        // Барьера у разбора нет - место записи нужно только, чтобы найти свою главу.
        val cutoff = alignment?.charAt(play.absMs) ?: 0
        // Разбор - это справочник с вкладки «О книге» (29.11.2026: один лист).
        GuideSheet(
            app = app,
            cutoffChar = cutoff,
            onAsk = { q -> showRazbor = false; onAsk(null, q) },
            onGo = { at, _ -> showRazbor = false; state.listenFrom(at) },
            initialTab = "card",
            onClose = { showRazbor = false },
        )
    }
    if (showGallery) {
        PictureGallery(
            app,
            onAsk = { at, q -> showGallery = false; onAsk(at, q) },
            onClose = { showGallery = false },
        )
    }
    fullPicture?.let { shown ->
        ImageViewer(
            shown = shown,
            onAsk = {
                fullPicture = null
                onAsk(shown.charOffset, ru.zf.slushalka.ask.Prompts.picture(shown.caption))
            },
            onClose = { fullPicture = null },
        )
    }
}

/** Полоса позиции: тянется пальцем, во время перетаскивания тик не мешает. */
@Composable
private fun PositionBar(app: SlushalkaApp, absMs: Long, totalMs: Long, speed: Float) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val value = if (dragging) dragValue else absMs.toFloat()
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = value.coerceIn(0f, totalMs.toFloat().coerceAtLeast(1f)),
            onValueChange = {
                dragging = true
                dragValue = it
            },
            onValueChangeFinished = {
                app.player.seekTo(dragValue.toLong())
                dragging = false
            },
            valueRange = 0f..totalMs.toFloat().coerceAtLeast(1f),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatClock(value.toLong()), style = MaterialTheme.typography.labelMedium)
            Text(
                "осталось ${formatLeft((totalMs - value.toLong()).coerceAtLeast(0), speed)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ChaptersDialog(app: SlushalkaApp, onDismiss: () -> Unit) {
    val book = app.state.current.collectAsState().value ?: return
    val play by app.player.state.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Главы и файлы") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                itemsIndexed(book.files) { i, f ->
                    val here = i == play.fileIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { app.player.jumpToFile(i); onDismiss() }) {
                            Text(
                                text = f.name.substringBeforeLast('.'),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (here) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                formatSpan(f.durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun SpeedDialog(app: SlushalkaApp, current: Float, onDismiss: () -> Unit) {
    var v by remember { mutableFloatStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Скорость") },
        text = {
            Column {
                Text(formatSpeed(v), style = MaterialTheme.typography.headlineSmall)
                Slider(
                    value = v,
                    onValueChange = { v = (Math.round(it * 20f) / 20f) },
                    valueRange = 0.5f..3.0f,
                    onValueChangeFinished = { app.player.setSpeed(v) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1.0f, 1.2f, 1.4f, 1.6f, 2.0f).forEach { preset ->
                        TextButton(onClick = { v = preset; app.player.setSpeed(preset) }) {
                            Text(formatSpeed(preset))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

@Composable
private fun SleepDialog(app: SlushalkaApp, leftMs: Long, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Уснуть") },
        text = {
            Column {
                if (leftMs > 0) {
                    Text(
                        "Осталось ${(leftMs / 60_000) + 1} мин. Последние двадцать секунд " +
                            "звук уходит в тишину.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { app.player.addSleep(5) }) { Text("+5 мин") }
                        TextButton(onClick = { app.player.setSleep(0); onDismiss() }) {
                            Text("Отменить")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LoveLine(text = Love.NIGHT, alpha = 0.55f)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(15, 30, 45, 60).forEach { m ->
                            TextButton(onClick = { app.player.setSleep(m); onDismiss() }) {
                                Text("$m")
                            }
                        }
                    }
                    TextButton(onClick = {
                        app.player.setSleep(0, untilChapterEnd = true)
                        onDismiss()
                    }) { Text("До конца файла") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun BookmarksDialog(app: SlushalkaApp, onDismiss: () -> Unit) {
    val book = app.state.current.collectAsState().value ?: return
    val play by app.player.state.collectAsState()
    var marks by remember { mutableStateOf(app.bookmarks.of(book.id)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Закладки") },
        text = {
            Column {
                TextButton(onClick = {
                    // Кусок текста рядом с меткой кладётся в саму закладку:
                    // через месяц «2:14:30» не говорит ничего, а две строки
                    // текста возвращают сцену целиком.
                    val text = app.state.text.value
                    val align = app.state.alignment.value
                    val quote = if (text != null && align != null) {
                        val at = align.charAt(play.absMs)
                        text.slice((at - 400).coerceAtLeast(0), at).takeLast(220)
                    } else ""
                    app.bookmarks.add(
                        book.id,
                        Bookmark(play.absMs, System.currentTimeMillis(), "", quote),
                    )
                    marks = app.bookmarks.of(book.id)
                }) { Text("Заложить это место (${formatClock(play.absMs)})") }

                if (marks.isEmpty()) {
                    Text(
                        "Пока пусто.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().height(320.dp)) {
                    itemsIndexed(marks) { _, m ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { app.player.seekTo(m.absMs); onDismiss() }) {
                                    Text(formatClock(m.absMs))
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    formatAgo(m.at),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    app.bookmarks.remove(book.id, m)
                                    marks = app.bookmarks.of(book.id)
                                }) { Text("✕") }
                            }
                            if (m.quote.isNotBlank()) {
                                Text(
                                    "…${m.quote}",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

/**
 * Обложка книги - или картинка того места, где мы сейчас. Иллюстрация встаёт
 * на место обложки за страницу до того, как о ней зайдёт речь, и уходит, когда
 * подходит следующая. Подпись лежит полосой понизу, как на конверте пластинки.
 */
@Composable
private fun BookArt(
    app: SlushalkaApp,
    book: ru.zf.slushalka.library.Book,
    picture: ru.zf.slushalka.text.Picture?,
    modifier: Modifier = Modifier,
    textSize: Int = 18,
    onTap: () -> Unit,
) {
    val file = picture?.let { app.texts.pictureFile(book.id, it.file) }?.takeIf { it.exists() }
    Box(modifier.clickable(onClick = onTap), contentAlignment = Alignment.Center) {
        if (file == null) {
            CoverImage(app, book, Modifier.fillMaxSize(), textSize = textSize)
            return@Box
        }
        val bitmap = rememberPicture(file)
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let {
                androidx.compose.foundation.Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = picture.caption,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (picture.caption.isNotBlank()) {
            Text(
                picture.caption,
                style = MaterialTheme.typography.labelMedium,
                color = androidx.compose.ui.graphics.Color(0xFFF2F0EC),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(androidx.compose.ui.graphics.Color(0xB3000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/** Тап по картинке в плеере: свою - во весь экран, обложку - в галерею. */
private fun openArt(
    app: SlushalkaApp,
    book: ru.zf.slushalka.library.Book,
    picture: ru.zf.slushalka.text.Picture?,
    show: (ShownPicture) -> Unit,
    gallery: () -> Unit,
) {
    val file = picture?.let { app.texts.pictureFile(book.id, it.file) }
    if (picture != null && file != null && file.exists()) {
        show(ShownPicture(file, picture.caption, picture.charOffset))
    } else if (app.state.picturesOnDisk() > 0) {
        gallery()
    }
}
