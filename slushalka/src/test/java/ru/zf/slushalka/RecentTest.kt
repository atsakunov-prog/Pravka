package ru.zf.slushalka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.stats.Mode
import ru.zf.slushalka.stats.Recent
import ru.zf.slushalka.stats.Session
import ru.zf.slushalka.ui.Progress

/**
 * «Читаю сейчас» по времени чтения, а не по касанию места (06.12.2026).
 * Цифры - как у владельца в тот день: своя книга начата сегодня, детская
 * читается вслух каждый вечер, ещё одна полистана на неделе, одна открыта на
 * минуту, а аудиокнигу месяц не слушали, но переезд папок тронул её место.
 */
class RecentTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    private fun s(book: String, agoMs: Long, activeMin: Long, kids: Boolean = false) =
        Session(book, Mode.READ, startAt = now - agoMs - activeMin * min, endAt = now - agoMs, activeMs = activeMin * min, kids = kids)

    private val journal = listOf(
        s("own", 2 * hour, 19), s("own", 30 * hour, 6),
        s("kids", 14 * hour, 16, kids = true),
        s("kids", 3 * day, 16, kids = true), s("kids", 4 * day, 16, kids = true), s("kids", 5 * day, 15, kids = true),
        s("leafed", 38 * hour, 1), s("leafed", 4 * day, 6), s("leafed", 6 * day, 5),
        s("opened", 12 * hour, 0),
        s("moved", 62 * day, 90),
    )

    private fun progress(book: String, touchedAgo: Long, t: Map<String, ru.zf.slushalka.stats.BookTime>) = Progress(
        share = 0.1f, started = true, done = false, touchedAt = System.currentTimeMillis() - touchedAgo,
        canRemind = true, time = t[book] ?: ru.zf.slushalka.stats.BookTime(),
    )

    @Test
    fun timeCountsLastTwoDaysWholeAndOlderFaded() {
        val t = Recent.of(journal, now)
        assertEquals(25 * min, t.getValue("own").twoDays)
        assertEquals(16 * min, t.getValue("kids").twoDays)
        assertEquals(63 * min, t.getValue("kids").month)
        // Давнее весит меньше: 47 минут трёх-пяти дней назад - меньше 47.
        assertTrue(t.getValue("kids").faded < 63.0 * min)
        assertTrue(t.getValue("kids").faded > 16.0 * min)
        // Подход без активного времени и старше месяца - не в счёт.
        assertFalse("opened" in t)
        assertFalse("moved" in t)
    }

    @Test
    fun mostTimeInTwoDaysFirstGlancedLast() {
        val t = Recent.of(journal, now)
        val shelf = mapOf(
            "opened" to progress("opened", 12 * hour, t),
            "own" to progress("own", 2 * hour, t),
            "leafed" to progress("leafed", 38 * hour, t),
            "kids" to progress("kids", 14 * hour, t),
        )
        val order = shelf.entries.sortedWith(compareBy(Progress.NowOrder) { it.value }).map { it.key }
        // Своя - 25 минут за двое суток, детская - 16; полистанная - минута
        // (заглянул, не в счёт) и неделя назад; открытая - не читана.
        assertEquals(listOf("own", "kids", "leafed", "opened"), order)
    }

    @Test
    fun touchedButNotReadForAMonthGoesToLater() {
        val t = Recent.of(journal, now)
        // Аудиокнига: место тронуто неделю назад переездом папок, слушали два месяца назад.
        val moved = progress("moved", 7 * day, t)
        assertFalse(moved.now)
        assertTrue(moved.later)
        // Открытая полдня назад - в «Читаю», пока не прошло двое суток.
        assertTrue(progress("opened", 12 * hour, t).now)
        assertFalse(progress("opened", 3 * day, t).now)
        // Полистанная - в «Читаю»: читали больше двух минут за месяц.
        assertTrue(progress("leafed", 5 * day, t).now)
        // Отложенная рукой - в «Отложено», сколько бы ни читали.
        assertFalse(progress("own", 2 * hour, t).copy(shelved = true).now)
    }
}
