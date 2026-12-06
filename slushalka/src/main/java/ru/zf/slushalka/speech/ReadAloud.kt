package ru.zf.slushalka.speech

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.text.BookText

/**
 * Озвучка книги, у которой нет записи: текст читает системный синтез речи.
 *
 * Не аудиокнига и не претендует: голос - тот, что стоит на телефоне (Google
 * или Samsung), лучший из установленных выбирается в настройках. Зато
 * работает сразу, без сети и без копейки - для книги из каталога, которую
 * хочется не читать глазами, а слушать перед сном.
 *
 * Как устроено. Текст режется на куски - абзац или, если абзац длиннее, чем
 * движок принимает, предложения абзаца. В очереди движка всегда лежит
 * читаемый кусок и следующий за ним: иначе между абзацами была бы пауза на
 * подготовку. Движок сообщает, какое слово произносит, - по нему подсвечивается
 * фраза в читалке, и с него же продолжается чтение после паузы: своей паузы у
 * синтеза нет, только остановка.
 *
 * Место чтения пишется тем же порядком, что при листании: слушал перед сном
 * до середины главы - утром читалка откроется там.
 *
 * Движок синтеза заводится, когда нужен (пуск, экран голосов), и отпускается:
 * через полминуты после «Стоп», через десять минут паузы (01.10.2026, проверка
 * батареи: «Распознавание и синтез речи» 57 % за день). Раньше он поднимался на
 * старте приложения и держался, пока жив процесс, - а с играющей аудиокнигой
 * процесс живёт часами, и всё это время служба речи Google была привязана ради
 * озвучки, которую могли и не включать. Пауза из-за звонка или навигатора движок
 * не отпускает: продолжать надо сразу.
 *
 * Сторож молчания: озвучка «говорит», а движок давно не сообщал ни слова (его
 * процесс умер, и обратные вызовы больше не придут) - заводится новый движок
 * с той же фразы; замолчал и он - озвучка останавливается с ошибкой. Иначе
 * служба держала бы процессор замком до шести часов в тишине.
 */
class ReadAloud(private val app: SlushalkaApp) {

    data class State(
        val bookId: String? = null,
        val title: String = "",
        /** Озвучка включена: говорит или стоит на паузе. */
        val active: Boolean = false,
        val speaking: Boolean = false,
        /** Начало читаемой фразы - знак в тексте книги. */
        val charOffset: Int = 0,
        /** Фраза, которую произносят прямо сейчас, - для подсветки. */
        val range: IntRange? = null,
        val chapter: String = "",
        val rate: Float = 1f,
        /** Движок поднялся и говорит по-русски. */
        val ready: Boolean = false,
        val error: String? = null,
        /** Читает голос сервера (а не синтез телефона). */
        val server: Boolean = false,
        /** Голос сервера готовится: первое слово ещё не пришло. */
        val preparing: Boolean = false,
        /** И модель на сервере только грузится - ждать дольше обычного (до двух минут). */
        val waking: Boolean = false,
        /**
         * Читается не книга, а её пересказ «за N минут» из разбора (29.11.2026,
         * владелец: «прослушать книгу за 15, 30, 60 минут»); 0 - книга. Место
         * чтения и журнал подходов пересказ не трогает: это не книга.
         */
        val retell: Int = 0,
        /** Длина читаемого текста - для полоски мини-плеера. */
        val length: Int = 0,
    ) {
        /** Сколько прочитано - доля текста. */
        val share: Float get() = if (length > 0) (charOffset.toFloat() / length).coerceIn(0f, 1f) else 0f
    }

    private val _state = MutableStateFlow(State(rate = app.settings.now().ttsRate))

    /**
     * Голос сервера (28.11.2026): тот же «Озвучить», но читает голос с полки
     * озвучки на домашней видеокарте. Куски, место чтения, подсветка, шторка и
     * фокус звука - здесь же, общие; меняется только, кто говорит. Сервер
     * недоступен или занят встречей - договаривает синтез телефона с того же
     * места, а строка ошибки объясняет почему.
     */
    val server = ServerVoice(app.settings)

