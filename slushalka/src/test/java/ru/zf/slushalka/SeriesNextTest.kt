package ru.zf.slushalka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.library.SeriesNext
import ru.zf.slushalka.stats.BookTime
import ru.zf.slushalka.stats.Recent
import ru.zf.slushalka.ui.Progress

/**
 * Следующая книга серии (06.12.2026): ребёнок дочитывает третью книгу серии
 * из шести - полка и конец книги предлагают четвёртую, как Литрес.
 */
class SeriesNextTest {
    private fun book(id: String, series: String? = "Мальчик и звёзды", num: String? = null) =
        Book(id = id, folderDocId = id, title = (num?.let { "$it - " } ?: "") + "Книга $id", author = "Автор", files = emptyList(), series = series, seriesNum = num)

    private val one = book("one", num = "1")
    private val two = book("two", num = "2")
    private val three = book("three", num = "3")
    private val four = book("four", num = "4")
    // Та же серия, другой автор и другой регистр названия - серия одна.
    private val six = book("six", series = "мальчик и звёзды ", num = "6")
    private val extra = book("extra", num = null)
    private val other = book("other", series = "Другая серия", num = "4")
    private val lone = book("lone", series = null)
    private val library = listOf(six, four, other, three, extra, two, one, lone)

    @Test
    fun restGoesAheadFirstThenBackThenUnnumbered() {
        // На устройство заранее: после третьей - четвёртая и шестая, потом пропущенная первая, книга без номера - в конце.
        assertEquals(listOf(four, six, one, extra), SeriesNext.rest(three, library) { it == two })
        // Без номера у самой книги - вся серия по порядку.
        assertEquals(listOf(one, two, three, four, six), SeriesNext.rest(extra, library) { false })
        assertEquals(emptyList<Book>(), SeriesNext.rest(lone, library) { false })
    }

    @Test
    fun nextIsTheFollowingNumber() {
        assertEquals(four, SeriesNext.of(three, library) { false })
        assertEquals(two, SeriesNext.of(one, library) { false })
    }

    @Test
    fun readBooksAreSkippedAndGapsJumped() {
        assertEquals(six, SeriesNext.of(three, library) { it == four })
        assertEquals(six, SeriesNext.of(four, library) { false })
        assertNull(SeriesNext.of(six, library) { false })
    }

    @Test
    fun noSeriesOrNoNumberLeadsNowhere() {
        assertNull(SeriesNext.of(lone, library) { false })
        assertNull(SeriesNext.of(extra, library) { false })
    }

    private val now = System.currentTimeMillis()
    private val min = 60_000L
    private val day = Recent.DAY

    private fun p(started: Boolean = false, done: Boolean = false, readMin: Long = 0, agoMs: Long = 0, kids: Boolean = false, shelved: Boolean = false) =
        Progress(
            share = if (done) 0.99f else if (started) 0.5f else 0f,
            started = started,
            done = done,
            touchedAt = if (started || done) now - agoMs else 0L,
            canRemind = false,
            shelved = shelved,
            time = BookTime(readMin * min, readMin * min * 0.5),
            kids = kids,
        )

    @Test
    fun finishedSeriesBookHandsItsPlaceToTheNext() {
        // Третью дочитал сегодня (99%) - она ушла из «Читаю», и полка была пустой.
        val before = mapOf(
            "one" to p(done = true, readMin = 0, agoMs = 20 * day),
            "two" to p(done = true, readMin = 60, agoMs = 7 * day),
            "three" to p(done = true, readMin = 45, agoMs = 5 * min, kids = true),
            "four" to p(),
            "six" to p(),
            "other" to p(),
        )
        assertFalse(before.getValue("three").now)
        val after = Progress.withSeries(library, before)
        val next = after.getValue("four")
        assertTrue(next.now)
        assertEquals("3 - Книга three", next.after)
        assertEquals(45 * min, next.time.total)
        assertTrue("серия с детьми - и дальше с детьми", next.kids)
        assertFalse(next.later)
        // Не начатая - она же и в «Новых»: там её тоже ждут.
        assertFalse(next.started)
        // Шестая и чужая серия не тронуты.
        assertFalse(after.getValue("six").now)
        assertFalse(after.getValue("other").now)
    }

    @Test
    fun longAgoFinishedOrShelvedNextStaysPut() {
        val old = mapOf(
            "three" to p(done = true, readMin = 0, agoMs = 20 * day),
            "four" to p(),
        )
        assertFalse(Progress.withSeries(library, old).getValue("four").now)
        val shelved = mapOf(
            "three" to p(done = true, readMin = 45, agoMs = 5 * min),
            "four" to p(started = true, readMin = 0, agoMs = 30 * day, shelved = true),
        )
        assertFalse(Progress.withSeries(library, shelved).getValue("four").now)
    }

    @Test
    fun startedNextKeepsItsOwnWeightWhenHeavier() {
        val m = mapOf(
            "three" to p(done = true, readMin = 5, agoMs = 2 * day),
            "four" to p(started = true, readMin = 30, agoMs = 10 * min),
        )
        val next = Progress.withSeries(library, m).getValue("four")
        assertTrue(next.now)
        assertEquals(30 * min, next.time.total)
    }
}
