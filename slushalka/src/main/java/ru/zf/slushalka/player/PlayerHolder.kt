package ru.zf.slushalka.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import ru.zf.slushalka.stats.Journal
import ru.zf.slushalka.data.PositionStore
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.library.documentUri

data class PlayState(
    val bookId: String? = null,
    val title: String = "",
    val author: String = "",
    val fileIndex: Int = 0,
    val fileName: String = "",
    val posInFileMs: Long = 0,
    val fileDurationMs: Long = 0,
    val absMs: Long = 0,
    val totalMs: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val speed: Float = 1f,
    val sleepLeftMs: Long = 0,
    val error: String? = null,
) {
    val progress: Float get() = if (totalMs > 0) (absMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
}

/**
 * Единственный плеер приложения. Живёт в Application, а не в экране: экран
 * можно закрыть, книга от этого замолчать не должна. Служба (PlaybackService)
 * берёт этот же экземпляр - отсюда и обложка на локскрине, и кнопки на
 * наушниках.
 *
 * Здесь же тик сохранения позиции. Раз в двадцать секунд, а не «когда-нибудь»:
 * приложение, выгруженное системой из памяти, теряет максимум двадцать секунд
 * книги, а не место в двадцатичасовой записи.
 */
class PlayerHolder(
    private val context: Context,
    private val settings: Settings,
    private val positions: PositionStore,
    /** Журнал подходов: каждый тик игры и каждая пауза - для статистики. */
    private val journal: Journal,
    /** Звук с сервера библиотеки: адреса, кэш, подкачка, ошибки сети. */
    private val streaming: Streaming,
    /** Дёргается, когда позицию пора отправить в папку библиотеки. */
    private val onSyncDue: (bookId: String) -> Unit,
) {

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlayState())
    val state: StateFlow<PlayState> = _state

    private var book: Book? = null
    private var treeUri: Uri? = null
    private var lastPauseAt = 0L
    /**
     * С последней записи звук шёл или плеер двигали рукой - место в записи
     * поставлено слушанием, у него новое время.
     */
    private var heard = false
    /** Плеер подтянули к странице - место сменилось, но не слушанием: время прежнее. */
    private var drifted = false
    private var lastSaveAt = 0L
    private var lastSyncAt = 0L
    private var listenedAcc = 0L
    private var lastTickAt = 0L
    private var sleepDeadline = 0L
    private var sleepFading = false
    private var shownArt: Uri? = null
    private var lastArtAt = 0L

    /**
     * Что показывать в шторке и на экране блокировки вместо обложки: картинку
     * этого места книги, если она есть. Ставится приложением - плеер не знает
     * ни про текст, ни про разметку, и знать не должен.
     */
    var artworkFor: ((bookId: String, absMs: Long) -> Uri?)? = null

    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    val player: ExoPlayer by lazy {
        ExoPlayer.Builder(context)
            // Файл с телефона читается как раньше, с сервера - через кэш
            // записи (см. Streaming): сыгранное второй раз не качается.
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(streaming.dataSourceFactory)
                    .setLoadErrorHandlingPolicy(streaming.errorPolicy),
            )
            // Запас вперёд - минуты, а не полминуты по умолчанию: с сервера
            // книга переживает лифт и тоннель. Для своих файлов это лишь
            // десяток мегабайт памяти.
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(4 * 60_000, 10 * 60_000, 2_500, 5_000)
                    .build(),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(15_000)
            .build()
            .also { p ->
                // Экран гаснет, телефон в кармане - книга продолжается.
                p.setWakeMode(C.WAKE_MODE_LOCAL)
                p.addListener(listener)
            }
    }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Именно здесь, а не в playPause(): сюда приходит любой пуск - с
            // кнопки на экране, из шторки, с гарнитуры, после ответа на вопрос.
            if (playWhenReady) ensureService()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                lastTickAt = System.currentTimeMillis()
                heard = true
                // Подход начался (или продолжился после короткой паузы).
                book?.let { journal.listening(it.id, absNow()) }
                scheduleTick()
            } else {
                lastPauseAt = System.currentTimeMillis()
                // Пауза, буферизация, конец книги - слушание остановилось.
                if (book != null) journal.stopped(absNow())
                saveNow(markHistory = true)
                book?.id?.let(onSyncDue)
            }
            if (isPlaying) prefetchNext()
            push()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Граница файла - самое обидное место для потери позиции.
            saveNow()
            // С сервера: начался новый файл - заранее качается следующий.
            prefetchNext()
            push()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) finishBook()
            push()
        }

        override fun onPlayerError(error: PlaybackException) {
            // Файл с сервера: сказать, что с сетью или входом, а не код ошибки.
            val remote = book?.files?.getOrNull(player.currentMediaItemIndex)?.isRemote == true
            val text = (if (remote) streaming.explain(error) else null) ?: error.message ?: "Файл не читается"
            _state.value = _state.value.copy(error = text)
        }
    }

    /**
     * Служба воспроизведения должна быть жива всякий раз, когда идёт звук:
     * только она кладёт плеер в шторку и держит книгу живой, когда приложение
     * свёрнуто. Заводится она при открытии книги - но книга живёт дольше службы.
     * На паузе служба уходит из переднего плана, и дальше её останавливают:
     * система - когда приложение постояло в фоне, смахивание из недавних -
     * через onTaskRemoved. Сам плеер при этом остаётся в Application с книгой
     * внутри, и следующее «слушать» заводило голый ExoPlayer: звук есть, а
     * шторка пустая, и стоило уйти в другое приложение - книга замолкала, потому
     * что процесс без службы переднего плана система замораживает.
     *
     * Поэтому служба поднимается на каждом пуске. Служба уже живёт - вызов
     * пустой (onStartCommand без действия), нет - она создаётся, отдаёт сессию
     * media3, та подключается к плееру, видит, что он играет, и сама переводит
     * службу в передний план. Обычный startService, не foreground-вариант:
     * пуск идёт из видимого экрана, и здесь он разрешён, а у startForegroundService
     * есть пятисекундный срок на startForeground, который зависит от media3 и
     * при срыве валит приложение. Из фона (ответ дочитали вслух при погашенном
     * экране) система может отказать - тогда звук пойдёт как раньше, без
     * шторки; лучше так, чем не пойдёт совсем.
     */
    private fun ensureService() {
        runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
    }

    // ---------------------------------------------------------------- книга

    fun isOpen(bookId: String) = book?.id == bookId && player.mediaItemCount > 0

    /**
     * Ставит книгу целиком: перемотка между файлами становится обычной
     * перемоткой, а не «открыть следующий файл».
     *
     * Сама книга не заводится - никогда. Звук идёт только с пуска рукой:
     * открыл приложение, увидел, где остановился, и сам решил, слушать ли
     * сейчас.
     */
    fun open(tree: Uri, b: Book, startAbsMs: Long? = null) {
        treeUri = tree
        book = b
        val saved = positions.get(b.id)
        val coverUri = coverUriFor(tree, b)
        val items = b.files.mapIndexed { i, f ->
            MediaItem.Builder()
                // Файл с сервера - адресом: его прочтёт сетевой источник с кэшем.
                .setUri(if (f.isRemote) streaming.uriOf(f) else documentUri(tree, f.docId))
                .setMediaId(f.key)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(b.title.ifBlank { f.name })
                        .setArtist(b.author.ifBlank { "Аудиокнига" })
                        .setAlbumTitle(b.title)
                        .setTrackNumber(i + 1)
                        .setDisplayTitle(f.name.substringBeforeLast('.'))
                        .setArtworkUri(coverUri)
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .build()
                )
                .build()
        }
        player.setMediaItems(items)
        shownArt = coverUri
        lastArtAt = 0L
        // Файла обложки нет (картинка в теге mp3, книга с сервера, чья обложка
        // ещё не в кэше) - системному плееру отдаётся сама картинка: иначе
        // фон плеера в шторке пустой (29.11.2026).
        fallbackArt = null
        if (coverUri == null) loadFallbackArt(tree, b)
        // Ровно туда, где остановились, - без отката. Откат здесь при каждом
        // открытии отодвигал место назад, а уход из приложения записывал
        // отодвинутое: открыл книгу три раза, не слушая, - и полторы минуты
        // долой, а читалка потом сочла запись «ушедшей» и открылась не там.
        // Откат делает пуск звука (applyRewindAfterPause): от того, когда
        // слушали последний раз.
        val target = startAbsMs ?: saved.absMs
        val (index, inFile) = b.locate(target)
        player.seekTo(index, inFile)
        player.setPlaybackSpeed(if (saved.speed > 0f) saved.speed else settings.now().speed)
        player.skipSilenceEnabled = settings.now().skipSilence
        player.prepare()
        player.playWhenReady = false
        listenedAcc = saved.listenedMs
        lastPauseAt = saved.listenAt.takeIf { it > 0 } ?: saved.updatedAt
        heard = false
        drifted = false
        // Новая книга: подкачка прежней больше ни к чему.
        streaming.prefetch(null)
        push()
    }

    /**
     * Следующий файл с сервера - заранее и целиком, пока играет этот. Свой
     * файл или конец книги - подкачка отменяется.
     */
    private fun prefetchNext() {
        val b = book ?: return streaming.prefetch(null)
        streaming.prefetch(b.files.getOrNull(player.currentMediaItemIndex + 1))
    }

    private fun coverUriFor(tree: Uri, b: Book): Uri? {
        b.coverDocId?.let { return documentUri(tree, it) }
        val extracted = java.io.File(java.io.File(context.filesDir, "covers"), coverKey(b.id))
        if (extracted.exists()) return Uri.fromFile(extracted)
        // Книга прямо с сервера: обложка уже лежит в кэше - её качала полка.
        val remote = b.coverRemote?.let { (context as? ru.zf.slushalka.SlushalkaApp)?.server?.cachedCover(it) }
        return remote?.let(Uri::fromFile)
    }

    /** Картинка книги байтами - для книги без файла обложки. */
    @Volatile private var fallbackArt: ByteArray? = null

    private fun loadFallbackArt(tree: Uri, b: Book) {
        val app = context as? ru.zf.slushalka.SlushalkaApp ?: return
        app.scope.launch {
            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { ru.zf.slushalka.ui.SystemArt.jpeg(ru.zf.slushalka.ui.SystemArt.load(app, tree, b)) }.getOrNull()
            } ?: return@launch
            if (book?.id != b.id) return@launch
            fallbackArt = bytes
            refreshArtwork(force = true)
        }
    }

    private fun coverKey(bookId: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-1").digest(bookId.toByteArray())
        return md.joinToString("") { "%02x".format(it) }.take(16) + ".img"
    }

    /**
     * Обложка в шторке живая: когда книга доходит до карты, в шторке
     * появляется карта - та же самая, что на экране плеера. Иначе в шторке
     * жила бы своя, отдельная правда.
     *
     * Метаданные подменяются на месте: URI файла тот же, поэтому ExoPlayer
     * обновляет элемент, а не пересоздаёт его, и звук не прерывается. Позиция
     * всё равно проверяется до и после - молчаливый прыжок в начало файла был
     * бы худшей из возможных поломок, и лучше поймать его здесь.
     */
    fun refreshArtwork(force: Boolean = false) {
        val b = book ?: return
        if (player.mediaItemCount == 0) return
        val now = System.currentTimeMillis()
        if (!force && now - lastArtAt < ART_EVERY_MS) return
        lastArtAt = now
        val want = artworkFor?.invoke(b.id, absNow()) ?: treeUri?.let { coverUriFor(it, b) }
        val index = player.currentMediaItemIndex
        val item = player.getMediaItemAt(index)
        // Без адреса картинки - байтами, если они есть и ещё не стоят у этого файла.
        val bytes = if (want == null) fallbackArt else null
        if (want == shownArt && (bytes == null || item.mediaMetadata.artworkData != null)) return
        val before = player.currentPosition
        val done = runCatching {
            player.replaceMediaItem(
                index,
                item.buildUpon()
                    .setMediaMetadata(
                        item.mediaMetadata.buildUpon()
                            .setArtworkUri(want)
                            .setArtworkData(bytes, if (bytes != null) MediaMetadata.PICTURE_TYPE_FRONT_COVER else null)
                            .build()
                    )
                    .build(),
            )
        }.isSuccess
        if (!done) return
        shownArt = want
        if (player.currentMediaItemIndex != index || before - player.currentPosition > 2_000) {
            player.seekTo(index, before)
        }
    }

    // -------------------------------------------------------------- команды

    fun playPause() {
        if (player.isPlaying) {
            player.pause()
        } else {
            // После ошибки (сеть пропала, сервер не ответил) плеер стоит в
            // IDLE, и play() ничего не сделал бы: сперва подготовить заново.
            if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                clearError()
                player.prepare()
            }
            applyRewindAfterPause()
            player.play()
        }
    }

    /**
     * Умный откат при возвращении. Через пять минут паузы хватает трёх секунд,
     * через неделю нужно полминуты - иначе включаешься в середину фразы и
     * половину главы вспоминаешь, о чём вообще речь. Делается на пуске, а не
     * при открытии книги: открыл и не стал слушать - место не тронуто.
     */
    private fun applyRewindAfterPause() {
        if (!settings.now().autoRewind || lastPauseAt == 0L) return
        val gap = System.currentTimeMillis() - lastPauseAt
        val back = when {
            gap < 15_000 -> 0L
            gap < 60_000 -> 3_000L
            gap < 30 * 60_000L -> 10_000L
            gap < 6 * 3600_000L -> 20_000L
            else -> 30_000L
        }
        if (back > 0) seekTo((absNow() - back).coerceAtLeast(0L))
        lastPauseAt = 0L
    }

    fun skip(seconds: Int) {
        seekTo(absNow() + seconds * 1000L)
    }

    /**
     * Перемотка. [byHand] - её сделал человек (ползунок, «±15», глава, «слушать
     * отсюда»): это место слушания, у него новое время. Нет - плеер подтянули
     * к странице: место сменилось, а время слушания прежнее.
     */
    fun seekTo(absMs: Long, byHand: Boolean = true) {
        val b = book ?: return
        val target = absMs.coerceIn(0L, (b.totalMs - 1000).coerceAtLeast(0L))
        val (index, inFile) = b.locate(target)
        player.seekTo(index, inFile)
        if (byHand) heard = true else drifted = true
        saveNow(markHistory = byHand)
        refreshArtwork(force = true)
        push()
    }

    /** Плеер двинули рукой снаружи (шторка, экран блокировки): это место слушания. */
    fun movedByHand() {
        heard = true
        saveNow(markHistory = true)
        push()
    }

    /**
     * Место приехало с другого устройства и уже лежит в позициях: плеер на
     * паузе встаёт туда же, ничего не записывая. Играет - пусть играет: его
     * слушание свежее и само запишется поверх.
     */
    fun adopt(bookId: String, absMs: Long) {
        val b = book ?: return
        if (b.id != bookId || player.mediaItemCount == 0 || player.playWhenReady) return
        if (kotlin.math.abs(absNow() - absMs) < 1_000) return
        val (index, inFile) = b.locate(absMs.coerceIn(0L, (b.totalMs - 1000).coerceAtLeast(0L)))
        player.seekTo(index, inFile)
        lastPauseAt = positions.get(bookId).listenAt
        push()
    }

    fun jumpToFile(index: Int) {
        val b = book ?: return
        seekTo(b.offsetOf(index.coerceIn(0, b.files.lastIndex)))
    }

    /**
     * Читалка долистала сюда: запись подтягивается к странице. Место в книге
     * одно, единиц у него две, и пока глаза впереди ушей, правда - у глаз.
     * Иначе выходило так: послушал до двадцатой страницы, дочитал до
     * семидесятой, вернулся - а плеер всё ещё на двадцатой.
     *
     * Только пока звук стоит. Идёт - правда у него: страницы тогда листают
     * вслед за чтецом, и дёргать плеер на каждой было бы поломкой. И без
     * отката при следующем пуске: откат нужен, чтобы вспомнить, о чём шла
     * речь, а дочитавший сюда глазами и так знает.
     */
    fun followReading(absMs: Long) {
        if (book == null || player.mediaItemCount == 0) return
        if (player.playWhenReady) return
        if (kotlin.math.abs(absNow() - absMs) < 1_000) return
        seekTo(absMs, byHand = false)
        lastPauseAt = 0L
    }

    fun setSpeed(v: Float) {
        val speed = v.coerceIn(0.5f, 3.0f)
        player.setPlaybackSpeed(speed)
        book?.let { b -> positions.save(positions.get(b.id).copy(speed = speed)) }
        push()
    }

    fun setSkipSilence(on: Boolean) {
        player.skipSilenceEnabled = on
    }

    fun pauseForAsking(): Boolean {
        if (!player.isPlaying) return false
        player.pause()
        return true
    }

    fun resumeAfterAsking() {
        lastPauseAt = 0L    // пауза ради вопроса - не повод откатываться назад
        player.play()
    }

    // ----------------------------------------------------------- сон и тики

    /** minutes = 0 выключает; [untilChapterEnd] считает остаток текущего файла. */
    fun setSleep(minutes: Int, untilChapterEnd: Boolean = false) {
        sleepFading = false
        player.volume = 1f
        sleepDeadline = when {
            untilChapterEnd -> {
                // Пока файл не подготовился, длительность = TIME_UNSET, и
                // «остаток» вышел бы отрицательным - таймер сработал бы сразу.
                val duration = player.duration
                if (duration <= 0) return
                val left = (duration - player.currentPosition).coerceAtLeast(0L)
                System.currentTimeMillis() + (left / player.playbackParameters.speed).toLong()
            }
            minutes > 0 -> System.currentTimeMillis() + minutes * 60_000L
            else -> 0L
        }
        push()
        if (sleepDeadline > 0) scheduleTick()
    }

    fun addSleep(minutes: Int) {
        if (sleepDeadline <= 0) return setSleep(minutes)
        sleepFading = false
        player.volume = 1f
        sleepDeadline += minutes * 60_000L
        push()
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (player.isPlaying) {
                heard = true
                listenedAcc += (now - lastTickAt).coerceIn(0, 2000)
                lastTickAt = now
                // Журналу - место в записи каждым тиком: из шага между тиками
                // он считает пройденное, а перемотку (шаг больше десяти секунд)
                // отбрасывает сам.
                book?.let { journal.listening(it.id, absNow(), now) }
                if (now - lastSaveAt > SAVE_EVERY_MS) saveNow()
                refreshArtwork()
                if (now - lastSyncAt > SYNC_EVERY_MS) {
                    lastSyncAt = now
                    book?.id?.let(onSyncDue)
                }
            }
            checkSleep(now)
            push()
            if (player.isPlaying || sleepDeadline > 0) main.postDelayed(this, 500)
        }
    }

    private fun scheduleTick() {
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private fun checkSleep(now: Long) {
        if (sleepDeadline <= 0) return
        val left = sleepDeadline - now
        when {
            left <= 0 -> {
                sleepDeadline = 0
                sleepFading = false
                player.pause()
                player.volume = 1f
            }
            // Последние секунды звук уводится в тишину: резкий обрыв будит.
            left < FADE_MS -> {
                sleepFading = true
                player.volume = (left.toFloat() / FADE_MS).coerceIn(0.05f, 1f)
            }
        }
    }

    // ------------------------------------------------------------- позиция

    private fun absNow(): Long {
        val b = book ?: return 0
        return b.offsetOf(player.currentMediaItemIndex) + player.currentPosition.coerceAtLeast(0L)
    }

    /**
     * Место в позиции. Звук не шёл и плеер не двигали - место в позициях
     * правдивее плеера: его могли поставить чтение или другое устройство, а
     * плеер о них не знает. Раньше уход из приложения записывал место плеера
     * поверх в любом случае - со свежим временем, - и оно перебивало то, что
     * было на самом деле последним.
     */
    fun saveNow(markHistory: Boolean = false) {
        val b = book ?: return
        if (player.mediaItemCount == 0) return
        lastSaveAt = System.currentTimeMillis()
        val prev = positions.get(b.id)
        if (!heard && !drifted) {
            if (listenedAcc != prev.listenedMs) positions.save(prev.copy(listenedMs = listenedAcc))
            return
        }
        positions.save(
            prev.copy(
                fileIndex = player.currentMediaItemIndex,
                posMs = player.currentPosition.coerceAtLeast(0L),
                absMs = absNow(),
                listenedMs = listenedAcc,
            ),
            markHistory = markHistory,
            listened = heard,
        )
        // Играет - слушание продолжается: следующий тик снова поднимет флаг.
        heard = false
        drifted = false
    }

    private fun finishBook() {
        val b = book ?: return
        positions.save(positions.get(b.id).copy(absMs = b.totalMs, finished = true), listened = true)
        book?.id?.let(onSyncDue)
    }

    private fun push() {
        val b = book
        val abs = absNow()
        _state.value = PlayState(
            bookId = b?.id,
            title = b?.title.orEmpty(),
            author = b?.author.orEmpty(),
            fileIndex = player.currentMediaItemIndex,
            fileName = b?.files?.getOrNull(player.currentMediaItemIndex)?.name.orEmpty(),
            posInFileMs = player.currentPosition.coerceAtLeast(0L),
            fileDurationMs = player.duration.takeIf { it > 0 } ?: 0L,
            absMs = abs,
            totalMs = b?.totalMs ?: 0L,
            playing = player.isPlaying,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            speed = player.playbackParameters.speed,
            sleepLeftMs = if (sleepDeadline > 0) (sleepDeadline - System.currentTimeMillis()) else 0L,
            error = _state.value.error.takeIf { b?.id == _state.value.bookId },
        )
    }

    /**
     * Отпустить книгу совсем: её папку убрали с телефона, и играть больше не
     * из чего. Место записывается до того, как плеер опустеет.
     */
    fun close() {
        saveNow(markHistory = true)
        streaming.prefetch(null)
        player.stop()
        player.clearMediaItems()
        book = null
        treeUri = null
        push()
    }

    /**
     * Ещё раз - после «слушать потоком» в мобильной сети. Плеер стоит с
     * ошибкой - готовится заново и играет. Играет ещё прежний файл, а в
     * шлагбаум упёрлась загрузка следующего - перемотка на то же место
     * сбрасывает очередь, и следующий загрузится заново, уже с разрешением;
     * иначе книга замолчала бы на стыке.
     */
    fun retry() {
        if (player.mediaItemCount == 0) return
        clearError()
        val stopped = player.playbackState == Player.STATE_IDLE
        if (stopped) player.prepare()
        else player.seekTo(player.currentMediaItemIndex, player.currentPosition)
        lastPauseAt = 0L
        // На паузе - так и остаётся: спросили ради загрузки впрок, а не пуска.
        if (stopped || player.playWhenReady) player.play()
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun release() {
        saveNow()
        main.removeCallbacks(tick)
        player.release()
    }

    companion object {
        /** Тик записи на диск. Владелец просил «раз в минуту-две» - берём чаще. */
        private const val SAVE_EVERY_MS = 20_000L
        /** В папку библиотеки пишем реже: это уже настоящий файловый обмен. */
        /** Место на сервер - раз в минуту, пока играет, и сразу на паузе. */
        private const val SYNC_EVERY_MS = 60_000L
        private const val FADE_MS = 20_000L
        /** Реже, чем тик: картинка в книге меняется раз в несколько страниц. */
        private const val ART_EVERY_MS = 3_000L
    }
}