    /** Голос сервера отказал в этом включении озвучки - до «Стоп» читает телефон. */
    private var serverDown = false
    private var serverRetries = 0

    private fun useServer(): Boolean = !serverDown && server.available()

    /** Книга без записи открыта в читалке: пусть сервер заранее поднимет модель в память. */
    fun warmServer() {
        if (server.available()) server.warm()
    }
    val state: StateFlow<State> = _state

    private val main = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Кусок текста для движка: откуда в книге и к какому абзацу относится. */
    private class Piece(val start: Int, val text: String, val block: Int) {
        val end get() = start + text.length
    }

    private var text: BookText? = null
    /** Пересказ, а не книга: минуты; 0 - книга (см. [State.retell]). */
    private var retell = 0
    private var pieces: List<Piece> = emptyList()
    private var current = -1
    /**
     * Хвост куска, с которого начали или продолжили: список остаётся целым, а
     * «абзац назад» возвращает к настоящему началу абзаца, не к месту паузы.
     */
    private var cutIndex = -1
    private var cutPiece: Piece? = null
    /** До какого куска очередь движка уже заполнена. */
    private var queued = -1
    /**
     * Растёт на каждый пуск и остановку. Обратные вызовы движка приходят с
     * опозданием и из другого потока; вызов с прежним номером - от чтения,
     * которого уже нет, и его надо отбросить, а не принять за текущее.
     */
    private var generation = 0
    private var lastSavedBlock = -1
    private var errorsInRow = 0
    private var pausedByFocus = false
    private var pendingStart: (() -> Unit)? = null

    private var ready = false
    private var tts: TextToSpeech? = null

    /** Сколько экранов держат движок (экран голосов): пока держат, не отпускаем. */
    private var holds = 0
    private val releaseIdle = Runnable { releaseIfIdle() }

    /** Когда движок последний раз сообщал о ходе чтения; сторож молчания меряет от этого. */
    private var lastProgressAt = 0L
    /** Сторож уже заводил движок заново по этому молчанию. */
    private var stallKicked = false
    private val stallWatch = Runnable { checkStall() }

    private fun engine() {
        if (tts != null) return
        ready = false
        // Обратный вызов инициализации может прийти раньше, чем присвоится
        // ссылка, поэтому внутри него к tts не обращаемся - только по главному
        // потоку, следующим сообщением.
        val t = runCatching {
            TextToSpeech(app) { status -> main.post { onInit(status == TextToSpeech.SUCCESS) } }
        }.getOrElse {
            _state.value = _state.value.copy(ready = false, error = "На телефоне нет синтеза речи")
            pendingStart = null
            return
        }
        tts = t
        t.setOnUtteranceProgressListener(listener)
        // Завели, а читать не стали (или движок не ответил) - не держать вечно.
        scheduleRelease(STOPPED_HOLD_MS)
    }

    /**
     * Экран голосов открыт - держать движок поднятым ([on] = true), закрыт -
     * отпустить по обычному правилу. Пары вызовов - из DisposableEffect.
     */
    fun hold(on: Boolean) {
        if (on) {
            holds++
            engine()
        } else {
            holds = (holds - 1).coerceAtLeast(0)
            scheduleRelease(STOPPED_HOLD_MS)
        }
    }

    private fun scheduleRelease(afterMs: Long) {
        main.removeCallbacks(releaseIdle)
        main.postDelayed(releaseIdle, afterMs)
    }

    /** Отпустить движок, если он никому не нужен: не говорит, не ждёт пуска, экран голосов закрыт. */
    private fun releaseIfIdle() {
        if (tts == null) return
        if (!ready) {
            // Движок за полминуты так и не ответил: пуск, который его ждёт, не
            // состоится, - сказать об этом, а не висеть с «поднимается».
            if (pendingStart != null) stop()
            releaseEngine()
            _state.value = _state.value.copy(error = "Синтез речи не отвечает")
            return
        }
        if (holds > 0 || pendingStart != null || _state.value.speaking || pausedByFocus) return
        releaseEngine()
    }

