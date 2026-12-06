package ru.zf.slushalka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.zf.slushalka.text.BookText
import ru.zf.slushalka.text.Chapter
import ru.zf.slushalka.ui.selectionFor
import ru.zf.slushalka.ui.wordAt
import ru.zf.slushalka.data.readerView

/**
 * Выделение тапами: два - слово, три - фраза, четыре - абзац.
 *
 * Конец диапазона - за последним знаком, как у подсветки и у цитаты: разойдись
 * они на знак - и в вопрос уехало бы слово без последней буквы.
 */
class SelectionTest {

    private val plain = "— По-моему, — продолжила Лора, — он чувствует. Анна промолчала.\nВторой абзац тут."

    private fun cut(r: IntRange?) = r?.let { plain.substring(it.first, it.last) }

    @Test
    fun `слово целиком с дефисом внутри`() {
        assertEquals("По-моему", cut(wordAt(plain, plain.indexOf("моему"))))
        assertEquals("Лора", cut(wordAt(plain, plain.indexOf("Лора") + 3)))
    }

    @Test
    fun `тап сразу за словом берёт слово, тап по тире - ничего`() {
        assertEquals("Лора", cut(wordAt(plain, plain.indexOf("Лора") + 4)))
        assertNull(wordAt(plain, 0))
    }

    @Test
    fun `фраза и абзац`() {
        val text = BookText(plain, listOf(Chapter("", 0, plain.length)))
        val at = plain.indexOf("чувствует")
        assertEquals(
            "— По-моему, — продолжила Лора, — он чувствует.",
            cut(selectionFor(3, text, text.blocks, at)),
        )
        assertEquals(plain.substringBefore('\n'), cut(selectionFor(4, text, text.blocks, at)))
        assertEquals("Второй абзац тут.", cut(selectionFor(4, text, text.blocks, plain.indexOf("абзац"))))
    }
}

/** Режим e-ink подменяет вид, а не настройки: выключил - всё прежнее. */
class EinkViewTest {
    // С 16.11.2026 readerView подменяет на e-ink только то, без чего бумага
    // мерцает или буквы мылятся; плоский лист, крупный кегль и белую бумагу
    // ставит разовый набор устройства (Settings.setReaderDevice), и дальше что
    // выбрано в «Виде» - то и на экране. Тест до 06.12.2026 ждал старой подмены.
    @Test
    fun `e-ink - страницами, без загиба и порчи букв, а выбранное в Виде остаётся`() {
        val p = ru.zf.slushalka.data.Settings.Prefs(
            readerSize = 22, readerPaged = false, readerImperfect = true, readerGrain = true,
            readerBleed = true, readerPageStyle = ru.zf.slushalka.data.Settings.PAGE_PAPER, readerTheme = ru.zf.slushalka.data.Settings.THEME_EINK,
        )
        assertEquals(p, p.readerView())
        val e = p.copy(readerDevice = ru.zf.slushalka.data.Settings.DEVICE_EINK_LOW).readerView()
        assertEquals(true, e.readerPaged)
        assertEquals(ru.zf.slushalka.data.Settings.BOOK_TURN_FADE, e.readerBookTurn)
        assertEquals(false, e.readerImperfect)
        assertEquals(false, e.readerGrain)
        assertEquals(false, e.readerBleed)
        // Выбранное рукой не подменяется.
        assertEquals(ru.zf.slushalka.data.Settings.PAGE_PAPER, e.readerPageStyle)
        assertEquals(22, e.readerSize)
        assertEquals(ru.zf.slushalka.data.Settings.THEME_EINK, e.readerTheme)
        assertEquals(true, p.copy(readerDevice = ru.zf.slushalka.data.Settings.DEVICE_EINK_HIGH).readerView().readerPaged)
    }
}
