package ru.zf.slushalka.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.ask.Razbor
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.text.BookText
import ru.zf.slushalka.text.Chapter

/**
 * «Слушать за 15 / 30 / 60 минут» (29.11.2026, владелец: «прослушать книгу за
 * 15 минут, 30 минут, 60 минут» - и в справочнике, и кнопками на странице
 * книги). Пересказы лежат в разборе сервера текстом; читает их тот же голос
 * сервера, что «Озвучить», - [ru.zf.slushalka.speech.ReadAloud] в режиме
 * пересказа: шторка, мини-плеер, абзацы, подсветка, запас синтезом телефона.
 *
 * Записанная сервером пятнадцатиминутка (`summary15.audio`) не нужна: живой
 * голос читает тот же текст тем голосом, что выбран в настройках, листается
 * абзацами и не держит второй плеер мимо шторки.
 *
 * Где остановился в пересказе - помнится на время жизни приложения: пересказ
 * слушают за один-два раза, место в книге он не трогает.
 */
class Retelling(private val app: SlushalkaApp) {

    /** Что готовится: книга и минуты; null - ничего. */
    private val _preparing = MutableStateFlow<Pair<String, Int>?>(null)
    val preparing: StateFlow<Pair<String, Int>?> = _preparing

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** Место в пересказе: «книга|минуты» - знак. */
    private val places = HashMap<String, Int>()

    /** Текст книги: из памяти или с телефона/сервера (как у читалки). */
    suspend fun textOf(book: Book): BookText? {
        app.texts.cached(book.id)?.let { return it }
        if (app.state.current.value?.id == book.id) app.state.text.value?.let { return it }
        val tree = app.state.treeOf(book) ?: return null
        return runCatching { app.texts.textFor(tree, book) }.getOrNull()
    }

    /** Разбор книги - чтобы знать, какие пересказы есть. Читает текст: разбор сверяется с ним. */
    suspend fun razborOf(book: Book): Razbor? {
        app.razbor.of(book.id)?.let { return it }
        val text = textOf(book) ?: return null
        return runCatching { app.razbor.sync(book, text) }.getOrNull()
    }

    /** Играет ли сейчас этот пересказ (или стоит на паузе). */
    fun isOn(bookId: String, minutes: Int): Boolean {
        val s = app.readAloud.state.value
        return s.active && s.bookId == bookId && s.retell == minutes
    }

    /**
     * Пуск, а если этот пересказ уже идёт - пауза и обратно. Пересказа нет -
     * строка ошибки: кнопки показывают его только там, где он есть.
     */
    fun play(book: Book, minutes: Int) {
        if (isOn(book.id, minutes)) {
            app.readAloud.playPause()
            return
        }
        rememberPlace()
        _error.value = null
        _preparing.value = book.id to minutes
        app.scope.launch {
            try {
                val r = razborOf(book)
                val body = r?.summaries?.firstOrNull { it.first == minutes }?.second
                if (body.isNullOrBlank()) {
                    _error.value = "Пересказа за $minutes минут у этой книги нет"
                    return@launch
                }
                val text = textOf(body, minutes)
                val from = places["${book.id}|$minutes"]?.takeIf { it < text.length - 40 } ?: 0
                app.readAloud.start(book, text, from, retell = minutes)
            } finally {
                _preparing.value = null
            }
        }
    }

    /** Перед новым пуском - запомнить, где остановился прежний пересказ. */
    private fun rememberPlace() {
        val s = app.readAloud.state.value
        if (s.active && s.retell > 0 && s.bookId != null) places["${s.bookId}|${s.retell}"] = s.charOffset
    }

    /** Остановили пересказ - место помнится. */
    fun stopped() = rememberPlace()

    companion object {
        /** Пересказ - книгой из одной главы: абзацы по строкам, как его пишет сервер. */
        fun textOf(body: String, minutes: Int): BookText {
            val plain = body.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            return BookText(plain, listOf(Chapter("Книга за $minutes минут", 0, plain.length)))
        }
    }
}