    private fun releaseEngine() {
        main.removeCallbacks(releaseIdle)
        val t = tts ?: return
        tts = null
        ready = false
        runCatching { t.stop() }
        runCatching { t.shutdown() }
        _state.value = _state.value.copy(ready = false)
    }

    private fun onInit(ok: Boolean) {
        val t = tts ?: return
        ready = ok
        if (!ok) {
            _state.value = _state.value.copy(ready = false, error = "На телефоне нет синтеза речи")
            pendingStart = null
            releaseEngine()
            return
        }
        runCatching {
            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            t.language = java.util.Locale.forLanguageTag("ru-RU")
        }
        // Движок заводится заново после каждого отпуска: голос и темп - те, что
        // выбраны сейчас, а не снимок настроек, который мог ещё не записаться.
        applyVoice(chosenVoice ?: app.settings.now().ttsVoice)
        runCatching { t.setSpeechRate(_state.value.rate) }
        _state.value = _state.value.copy(ready = true, error = null)
        pendingStart?.invoke()
        pendingStart = null
    }

    // ---------------------------------------------------------------- голос

    /** Русские голоса движка, лучшие первыми. Пусто - движок ещё не поднялся или русского нет. */
    fun voices(): List<Voice> {
        val t = tts ?: return emptyList()
        if (!ready) return emptyList()
        return runCatching { t.voices }.getOrNull().orEmpty()
            .filter { v ->
                v.locale.language == "ru" &&
                    !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired }.thenBy { it.name })
    }

    fun currentVoice(): String = runCatching { tts?.voice?.name }.getOrNull().orEmpty()

    /** Голос, выбранный в этой жизни процесса: новый движок встаёт на него же. */
    private var chosenVoice: String? = null

    fun setVoice(name: String) {
        chosenVoice = name
        applyVoice(name)
        restartCurrent()
    }

    private fun applyVoice(name: String) {
        val t = tts ?: return
        if (name.isBlank()) return
        val v = runCatching { t.voices }.getOrNull()?.firstOrNull { it.name == name } ?: return
        runCatching { t.voice = v }
    }

    fun setRate(rate: Float) {
        val r = rate.coerceIn(0.5f, 2.5f)
        runCatching { tts?.setSpeechRate(r) }
        _state.value = _state.value.copy(rate = r)
        if (_state.value.server) {
            server.setRate(r)               // у звука с сервера темп меняется на лету, без перезапуска
            return
        }
        restartCurrent()
    }

    /** Смена голоса или темпа слышна сразу, а не со следующего абзаца. */
    private fun restartCurrent() {
        val s = _state.value
        if (!s.active || !s.speaking) return
        speakFrom(current, s.charOffset)
    }

    /** Выбрали другой голос сервера в настройках - читающий сейчас переходит на него с той же фразы. */
    fun serverVoiceChanged() {
        val s = _state.value
        if (s.server) restartCurrent()
    }

    /** Проба голоса сервера для настроек: одна фраза выбранным голосом. */
    fun sampleServer() {
        if (_state.value.speaking || !server.available()) return
        server.start(
            items = { i -> if (i == 0) "Здравствуйте! Я буду читать вам книги, когда у них нет записи." else null },
            rate = _state.value.rate,
            listener = object : ServerVoice.Listener {
                override fun onPlaying(item: Int, from: Int, to: Int, done: Float) = Unit
                override fun onFinished() = Unit
                override fun onFailed(message: String, retry: Boolean) {
                    _state.value = _state.value.copy(error = "Голос сервера: $message")
                }
                override fun onPreparing(on: Boolean) = Unit
            },
        )
    }

    /** Короткая проба голоса - для настроек. */
    fun sample() {
        val t = tts ?: return
        if (!ready) return
        if (_state.value.speaking) return
        runCatching {
            t.speak(
                "Эраст Петрович вышел на Тверскую и вдохнул майский воздух.",
                TextToSpeech.QUEUE_FLUSH, Bundle(), "sample",
            )
        }
    }

    /** Системный экран синтеза речи: там ставят движки и докачивают голоса получше. */
    fun openSystemSettings() {
        runCatching {
            app.startActivity(
                Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    // --------------------------------------------------------------- команды

    /** Начать с [fromChar]: с фразы, в которой стоит это место, а не с начала абзаца. */
    fun start(book: Book, bookText: BookText, fromChar: Int, retell: Int = 0) {
        // Аудиокнига в плеере и синтез разом - каша; плеер ставится на паузу.
        app.player.pauseForAsking()
        this.retell = retell
        text = bookText
        pieces = buildPieces(bookText)
        lastSavedBlock = -1
        errorsInRow = 0
        stallKicked = false
        serverDown = false
        serverRetries = 0
        serverNote = null
        _state.value = _state.value.copy(
            bookId = book.id,
            title = if (retell > 0) "${book.title} · за $retell минут" else book.title,
            active = true, error = null, retell = retell, length = bookText.length,
        )
        if (pieces.isEmpty()) {
            _state.value = _state.value.copy(active = false, error = "В книге нечего читать вслух")
            return
        }
        val index = pieces.indexOfLast { it.start <= fromChar }.coerceAtLeast(0)
        // Движка нет или он ещё поднимается - speakFrom договорит, как только ответит.
        speakFrom(index, fromChar)
    }

    fun pause() = halt(keepFocus = false)

    /**
     * [keepFocus] - фокус отняли на время (звонок, навигатор): отпускать его
     * нельзя, иначе система не сообщит, что можно продолжать.
     */
    private fun halt(keepFocus: Boolean) {
        val s = _state.value
        if (!s.active || !s.speaking) return
        generation++
        runCatching { tts?.stop() }
        server.stop()                  // продолжение - новым сеансом с этой фразы: сервер бросит старый сам
        main.removeCallbacks(stallWatch)
        if (!keepFocus) {
            abandonFocus()
            // Пауза кнопкой: к ней могут не вернуться до утра - движок отпускается.
            scheduleRelease(PAUSED_HOLD_MS)
        }
        _state.value = s.copy(speaking = false, preparing = false)
        // Пауза - место ровно на этой фразе: дальше читают глазами отсюда или
        // открывают книгу на другом устройстве.
        if (s.bookId != null) {
            val block = pieces.getOrNull(current.coerceAtLeast(0))?.block ?: lastSavedBlock
            savePlace(s.charOffset, block, force = true)
        }
        if (retell == 0) app.journal.stopped(s.charOffset.toLong())
    }

    fun resume() {
        val s = _state.value
        if (!s.active || s.speaking) return
        if (pieces.isEmpty()) return
        stallKicked = false
        val index = pieces.indexOfLast { it.start <= s.charOffset }.coerceAtLeast(0)
        speakFrom(index, s.charOffset)
    }

    fun playPause() {
        if (_state.value.speaking) pause() else resume()
    }

    /** На абзац назад или вперёд. */
    fun skip(delta: Int) {
        val s = _state.value
        if (!s.active || pieces.isEmpty()) return
        val here = pieces.getOrNull(current.coerceAtLeast(0)) ?: return
        val target = if (delta > 0) {
            pieces.indexOfFirst { it.block > here.block }
        } else {
            // «Назад» с середины абзаца - к его началу, ещё раз - к предыдущему
            // абзацу, и к его началу тоже, даже если он нарезан на несколько кусков.
            val startOfHere = pieces.indexOfFirst { it.block == here.block }
            if (s.charOffset > here.start + 80 || current > startOfHere) startOfHere
            else pieces.getOrNull(startOfHere - 1)?.let { prev -> pieces.indexOfFirst { it.block == prev.block } } ?: -1
        }
        if (target < 0) return
        stallKicked = false
        speakFrom(target)
    }

    /**
     * На главу вперёд или назад - мини-плеер (29.11.2026, владелец: «перелистывание
     * глав, всё как в аудиокниге»). «Назад» с середины главы - к её началу, ещё
     * раз - к предыдущей.
     */
    fun chapter(delta: Int) {
        val s = _state.value
        val t = text ?: return
        if (!s.active || pieces.isEmpty() || t.chapters.size < 2) return
        val i = t.chapterIndexAt(s.charOffset).coerceAtLeast(0)
        val target = when {
            delta > 0 -> t.chapters.getOrNull(i + 1)?.start ?: return
            s.charOffset > t.chapters[i].start + 300 -> t.chapters[i].start
            else -> t.chapters.getOrNull(i - 1)?.start ?: t.chapters[i].start
        }
        val index = pieces.indexOfFirst { it.start >= target }.takeIf { it >= 0 } ?: return
        stallKicked = false
        speakFrom(index)
    }

    /** Глав больше одной - мини-плееру есть что листать. */
    fun hasChapters(): Boolean = (text?.chapters?.size ?: 0) > 1

    fun stop() {
        val s = _state.value
        if (retell > 0) app.retelling.stopped()
        generation++
        runCatching { tts?.stop() }
        server.stop()
        serverDown = false
        serverNote = null
        main.removeCallbacks(stallWatch)
        abandonFocus()
        pausedByFocus = false
        pendingStart = null
        if (s.active && s.speaking && retell == 0) app.journal.stopped(s.charOffset.toLong())
        retell = 0
        _state.value = State(rate = s.rate, ready = s.ready)
        scheduleRelease(STOPPED_HOLD_MS)
    }

    // ------------------------------------------------------------- механика

    private fun speakFrom(index: Int, fromChar: Int? = null) {
        val t = text ?: return
        if (useServer()) return speakServer(index, fromChar)
        val engine = tts
        if (engine == null || !ready) {
            // Движок отпущен или ещё поднимается: договорим, как только он ответит.
            pendingStart = { speakFrom(index, fromChar) }
            engine()
            return
        }
        if (index >= pieces.size) return finish()
        main.removeCallbacks(releaseIdle)
        lastProgressAt = SystemClock.elapsedRealtime()
        main.removeCallbacks(stallWatch)
        main.postDelayed(stallWatch, STALL_CHECK_MS)
        generation++
        val gen = generation
        runCatching { engine.stop() }

        // С середины абзаца - хвостом от нужной фразы: очередь движка получает
        // ровно его, а список кусков остаётся целым.
        cutIndex = -1
        cutPiece = null
        var piece = pieces[index]
        if (fromChar != null && fromChar > piece.start + 40 && fromChar < piece.end) {
            val cut = t.sentenceAt(fromChar).first.coerceIn(piece.start, piece.end)
            if (cut > piece.start) {
                piece = Piece(cut, piece.text.substring(cut - piece.start), piece.block)
                cutIndex = index
                cutPiece = piece
            }
        }
        current = index
        queued = index - 1
        requestFocus()
        ContextCompat.startForegroundService(app, Intent(app, ReadAloudService::class.java))
        _state.value = _state.value.copy(
            active = true, speaking = true, error = serverNote, server = false, preparing = false,
            charOffset = piece.start,
            range = piece.start..(piece.start + piece.text.length),
            chapter = t.chapterAt(piece.start)?.title.orEmpty(),
        )
        enqueueUpTo(index + 1, gen)
    }

    // ------------------------------------------------------- голос сервера

    /** Почему читает телефон, хотя выбран голос сервера: держится в строке ошибки до «Стоп». */
    private var serverNote: String? = null

    /** Тот же кусок, что у синтеза телефона, - только читает сервер, потоком, с этой фразы и дальше по книге. */
    private fun speakServer(index: Int, fromChar: Int?) {
        val t = text ?: return
        if (index >= pieces.size) return finish()
        generation++
        val gen = generation
        runCatching { tts?.stop() }
        main.removeCallbacks(stallWatch)
        main.removeCallbacks(releaseIdle)
        cutIndex = -1
        cutPiece = null
        var piece = pieces[index]
        if (fromChar != null && fromChar > piece.start + 40 && fromChar < piece.end) {
            val cut = t.sentenceAt(fromChar).first.coerceIn(piece.start, piece.end)
            if (cut > piece.start) {
                piece = Piece(cut, piece.text.substring(cut - piece.start), piece.block)
                cutIndex = index
                cutPiece = piece
            }
        }
        current = index
        requestFocus()
        ContextCompat.startForegroundService(app, Intent(app, ReadAloudService::class.java))
        _state.value = _state.value.copy(
            active = true, speaking = true, error = null, server = true, preparing = true, waking = false,
            charOffset = piece.start,
            range = null,
            chapter = t.chapterAt(piece.start)?.title.orEmpty(),
        )
        val base = index
        serverChunkAt = -1
        server.start(
            items = { i -> pieceAt(base + i)?.text },
            rate = _state.value.rate,
            listener = object : ServerVoice.Listener {
                override fun onPlaying(item: Int, from: Int, to: Int, done: Float) {
                    if (gen == generation) serverPlaying(base + item, from, to, done)
                }

                override fun onFinished() {
                    if (gen == generation) finish()
                }

                override fun onFailed(message: String, retry: Boolean) {
                    if (gen == generation) serverFailed(message, retry)
                }

                override fun onPreparing(on: Boolean) {
                    if (gen == generation) _state.value = _state.value.copy(preparing = on, waking = on && _state.value.waking)
                }

                override fun onWaking() {
                    if (gen == generation && _state.value.preparing) _state.value = _state.value.copy(waking = true)
                }
            },
        )
    }

    /** Начало куска сервера, который звучит: новый кусок - строка в журнал подходов. */
    private var serverChunkAt = -1

    private fun serverPlaying(index: Int, from: Int, to: Int, done: Float) {
        val t = text ?: return
        val piece = pieceAt(index) ?: return
        // Сервер считает знаки по-питоновски (кодовыми точками), строка Kotlin - UTF-16.
        fun at(cp: Int) = piece.start + runCatching { piece.text.offsetByCodePoints(0, cp) }
            .getOrElse { cp.coerceIn(0, piece.text.length) }
        val a = at(from)
        val b = at(to).coerceAtLeast(a)
        current = index
        serverRetries = 0
        // Кусок сервера - до 260 знаков, иногда через край страницы. Подсветка, листание и место -
        // по фразе внутри него: где она, угадывается по доле прозвучавшего (речь ровная).
        val here = (a + (done * (b - a)).toInt()).coerceIn(a, (b - 1).coerceAtLeast(a))
        val sentence = t.sentenceAt(here)
        val from0 = sentence.first.coerceIn(a, b)
        val to0 = sentence.last.coerceIn(from0, b)
        val s = _state.value
        if (s.charOffset != from0 || s.range != from0..to0 || !s.speaking || s.preparing) {
            _state.value = s.copy(
                speaking = true, preparing = false, waking = false,
                charOffset = from0, range = from0..to0,
                chapter = t.chapterAt(from0)?.title.orEmpty(),
            )
            savePlace(from0, piece.block)
        }
        if (a != serverChunkAt) {
            serverChunkAt = a
            if (retell == 0) _state.value.bookId?.let { app.journal.aloud(it, a) }
        }
    }

    /** Когда место последний раз ушло на диск. */
    private var lastSaveAt = 0L

    /**
     * Место чтения - как у читалки и плеера: тот же «прочитано до», те же места
     * на других устройствах. Пишется на новом абзаце и на новой фразе не чаще
     * раза в 15 секунд (чаще диску и синхронизации незачем), на паузе - сразу.
     */
    private fun savePlace(at: Int, block: Int, force: Boolean = false) {
        // Пересказ - не книга: его знаки не место чтения.
        if (retell > 0) return
        val now = SystemClock.elapsedRealtime()
        if (!force && block == lastSavedBlock && now - lastSaveAt < SAVE_EVERY_MS) return
        lastSavedBlock = block
        lastSaveAt = now
        app.state.saveReadChar(at)
    }

    private fun serverFailed(message: String, retry: Boolean) {
        val s = _state.value
        if (!s.active) return
        if (retry && serverRetries < 2) {
            // Связь мигнула или сервер перезапустился - тот же голос с той же фразы.
            serverRetries++
            speakServer(current.coerceAtLeast(0), s.charOffset)
            return
        }
        // Сервер занят встречей или недоступен - книга не встаёт: дальше читает телефон.
        serverDown = true
        serverNote = "Голос сервера: $message. Читает телефон."
        _state.value = s.copy(server = false, preparing = false, error = serverNote)
        speakFrom(current.coerceAtLeast(0), s.charOffset)
    }

    /** Держим в очереди читаемый кусок и следующий: без пауз между абзацами. */
    private fun enqueueUpTo(last: Int, gen: Int) {
        val engine = tts ?: return
        while (queued < last && queued + 1 < pieces.size) {
            queued++
            val p = pieceAt(queued) ?: return
            val rc = runCatching {
                engine.speak(p.text, TextToSpeech.QUEUE_ADD, Bundle(), "$gen:$queued")
            }.getOrDefault(TextToSpeech.ERROR)
            if (rc != TextToSpeech.SUCCESS) {
                queued--
                return
            }
        }
    }

    private fun pieceAt(index: Int): Piece? =
        if (index == cutIndex) cutPiece else pieces.getOrNull(index)

    private fun finish() {
        val t = text
        val s = _state.value
        if (t != null && s.bookId != null && retell == 0) app.state.saveReadChar((t.length - 1).coerceAtLeast(0))
        stop()
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val (gen, index) = parse(utteranceId) ?: return
            main.post { started(gen, index) }
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            val (gen, index) = parse(utteranceId) ?: return
            main.post { progressed(gen, index, start) }
        }

        override fun onDone(utteranceId: String?) {
            val (gen, index) = parse(utteranceId) ?: return
            main.post { done(gen, index) }
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            val (gen, index) = parse(utteranceId) ?: return
            main.post { failed(gen, index) }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            val (gen, index) = parse(utteranceId) ?: return
            main.post { failed(gen, index) }
        }

        private fun parse(id: String?): Pair<Int, Int>? {
            val parts = id?.split(':') ?: return null
            if (parts.size != 2) return null
            val gen = parts[0].toIntOrNull() ?: return null
            val index = parts[1].toIntOrNull() ?: return null
            return gen to index
        }
    }

    private fun started(gen: Int, index: Int) {
        if (gen != generation) return
        heard()
        val t = text ?: return
        val piece = pieceAt(index) ?: return
        current = index
        errorsInRow = 0
        _state.value = _state.value.copy(
            speaking = true,
            charOffset = piece.start,
            range = piece.start..piece.end,
            chapter = t.chapterAt(piece.start)?.title.orEmpty(),
        )
        // Место чтения - на каждом новом абзаце, внутри абзаца - по фразам, не
        // чаще раза в 15 секунд (savePlace).
        savePlace(piece.start, piece.block)
        // В журнал подходов - каждый кусок: из шага между ними считаются
        // прочитанные знаки, а время идёт от пуска до паузы.
        if (retell == 0) _state.value.bookId?.let { app.journal.aloud(it, piece.start) }
        enqueueUpTo(index + 1, gen)
    }

    private fun progressed(gen: Int, index: Int, start: Int) {
        if (gen != generation) return
        heard()
        if (index != current) return
        val t = text ?: return
        val piece = pieceAt(index) ?: return
        val at = (piece.start + start).coerceIn(piece.start, piece.end)
        // Подсвечивается фраза, а не слово: бегущее по строке слово отвлекает,
        // а фраза спокойно показывает, где чтец.
        val sentence = t.sentenceAt(at)
        val from = sentence.first.coerceIn(piece.start, piece.end)
        _state.value = _state.value.copy(
            charOffset = from,
            range = sentence.first.coerceAtLeast(piece.start)..sentence.last.coerceAtMost(piece.end),
        )
        savePlace(from, piece.block)
    }

    private fun done(gen: Int, index: Int) {
        if (gen != generation) return
        heard()
        if (index >= pieces.lastIndex) return finish()
        // Следующий кусок обычно уже в очереди и сам сообщит о старте. Если
        // очередь пуста (движок не принял), подталкиваем.
        if (queued <= index) enqueueUpTo(index + 1, gen)
    }

    private fun failed(gen: Int, index: Int) {
        if (gen != generation) return
        errorsInRow++
        if (errorsInRow >= 3) {
            stop()
            _state.value = _state.value.copy(error = "Синтез речи не справился с текстом")
            return
        }
        // Один сбойный кусок пропускается: книга не должна вставать из-за строки.
        if (index + 1 < pieces.size) speakFrom(index + 1)
    }

    // ------------------------------------------------------ сторож молчания

    /** Движок сообщил о ходе чтения - он жив. */
    private fun heard() {
        lastProgressAt = SystemClock.elapsedRealtime()
        stallKicked = false
    }

    private fun checkStall() {
        val s = _state.value
        if (!s.active || !s.speaking) return
        val piece = pieceAt(current)
        val quiet = SystemClock.elapsedRealtime() - lastProgressAt
        if (quiet >= stallLimitMs(piece?.text?.length ?: 0, s.rate)) {
            if (!stallKicked) {
                // Обратные вызовы не приходят - скорее всего, процесс движка
                // умер. Старый клиент бросаем, заводим новый, с той же фразы.
                releaseEngine()
                speakFrom(current.coerceAtLeast(0), s.charOffset)
                stallKicked = true
            } else {
                stop()
                _state.value = _state.value.copy(error = "Синтез речи замолчал - озвучка остановлена")
                return
            }
        }
        main.postDelayed(stallWatch, STALL_CHECK_MS)
    }

    // -------------------------------------------------------- фокус звука

    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByFocus = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Звонок или навигатор: замолкаем и возвращаемся, когда отпустят.
                if (_state.value.speaking) {
                    pausedByFocus = true
                    halt(keepFocus = true)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus) {
                pausedByFocus = false
                resume()
            }
        }
    }

    private fun requestFocus() {
        if (focusRequest != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
        focusRequest = req
        runCatching { audio.requestAudioFocus(req) }
    }

    private fun abandonFocus() {
        focusRequest?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    // ------------------------------------------------------------ нарезка

    /**
     * Абзацы книги - кусками для движка. Картинки и пустые строки
     * пропускаются; абзац длиннее допустимого режется по концам предложений.
     */
    private fun buildPieces(t: BookText): List<Piece> {
        val max = (runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000) - 500)
            .coerceIn(500, 3500)
        val out = ArrayList<Piece>(t.blocks.size)
        t.blocks.forEachIndexed { i, b ->
            if (b.picture != null || b.text.isBlank()) return@forEachIndexed
            if (b.text.length <= max) {
                out.add(Piece(b.start, b.text, i))
                return@forEachIndexed
            }
            var s = 0
            while (s < b.text.length) {
                var e = minOf(s + max, b.text.length)
                if (e < b.text.length) {
                    val cut = b.text.lastIndexOfAny(SENTENCE_END, e - 1)
                    if (cut > s + 200) e = cut + 1
                }
                out.add(Piece(b.start + s, b.text.substring(s, e), i))
                s = e
            }
        }
        return out
    }

    private companion object {
        val SENTENCE_END = charArrayOf('.', '!', '?', '…', ';')

        /** Место чтения внутри абзаца - не чаще этого (новый абзац и пауза - сразу). */
        const val SAVE_EVERY_MS = 15_000L

        /** После «Стоп» движок держится полминуты: вдруг сейчас же включат снова. */
        const val STOPPED_HOLD_MS = 30_000L

        /** На паузе кнопкой - десять минут: короткая пауза не должна ждать заведения. */
        const val PAUSED_HOLD_MS = 10 * 60_000L

        /** Как часто сторож молчания смотрит на движок. */
        const val STALL_CHECK_MS = 30_000L

        /**
         * Сколько молчания - уже поломка. Google сообщает о каждом слове, но не
         * всякий движок умеет: тогда весть приходит раз на кусок, а кусок бывает
         * в несколько минут. Поэтому - вдвое дольше, чем кусок звучит (около
         * 14 знаков в секунду на темпе 1), и не меньше полутора минут.
         */
        fun stallLimitMs(chars: Int, rate: Float): Long {
            val speaksMs = (chars / (14f * rate.coerceAtLeast(0.3f)) * 1000f).toLong()
            return maxOf(90_000L, speaksMs * 2)
        }
    }
}
