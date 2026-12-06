package ru.zf.slushalka.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.speech.ReadAloud

/**
 * Пульт мини-плеера (29.11.2026, владелец: «мини-плеер, и чтобы были ещё
 * +абзац, -абзац и перелистывание глав, всё как в аудиокниге»).
 *
 * Звучать может одно из двух: запись книги ([PlayerHolder]) или голос по
 * тексту ([ReadAloud] - книга без записи или пересказ «за N минут»). Пульт
 * сводит их к одному виду и одним кнопкам: пуск, абзац, глава, крестик.
 *
 * Что показывать, когда ничего не играет: то, что звучало последним, - пока
 * его не закрыли крестиком. Книга, которую открыли в плеере, но не пускали,
 * мини-плеер не заводит: полка не должна обрастать полоской от одного взгляда.
 */
class Listening(private val app: SlushalkaApp) {

    enum class Kind { RECORD, VOICE }

    data class Now(
        val kind: Kind,
        val bookId: String,
        val title: String,
        /** Вторая строка: глава, «книга за 15 минут», сколько осталось. */
        val line: String,
        val playing: Boolean,
        val loading: Boolean,
        val share: Float,
        /** Листается абзацами; нет - кнопки перематывают на 15 секунд. */
        val paragraphs: Boolean,
        val chapters: Boolean,
        /** Пересказ «за N минут»; 0 - книга. */
        val retell: Int,
        /** Темп: у записи - скорость плеера, у голоса - темп озвучки (настройки, «Озвучка»). */
        val speed: Float = 1f,
    )

    /** Запись закрыли крестиком: книга стоит на паузе, полоски нет до следующего пуска. */
    private val hidden = MutableStateFlow<String?>(null)
    private var last: Kind? = null

    val now: StateFlow<Now?> = combine(
        app.player.state,
        app.readAloud.state,
        hidden,
        app.state.alignment,
    ) { ps, rs, hid, _ ->
        if (ps.playing && ps.bookId != null) last = Kind.RECORD
        if (rs.speaking || rs.preparing) last = Kind.VOICE
        val record = ps.bookId != null && (ps.playing || hid != ps.bookId)
        val kind = when {
            rs.speaking || rs.preparing -> Kind.VOICE
            ps.playing -> Kind.RECORD
            last == Kind.VOICE && rs.active -> Kind.VOICE
            last == Kind.RECORD && record -> Kind.RECORD
            rs.active -> Kind.VOICE
            else -> null
        }
        when (kind) {
            Kind.VOICE -> voiceNow(rs)
            Kind.RECORD -> recordNow(ps)
            null -> null
        }
    }.stateIn(app.scope, SharingStarted.Eagerly, null)

    private fun voiceNow(rs: ReadAloud.State): Now? {
        val id = rs.bookId ?: return null
        return Now(
            kind = Kind.VOICE,
            bookId = id,
            title = app.state.bookById(id)?.title ?: rs.title,
            line = when {
                rs.preparing && rs.waking -> "Голос просыпается — до двух минут…"
                rs.preparing -> "Готовлю голос…"
                rs.retell > 0 -> "Книга за ${rs.retell} минут · ${(rs.share * 100).toInt()}%"
                else -> rs.chapter.ifBlank { "Голос сервера" }
            },
            playing = rs.speaking,
            loading = rs.preparing,
            share = rs.share,
            paragraphs = true,
            chapters = rs.retell == 0 && app.readAloud.hasChapters(),
            retell = rs.retell,
            speed = rs.rate,
        )
    }

    private fun recordNow(ps: PlayState): Now? {
        val id = ps.bookId ?: return null
        val left = (ps.totalMs - ps.absMs).coerceAtLeast(0L)
        val speed = ps.speed.takeIf { it > 0f } ?: 1f
        return Now(
            kind = Kind.RECORD,
            bookId = id,
            title = ps.title,
            line = if (ps.totalMs > 0) "осталось " + ru.zf.slushalka.ui.formatLeft(left, speed) else ps.fileName,
            playing = ps.playing,
            loading = ps.buffering,
            share = ps.progress,
            paragraphs = recordText(id) != null,
            chapters = (app.state.bookById(id)?.files?.size ?: 0) > 1 || recordText(id)?.first?.chapters?.size?.let { it > 1 } == true,
            retell = 0,
            speed = speed,
        )
    }

