package ru.zf.slushalka.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.data.Note
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.text.BookMeta

/**
 * Карточка книги (16.11.2026, владелец: «нет карточки книги, чтобы
 * посмотреть, о чём она, и потом уже открыть»). Тап по книге на полке
 * открывает её, а не книгу: раньше тап сразу уводил в плеер, а всё, что
 * можно сделать с книгой, пряталось за долгим нажатием в окне-диалоге.
 *
 * Сверху - обложка на подложке её же цвета, название, автор, серия, жанр;
 * под ними две главные кнопки - читать и слушать, каждая со своим местом.
 * Дальше - что внутри, о чём книга (аннотация из fb2/epub, которую сервер
 * кладёт в оглавление, или разбор, или начало текста), заметки, разбор,
 * разговор, озвучка, скачать и - внизу, отдельно - удалить.
 */
@Composable
internal fun BookCard(
    app: SlushalkaApp,
    entry: ShelfEntry,
    progress: Progress,
    has: Contents,
    /** Где книга: скачана, текстом, не скачана; null - сервера нет. */
    where: String?,
    series: BookMeta.Series?,
    places: List<PlaceLine>,
    downloads: List<Pair<String, () -> Unit>>,
    downloadBusy: Boolean,
    onStopDownload: (() -> Unit)?,
    onUpload: (() -> Unit)?,
    onBack: () -> Unit,
    /** Читать; null - текста нет. */
    onRead: (() -> Unit)?,
    /** Слушать; null - звука нет. */
    onListen: (() -> Unit)?,
    onRemind: (() -> Unit)?,
    /** Справочник вместе с разбором (29.11.2026: одна кнопка); null - текста нет. */
    onGuide: (() -> Unit)?,
    onTalk: (() -> Unit)?,
    /** «Отложить» или «Вернуть в Читаю сейчас»; null - книга не начата. */
    onShelve: (() -> Unit)?,
    /** «Прочитано» рукой и снять. */
    onFinished: (Boolean) -> Unit,
    /** Тап по мини-плееру внизу карточки. */
    onMini: (ru.zf.slushalka.player.Listening.Now) -> Unit,
    onSeries: (String) -> Unit,
    /** Заметка - открыть книгу на её месте. */
    onNote: (Note) -> Unit,
    voice: (@Composable () -> Unit)?,
    /** Удалить копию с телефона; null - копии нет. */
    onDeletePhone: (() -> Unit)?,
    /** Удалить из библиотеки на сервере; null - книги там нет. */
    onRemoveLibrary: ((alsoPhone: Boolean) -> Unit)?,
    /** Сверка сказала, что книгу из библиотеки удалили (на другом устройстве). */
    removedNote: String?,
) {
    val book = entry.book
    val server = entry.server
    val st = app.state.stateOf(book.id)
    val c = MaterialTheme.colorScheme
    var askRemove by remember { mutableStateOf(false) }
    var askRec by remember { mutableStateOf(false) }
    // «Рекомендации»: заказ в пути главнее оглавления - нажал и сразу видишь, что вышло.
    val recPending by app.state.recPending.collectAsState()
    val recWait = server?.let { recPending[ru.zf.slushalka.data.ServerLibrary.folderKey(it.folder)] }
    val inRec = recWait?.on ?: (server?.rec != null)
    val recWhy = recWait?.why ?: server?.rec?.why.orEmpty()
    androidx.activity.compose.BackHandler(onBack = onBack)
    // Книгу без записи читает голос сервера: пусть он просыпается уже сейчас,
    // пока смотрят карточку, а не по нажатию «Слушать» (06.12.2026).
    LaunchedEffect(book.id) { if (!book.hasAudio && onListen != null) app.readAloud.warmServer() }

    // Подложка шапки - цветом обложки: карточка узнаётся с первого взгляда.
    val tone by produceState<Color?>(null, book.id) {
        val tree = app.state.treeOf(book)
        val bmp: Bitmap? = Covers.cached(book.id)
            ?: tree?.let { runCatching { Covers.load(app, it, book, app.texts) }.getOrNull() }
        value = bmp?.let { b ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coverTone(b) }
        }?.let { Color(it) }
    }
    val eink = app.state.prefs.collectAsState().value.readerEinkLow

    Box(Modifier.fillMaxSize().background(c.background)) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        // ---------------------------------------------------------- шапка
        Box(
            Modifier
                .fillMaxWidth()
                .background(
                    if (eink || tone == null) Brush.verticalGradient(listOf(c.surfaceVariant, c.background))
                    else Brush.verticalGradient(listOf(tone!!.copy(alpha = 0.55f), tone!!.copy(alpha = 0.18f), c.background)),
                )
                .statusBarsPadding(),
        ) {
            Column(Modifier.padding(start = 8.dp, end = 16.dp, bottom = 8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "На полку")
                }
                Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.Bottom) {
                    Box(
                        Modifier
                            .width(124.dp)
                            .aspectRatio(2f / 3f)
                            .shadow(if (eink) 0.dp else 14.dp, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .then(if (eink) Modifier.border(1.dp, c.onSurface, RoundedCornerShape(8.dp)) else Modifier),
                    ) {
                        CoverTile(app, book, Modifier.fillMaxSize())
                        if (progress.started || progress.done) {
                            ProgressStrip(if (progress.done) 1f else progress.share, Modifier.align(Alignment.BottomStart), 4.dp)
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            shownTitle(book.title),
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (book.author.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(book.author, style = MaterialTheme.typography.titleMedium, color = c.onSurfaceVariant)
                        }
                        if (series != null) {
                            Text(
                                "${series.name}" + (series.number?.let { " · книга $it" } ?: ""),
                                style = MaterialTheme.typography.labelLarge,
                                color = c.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onSeries(series.name) }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            // Категория и теги - строкой меток.
            val category = book.category ?: server?.category
            val tags = book.tags.ifEmpty { server?.tags.orEmpty() }
            if (category != null || tags.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    category?.let { Tag(it, strong = true) }
                    tags.forEach { Tag(it) }
                }
            }

            removedNote?.let {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Эту книгу удалили из библиотеки - здесь осталась только копия на телефоне.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.error,
                )
            }

            // ----------------------------------------------------- где я
            if (progress.started || progress.done) {
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { if (progress.done) 1f else progress.share },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                )
                Spacer(Modifier.height(6.dp))
                val left = (book.totalMs - st.absMs).coerceAtLeast(0)
                Text(
                    when {
                        progress.done -> if (book.hasAudio) "Дослушана до конца" else "Прочитана до конца"
                        book.hasAudio && book.totalMs > 0 ->
                            "${(progress.share * 100).toInt()}% · осталось ${formatLeft(left, st.speed.takeIf { it > 0 } ?: 1f)}"
                        else -> "${(progress.share * 100).toInt()}%"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
                places.forEach { p ->
                    Text(p.text, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }

            // ----------------------------------------------- главные кнопки
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Главная - та, что трогали последней: продолжают обычно тем же.
                // Книга без записи - главная «Читать»: «Слушать» у неё - голос сервера.
                val readFirst = onRead != null && (onListen == null || !has.audio || st.readAt > st.listenAt)
                val started = progress.started
                if (onListen != null) {
                    MainButton(
                        if (started && !readFirst && st.listenAt > 0 && book.hasAudio) "Продолжить" else "Слушать",
                        Glyphs.Headphones,
                        primary = !readFirst,
                        modifier = Modifier.weight(1f),
                        onClick = onListen,
                    )
                }
                if (onRead != null) {
                    MainButton(
                        if (started && readFirst) "Продолжить" else "Читать",
                        Glyphs.AutoStories,
                        primary = readFirst,
                        modifier = Modifier.weight(1f),
                        onClick = onRead,
                    )
                }
            }
            // Книга за 15 / 30 / 60 минут (29.11.2026, владелец: «читать, слушать,
            // слушать 15, слушать 30, слушать 60» - кнопками на странице книги).
            if (has.text) RetellRow(app, entry.local ?: book, server)
            if (onRemind != null) {
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = onRemind, modifier = Modifier.fillMaxWidth()) {
                    Icon(Glyphs.History, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Напомнить, на чём остановился")
                }
            }

            // ------------------------------------- за сколько прочту (05.12.2026)
            if (has.text || has.audio) {
                ReadTimeBlock(app, book, server, has.text, has.audio)
                KidsRow(app, book.id)
            }

            // ---------------------------------------------------- что внутри
            Section("Что внутри")
            val facts = buildList {
                if (has.text) {
                    val t = server?.mainText
                    add(Fact(Glyphs.MenuBook, "Текст", t?.let { "${it.name.substringAfterLast('.', "").lowercase()} · ${formatBytes(it.size)}" }))
                }
                if (has.audio) {
                    val ms = book.totalMs.takeIf { it > 0 } ?: server?.audioMs ?: 0L
                    val bytes = server?.audioBytes?.takeIf { it > 0 }
                    add(
                        Fact(
                            if (has.machine) Glyphs.AutoAwesome else Glyphs.Headphones,
                            if (has.machine) "Озвучено нейросетью" else "Запись чтеца",
                            listOfNotNull(ms.takeIf { it > 0 }?.let(::formatSpan), bytes?.let(::formatBytes)).joinToString(" · ").ifBlank { null },
                        ),
                    )
                }
                if (has.razbor) add(Fact(Glyphs.Lightbulb, "Справочник и разбор", "главы, герои, идеи, пересказы за 15, 30 и 60 минут"))
                if (!has.audio && has.text) add(
                    Fact(
                        Glyphs.RecordVoiceOver, "Без записи",
                        if (app.readAloud.server.available()) "кнопка «Слушать» - читает голос сервера"
                        else "кнопка «Слушать» - читает голос телефона",
                    ),
                )
            }
            facts.forEach { f -> FactRow(f) }
            where?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }

            // ------------------------------------------------------ о книге
            val razbor = app.razbor.states.collectAsState().value[book.id]
            // Своя книга без сервера - аннотация из головы её fb2/epub на телефоне.
            val own = entry.local?.takeIf { it.onPhone }
            val fileAbout by produceState<String?>(null, own?.id) {
                val b = own ?: return@produceState
                val tree = app.state.treeOf(b) ?: return@produceState
                val doc = b.textDocId ?: return@produceState
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    BookMeta.read(app, ru.zf.slushalka.library.documentUri(tree, doc), b.textName.orEmpty())?.about
                }
            }
            val about = server?.about?.takeIf { it.isNotBlank() }
                ?: razbor?.card?.about?.takeIf { it.isNotBlank() }
                ?: fileAbout
            val opening = remember(book.id) { if (about == null) openingOf(app, book.id) else null }
            if (about != null || opening != null) {
                Section(if (about != null) "О книге" else "Начало")
                var open by remember { mutableStateOf(false) }
                Text(
                    about ?: opening!!,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = fontOf(Settings.FONT_BOOK),
                        fontStyle = if (about == null) FontStyle.Italic else FontStyle.Normal,
                    ),
                    maxLines = if (open) Int.MAX_VALUE else 7,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { open = !open },
                )
                if (!open && (about ?: opening!!).length > 360) {
                    TextButton(onClick = { open = true }, contentPadding = ButtonDefaults.TextButtonContentPadding) { Text("Дальше") }
                }
                razbor?.card?.let { card ->
                    val line = listOf(card.genre, card.era, card.age).filter { it.isNotBlank() }.joinToString(" · ")
                    if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }

            // ------------------------------------------------------ заметки
            val notesRev by app.notes.revision.collectAsState()
            val notes = remember(notesRev, book.id) { app.notes.of(book.id) }
            if (notes.isNotEmpty()) {
                Section("Заметки · ${notes.size}")
                notes.sortedByDescending { it.updatedAt }.take(3).forEach { n ->
                    NoteLine(n) { onNote(n) }
                }
                if (notes.size > 3) {
                    Text(
                        "Все заметки, Word и конспект - в читалке, кнопка «Заметки».",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant,
                    )
                }
            }

            // ---------------------------------------------------- ещё с книгой
            val more = listOfNotNull(
                onGuide?.let { Action(Glyphs.MenuBook, "Справочник", "главы, герои, места, идеи, цитаты, пересказы", it) },
                onTalk?.let { Action(Glyphs.Forum, "Поговорить о книге", "темы от Claude, как после книжного клуба", it) },
                series?.let { s -> Action(Glyphs.LibraryBooks, "Вся серия", "«${s.name}» на полке по номерам") { onSeries(s.name) } },
                // В «Рекомендации» - только книга библиотеки: правда серии на сервере (17.12.2026).
                server?.let {
                    val n = server.rec?.n?.takeIf { recWait == null && it > 0 }
                    if (inRec) Action(Glyphs.Bookmark, "В рекомендациях" + (n?.let { " · $it" } ?: ""),
                        if (recWait != null) "сервер ставит в серию - через минуту" else "поменять «почему советую» или убрать") { askRec = true }
                    else Action(Glyphs.BookmarkBorder, "В рекомендации", "в серию «Рекомендации» с абзацем «почему советую» для всей семьи") { askRec = true }
                },
                onShelve?.let {
                    if (progress.later) Action(Glyphs.History, "Вернуть в «Читаю сейчас»", "без чтения уйдёт снова через пару дней", it)
                    else Action(Glyphs.Bedtime, "Отложить", "уйдёт из «Читаю сейчас», вернётся, когда откроешь", it)
                },
                if (progress.done) Action(Icons.Default.Close, "Снять «прочитано»", "книга снова считается начатой или новой") { onFinished(false) }
                else Action(Icons.Default.Check, "Отметить прочитанной", "последние страницы - примечания, их не листают") { onFinished(true) },
            )
            if (more.isNotEmpty() || voice != null) {
                Section("Ещё")
                more.forEach { a -> ActionRow(a) }
                voice?.invoke()
            }

            // ------------------------------------------------------ скачать
            if (downloads.isNotEmpty() || onStopDownload != null || onUpload != null) {
                Section("На телефон")
                downloads.forEach { (label, action) ->
                    OutlinedButton(onClick = action, enabled = !downloadBusy, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Icon(Glyphs.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (downloads.isNotEmpty() && downloadBusy) {
                    Text("Идёт другая передача - эта начнётся, когда та кончится.", style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                }
                if (onStopDownload != null) TextButton(onClick = onStopDownload) { Text("Остановить скачивание") }
                if (onUpload != null) {
                    OutlinedButton(onClick = onUpload, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Icon(Glyphs.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Выгрузить в облако")
                    }
                }
            }

            // ------------------------------------------------------ удалить
            if (onDeletePhone != null || onRemoveLibrary != null) {
                Spacer(Modifier.height(24.dp))
                HorizontalDivider(color = c.outlineVariant)
                Spacer(Modifier.height(8.dp))
                if (onDeletePhone != null) {
                    // Спрашивает прежний диалог полки: он знает, что пропадёт вместе с копией.
                    DangerRow(
                        "Удалить с телефона",
                        if (server != null) "Книга останется в библиотеке, место и заметки - тоже"
                        else "Её нет в библиотеке - удалится насовсем; место и заметки останутся",
                    ) { onDeletePhone() }
                }
                if (onRemoveLibrary != null) {
                    DangerRow("Удалить из библиотеки", "С полки на всех устройствах; сервер уберёт в «Удалённые»") { askRemove = true }
                }
            }
            // Место под мини-плеером: последняя строка карточки не прячется под ним.
            Spacer(Modifier.height(if (app.listening.now.collectAsState().value != null) 150.dp else 32.dp))
        }
    }
    // Мини-плеер - и в карточке (З2): ушёл посмотреть книгу, а звук идёт.
    MiniPlayer(app, onOpen = onMini, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    // Под часами - подложка: прокрученный текст карточки не лезет под значки строки состояния.
    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsTopHeight(androidx.compose.foundation.layout.WindowInsets.statusBars)
            .background(c.background.copy(alpha = 0.94f)),
    )
    }

    if (askRemove && onRemoveLibrary != null) {
        val hasCopy = entry.local?.onPhone == true
        var alsoPhone by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { askRemove = false },
            title = { Text("Удалить из библиотеки?") },
            text = {
                Column {
                    Text(
                        "«${book.title}» пропадёт с полки на всех устройствах семьи. Насовсем сервер её не " +
                            "стирает - уносит в «Удалённые», оттуда её можно вернуть. Места, заметки и вопросы останутся.",
                    )
                    if (hasCopy) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { alsoPhone = !alsoPhone }.padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = alsoPhone, onCheckedChange = { alsoPhone = it })
                            Text("И копию на этом телефоне")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { askRemove = false; onRemoveLibrary(alsoPhone && hasCopy) }) {
                    Text("Удалить", color = c.error)
                }
            },
            dismissButton = { TextButton(onClick = { askRemove = false }) { Text("Оставить") } },
        )
    }

    if (askRec && server != null) {
        var why by remember { mutableStateOf(recWhy) }
        AlertDialog(
            onDismissRequest = { askRec = false },
            title = { Text(if (inRec) "В рекомендациях" else "В рекомендации") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        if (inRec) "«${book.title}» уже в серии «Рекомендации». Можно поменять, почему советуешь, или убрать " +
                            "книгу из серии - номера остальных сдвинутся."
                        else "«${book.title}» встанет в конец серии «Рекомендации» на всех устройствах семьи.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = why,
                        onValueChange = { why = it.take(AppState.REC_MAX) },
                        label = { Text("Почему советую") },
                        placeholder = { Text("Можно пусто") },
                        supportingText = { Text("Абзац наверху описания книги, его видят все") },
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (inRec) {
                        TextButton(
                            onClick = { askRec = false; app.state.recommend(book, on = false, why = "") },
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text("Убрать из рекомендаций", color = c.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { askRec = false; app.state.recommend(book, on = true, why = why) }) {
                    Text(if (inRec) "Сохранить" else "Добавить")
                }
            },
            dismissButton = { TextButton(onClick = { askRec = false }) { Text("Отмена") } },
        )
    }
}

/** Начало книги - когда аннотации нет, а текст уже разобран: первые абзацы, не заголовки. */
private fun openingOf(app: SlushalkaApp, bookId: String): String? {
    val t = app.texts.cached(bookId) ?: return null
    val heads = t.chapters.map { it.start }.toHashSet()
    val parts = t.blocks.asSequence()
        .filter { it.picture == null && it.start !in heads && it.text.length > 60 }
        .take(3)
        .map { it.text.trim() }
        .toList()
    return parts.joinToString("\n\n").take(700).takeIf { it.isNotBlank() }
}

@Composable
private fun MainButton(text: String, icon: ImageVector, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, maxLines = 1)
    }
    if (primary) Button(onClick = onClick, modifier = modifier.height(52.dp), content = content)
    else OutlinedButton(onClick = onClick, modifier = modifier.height(52.dp), content = content)
}

/** «4ч 20м» - сколько читать, как в колонтитуле читалки. */
private fun clockOf(ms: Long): String = minutesLabel(ms / 60_000.0)

/** Темп человека из журнала - для «за сколько прочту». */
private data class Pace(
    /** Знаков в минуту глазами (у детской книги - вслух); null - мало чтения. */
    val cpm: Double?,
    /** Скорость слушания; null - мало слушания. */
    val rate: Double?,
    /** Сколько в обычный день с книгой (за четыре недели) уходит на чтение и на слушание. */
    val readPerDay: Long,
    val listenPerDay: Long,
    /** Сколько эту книгу уже читали глазами и слушали - по журналу, со всех устройств. */
    val bookReadMs: Long,
    val bookListenMs: Long,
)

/**
 * Обычный темп, пока своего нет: про себя взрослый читает около 1300 знаков
 * в минуту, вслух детям - около 800 (с выражением и остановками).
 */
private const val DEFAULT_CPM = 1300.0
private const val DEFAULT_KIDS_CPM = 800.0

/**
 * «За сколько прочту» (05.12.2026, владелец: «в описании книги - за сколько
 * прочту»): текст - знаки через свой темп из журнала, запись - на 1× и на
 * своей скорости, и сколько это дней в своём ритме. У детской книги - темп и
 * вечера детского журнала.
 */
@Composable
private fun ReadTimeBlock(
    app: SlushalkaApp,
    book: ru.zf.slushalka.library.Book,
    server: ru.zf.slushalka.data.ServerLibrary.ServerBook?,
    hasText: Boolean,
    hasAudio: Boolean,
) {
    val rev by app.journal.rev.collectAsState()
    val posRev by app.state.positionsRev.collectAsState()
    val st = remember(posRev, book.id) { app.state.stateOf(book.id) }
    val kids = st.kids
    val pace by produceState<Pace?>(null, rev, kids) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val r = ru.zf.slushalka.stats.Stats.report(app.journal.everywhere().filter { it.kids == kids })
                val days = (0 until 28).map { r.day(r.today.minusDays(it.toLong())) }
                val readDays = days.filter { it.readMs >= 5 * 60_000L }
                val listenDays = days.filter { it.listenMs >= 5 * 60_000L }
                Pace(
                    cpm = r.readCpm,
                    rate = r.listenRate,
                    readPerDay = if (readDays.isEmpty()) 0L else readDays.sumOf { it.readMs } / readDays.size,
                    listenPerDay = if (listenDays.isEmpty()) 0L else listenDays.sumOf { it.listenMs } / listenDays.size,
                    bookReadMs = app.journal.spentOn(book.id, kids, ru.zf.slushalka.stats.Mode.READ),
                    bookListenMs = app.journal.spentOn(book.id, kids, ru.zf.slushalka.stats.Mode.LISTEN),
                )
            }.getOrNull()
        }
    }
    // Знаков в тексте: читалка знает точно; книгу не открывали - число из оглавления
    // сервера (06.12.2026: прикидка по размеру файла дала иллюстрированной детской
    // книге 156 часов вместо четырёх - картинки fb2 лежат внутри файла). Старое
    // оглавление без знаков - прикидка по размеру (fb2 около 2,5 байта на знак, epub ~0,9).
    val serverChars = server?.textChars ?: 0L
    val guessed = st.textChars <= 0 && serverChars <= 0L
    val chars: Long? = when {
        st.textChars > 0 -> st.textChars.toLong()
        serverChars > 0L -> serverChars
        (server?.textBytes ?: 0L) > 0L -> {
            val epub = server?.mainText?.path?.endsWith(".epub", true) == true
            (server!!.textBytes / if (epub) 0.9 else 2.5).toLong()
        }
        else -> null
    }
    val p = pace
    val lines = ArrayList<String>()
    var note: String? = null
    val dayWord: (Int) -> String = { n ->
        if (kids) plural(n, "вечер", "вечера", "вечеров") else plural(n, "день", "дня", "дней")
    }
    if (hasText && chars != null && chars > 0) {
        val own = p?.cpm?.takeIf { it > 50 }
        val cpm = own ?: if (kids) DEFAULT_KIDS_CPM else DEFAULT_CPM
        val totalMs = (chars / cpm * 60_000).toLong()
        val read = st.readChar.coerceAtLeast(0).toLong().coerceAtMost(chars)
        val started = read > ru.zf.slushalka.data.Settings.PAGE_CHARS && read < chars * 0.98
        val leftMs = ((chars - read) / cpm * 60_000).toLong()
        val base = if (started) leftMs else totalMs
        val perDay = p?.readPerDay ?: 0L
        val days = if (perDay >= 5 * 60_000L) Math.ceil(base.toDouble() / perDay).toInt().coerceAtLeast(1) else null
        lines += buildString {
            append(if (kids) "Вслух детям: " else "Глазами: ")
            if (started) append("осталось ≈ ${clockOf(leftMs)} из ${clockOf(totalMs)}")
            else append("≈ ${clockOf(totalMs)}")
            if (days != null) append(" · $days ${dayWord(days)} по ${formatSpan(perDay)}")
        }
        // Сколько уже ушло на книгу по факту - не прикидка, а журнал.
        p?.bookReadMs?.takeIf { it >= 60_000L }?.let {
            lines += (if (kids) "Уже читали " else "Уже читал ") + formatSpan(it)
        }
        note = if (own != null) "Темп - свой: ${fmtInt(own.toInt())} зн./мин" + (if (kids) " вслух детям." else ".")
        else "Темп - обычный (${fmtInt(cpm.toInt())} зн./мин): свой появится после десяти минут чтения."
        if (guessed) note += " Объём прикинут по файлу - точнее станет, когда книгу откроешь."
    }
    if (hasAudio) {
        val total = book.totalMs.takeIf { it > 0 } ?: server?.audioMs ?: 0L
        if (total > 0) {
            val rate = p?.rate?.takeIf { it > 0.5 }
            val started = st.absMs > 60_000 && st.absMs < total * 0.98
            val left = (total - st.absMs).coerceAtLeast(0)
            val perDay = p?.listenPerDay ?: 0L
            lines += buildString {
                append("Слушать: ")
                if (started) append("осталось ${clockOf(left)} записи из ${clockOf(total)}")
                else append("${clockOf(total)} на 1×")
                if (rate != null && kotlin.math.abs(rate - 1.0) > 0.04) {
                    val real = ((if (started) left else total) / rate).toLong()
                    append(" · на твоих ${formatSpeed(rate.toFloat())} — ${clockOf(real)}")
                }
                val real = ((if (started) left else total) / (rate ?: 1.0)).toLong()
                if (perDay >= 5 * 60_000L) {
                    val d = Math.ceil(real.toDouble() / perDay).toInt().coerceAtLeast(1)
                    append(" · $d ${dayWord(d)} по ${formatSpan(perDay)}")
                }
            }
            p?.bookListenMs?.takeIf { it >= 60_000L }?.let {
                lines += (if (kids) "Уже слушали " else "Уже слушал ") + formatSpan(it)
            }
        }
    }
    if (lines.isEmpty()) return
    Section(if (kids) "За сколько прочитаем детям" else "За сколько прочту")
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 2.dp)) }
    note?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * «Читаю детям» (05.12.2026): чтение книги - в детскую статистику. Если у
 * книги уже есть своё прочитанное - спросить, перенести ли его туда (и
 * обратно при снятии): иначе начатая с детьми книга полжизни числилась бы
 * своим чтением.
 */
@Composable
private fun KidsRow(app: SlushalkaApp, bookId: String) {
    val posRev by app.state.positionsRev.collectAsState()
    val kids = remember(posRev, bookId) { app.state.stateOf(bookId).kids }
    var ask by remember { mutableStateOf<Pair<Boolean, Long>?>(null) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                val on = !kids
                // Сколько уже прочитано «не туда» - его и предлагаем перенести.
                val moved = app.journal.activeOf(bookId, kids = !on)
                if (moved >= 5 * 60_000L) ask = on to moved else app.state.setKids(bookId, on)
            }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyphs.ChildCare, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Читаю детям", style = MaterialTheme.typography.bodyLarge)
            Text(
                if (kids) "Чтение этой книги идёт в детскую статистику и награды"
                else "Своя статистика, темп и награды за чтение вслух детям",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        androidx.compose.material3.Switch(checked = kids, onCheckedChange = null)
    }
    ask?.let { (on, ms) ->
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(if (on) "Перенести прочитанное?" else "Вернуть прочитанное?") },
            text = {
                Text(
                    if (on) "У этой книги уже ${formatSpan(ms)} в твоей статистике. Перенести их в детскую - или считать детским только то, что дальше?"
                    else "У этой книги ${formatSpan(ms)} в детской статистике. Вернуть их в твою - или только дальше читать как своё?"
                )
            },
            confirmButton = {
                TextButton(onClick = { app.state.setKids(bookId, on, retag = true); ask = null }) {
                    Text(if (on) "Перенести" else "Вернуть")
                }
            },
            dismissButton = {
                TextButton(onClick = { app.state.setKids(bookId, on, retag = false); ask = null }) { Text("Только дальше") }
            },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun Tag(text: String, strong: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (strong) c.onSecondaryContainer else c.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (strong) c.secondaryContainer else Color.Transparent)
            .border(0.7.dp, if (strong) Color.Transparent else c.outlineVariant, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

private data class Fact(val icon: ImageVector, val title: String, val detail: String?)

@Composable
private fun FactRow(f: Fact) {
    // Пояснение - под названием, а не в той же строке: длинное обрезалось на полуслове.
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(f.icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(f.title, style = MaterialTheme.typography.bodyLarge)
            f.detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class Action(val icon: ImageVector, val title: String, val hint: String, val run: () -> Unit)

@Composable
private fun ActionRow(a: Action) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = a.run).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(a.icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title, style = MaterialTheme.typography.bodyLarge)
            Text(a.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Glyphs.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Заметка в карточке: цитата курсивом с линейкой и мысль под ней; тап - книга на её месте. */
@Composable
private fun NoteLine(n: Note, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().clip(CircleShape).background(c.tertiary))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                n.quote.replace('\n', ' '),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontOf(Settings.FONT_BOOK), fontStyle = FontStyle.Italic),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (n.text.isNotBlank()) {
                Text(n.text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DangerRow(title: String, hint: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Delete, contentDescription = null, tint = c.error, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.error)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
    }
}

/**
 * Ряд «Пересказ голосом: 15 · 30 · 60 мин» в карточке. Пересказы - из разбора
 * сервера; разбор есть - кнопки сразу играют (голос сервера, мини-плеер
 * внизу); разбора нет - кнопка открывает заказ с ценой, как в справочнике:
 * траты на Claude - только по кнопке и с ценой.
 */
@Composable
private fun RetellRow(app: SlushalkaApp, book: ru.zf.slushalka.library.Book, server: ru.zf.slushalka.data.ServerLibrary.ServerBook?) {
    val c = MaterialTheme.colorScheme
    val known = app.razbor.known(book, server)
    val razbors by app.razbor.states.collectAsState()
    val speech by app.readAloud.state.collectAsState()
    val preparing by app.retelling.preparing.collectAsState()
    val error by app.retelling.error.collectAsState()
    var r by remember(book.id) { mutableStateOf(razbors[book.id]) }
    var looked by remember(book.id) { mutableStateOf(false) }
    var ordering by remember(book.id) { mutableStateOf(false) }
    var text by remember(book.id) { mutableStateOf<ru.zf.slushalka.text.BookText?>(null) }
    LaunchedEffect(book.id, known, razbors[book.id]) {
        // Разбор - из оглавления сервера или файлом в своей папке (текст тогда на
        // телефоне, читать его дёшево); иначе текст с сервера ради кнопок не качаем.
        r = razbors[book.id] ?: if (known || book.onPhone) app.retelling.razborOf(book) else null
        looked = true
    }
    LaunchedEffect(ordering) {
        if (ordering && text == null) text = app.retelling.textOf(book)
    }
    val rz = r
    val sums = rz?.summaries.orEmpty().map { it.first }
    // Короткой книге сервер не делает 30 и 60: часовой пересказ двухчасовой пьесы бессмыслен.
    val minutes = if (rz != null && !rz.isOld) sums.ifEmpty { listOf(15) } else listOf(15, 30, 60)
    Spacer(Modifier.height(14.dp))
    Text("ПЕРЕСКАЗ ГОЛОСОМ", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        minutes.forEach { m ->
            val on = speech.active && speech.bookId == book.id && speech.retell == m
            val ready = m in sums
            val busy = preparing == (book.id to m)
            OutlinedButton(
                onClick = {
                    when {
                        ready -> app.retelling.play(book, m)
                        app.razbor.canOrder(book) -> ordering = !ordering
                        else -> app.state.say("Пересказы делает разбор на сервере, а этой книги в домашней библиотеке нет")
                    }
                },
                enabled = looked,
                colors = if (on) ButtonDefaults.outlinedButtonColors(containerColor = c.primaryContainer)
                else ButtonDefaults.outlinedButtonColors(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (busy) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        if (on && speech.speaking) Glyphs.StopCircle else Glyphs.Headphones,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text("$m мин", maxLines = 1)
            }
        }
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.error) }
    if (looked && rz == null && !ordering) {
        Text(
            "Пересказов пока нет: их сделает разбор книги на сервере - по кнопке, с ценой.",
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (looked && rz?.isOld == true && !ordering) {
        Text(
            "Разбор сделан до пересказов на 30 и 60 минут - «30» и «60» дополнят его.",
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (ordering) {
        val t = text
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(c.surfaceContainerLow)
                .padding(12.dp),
        ) {
            if (t == null) {
                Text("Читаю текст для прикидки…", style = MaterialTheme.typography.bodyMedium)
            } else {
                RazborOrderPanel(app, book, t)
            }
        }
    }
}