    /** Текст и разметка книги, которая играет записью, - если они подняты (книга открыта). */
    private fun recordText(bookId: String): Pair<ru.zf.slushalka.text.BookText, ru.zf.slushalka.text.Alignment>? {
        if (app.state.current.value?.id != bookId) return null
        val t = app.state.text.value ?: return null
        val a = app.state.alignment.value ?: return null
        return t to a
    }

    // ------------------------------------------------------------ кнопки

    fun playPause() {
        val n = now.value ?: return
        when (n.kind) {
            Kind.VOICE -> app.readAloud.playPause()
            Kind.RECORD -> {
                hidden.value = null
                app.player.playPause()
            }
        }
    }

    /** Абзац вперёд или назад; у записи без разметки - 15 секунд. */
    fun paragraph(delta: Int) {
        val n = now.value ?: return
        when (n.kind) {
            Kind.VOICE -> app.readAloud.skip(delta)
            Kind.RECORD -> if (!recordParagraph(n.bookId, delta)) app.player.skip(15 * delta)
        }
    }

    fun chapter(delta: Int) {
        val n = now.value ?: return
        when (n.kind) {
            Kind.VOICE -> app.readAloud.chapter(delta)
            Kind.RECORD -> recordChapter(n.bookId, delta)
        }
    }

    /**
     * Темп прямо с мини-плеера (06.12.2026, владелец: «очень быстрый голос, я не
     * успеваю… мне нужно 0,9»): раньше темп голоса жил только в настройках.
     * Голосу - тот же темп, что в настройках «Озвучка», и он запоминается;
     * записи - скорость плеера этой книги, как в его окне «Скорость».
     */
    fun setSpeed(speed: Float) {
        val n = now.value ?: return
        when (n.kind) {
            Kind.VOICE -> {
                app.readAloud.setRate(speed)
                app.scope.launch { app.settings.setTtsRate(speed) }
            }
            Kind.RECORD -> app.player.setSpeed(speed)
        }
    }

    /** Крестик: голос замолкает совсем, запись встаёт на паузу и прячет полоску. */
    fun close() {
        val n = now.value ?: return
        when (n.kind) {
            Kind.VOICE -> app.readAloud.stop()
            Kind.RECORD -> {
                if (app.player.state.value.playing) app.player.playPause()
                hidden.value = n.bookId
            }
        }
    }

    /**
     * Абзац у записи - по разметке «звук ↔ текст»: где сейчас чтец в тексте,
     * где начало следующего (или этого) абзаца и какая это секунда записи.
     * «Назад» с середины абзаца - к его началу, ещё раз - к предыдущему.
     */
    private fun recordParagraph(bookId: String, delta: Int): Boolean {
        val (t, align) = recordText(bookId) ?: return false
        val ps = app.player.state.value
        val char = align.charAt(ps.absMs)
        val blocks = t.blocks
        if (blocks.isEmpty()) return false
        fun real(k: Int) = blocks.getOrNull(k)?.let { it.picture == null && it.text.isNotBlank() } == true
        val i = t.blockIndexAt(char).coerceIn(0, blocks.lastIndex)
        val target = if (delta > 0) {
            var k = i + 1
            while (k < blocks.size && !real(k)) k++
            blocks.getOrNull(k)?.start ?: return true
        } else {
            val here = blocks[i]
            if (char > here.start + 60) here.start
            else {
                var k = i - 1
                while (k >= 0 && !real(k)) k--
                blocks.getOrNull(k)?.start ?: here.start
            }
        }
        app.player.seekTo(align.audioAt(target))
        return true
    }

    /**
     * Глава у записи: файлов несколько - файл и есть глава (так режут
     * аудиокниги); один файл - главы текста по разметке.
     */
    private fun recordChapter(bookId: String, delta: Int) {
        val ps = app.player.state.value
        val files = app.state.bookById(bookId)?.files?.size ?: 0
        if (files > 1) {
            val to = when {
                delta > 0 -> ps.fileIndex + 1
                ps.posInFileMs > 5_000 -> ps.fileIndex
                else -> ps.fileIndex - 1
            }
            if (to in 0 until files) app.player.jumpToFile(to)
            return
        }
        val (t, align) = recordText(bookId) ?: return
        val char = align.charAt(ps.absMs)
        val i = t.chapterIndexAt(char).coerceAtLeast(0)
        val target = when {
            delta > 0 -> t.chapters.getOrNull(i + 1)?.start ?: return
            char > (t.chapters.getOrNull(i)?.start ?: 0) + 300 -> t.chapters[i].start
            else -> t.chapters.getOrNull(i - 1)?.start ?: return
        }
        app.player.seekTo(align.audioAt(target))
    }
}
