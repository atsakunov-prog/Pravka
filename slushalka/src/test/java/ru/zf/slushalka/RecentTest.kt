package ru.zf.slushalka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.stats.BookTime
import ru.zf.slushalka.stats.Mode
import ru.zf.slushalka.stats.Recent
import ru.zf.slushalka.stats.Session
import ru.zf.slushalka.ui.Progress
import java.time.LocalTime

/**
 * «Читаю сейчас» по времени чтения, где свежие дни весят больше, а первое место
 * - по времени суток (06.12.2026). Цифры - как у владельца в тот день: своя
 * книга читается утром и вчера ночью, детская - вслух каждый вечер и отмечена
 * «Читаю детям», ещё одна читалась три дня назад и брошена, одна открыта на
 * минуту, а аудиокнигу два месяца не слушали, но переезд папок тронул её место.
 */
class RecentTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    private fun s(book: String, agoMs: Long, activeMin: Long, kids: Boolean = false) =
        Session(book, Mode.READ, startAt = now - agoMs - activeMin * min, endAt = now - agoMs, activeMs = activeMin * min, kids = kids)

    private val journal = listOf(
        s("own", 5 * hour, 9), s("own", 3 * hour, 3), s("own", 14 * hour, 8), s("own", 37 * hour, 6),
        s("kids", 22 * hour, 17, kids = true), s("kids", 3 * day + 15 * hour, 14, kids = true),
        s("kids", 5 * day + 15 * hour, 16, kids = true),
        s("dropped", 3 * day, 11), s("dropped", 2 * day + 12 * hour, 1),
        s("opened", 20 * hour, 0), s("glanced", 15 * hour, 0).copy(activeMs = 12_000),
        s("moved", 62 * day, 90), s("old", 11 * day, 40),
    )

    private fun progress(book: String, touchedAgo: Long, t: Map<String, BookTime>, kids: Boolean = false) = Progress(
        share = 0.1f, started = true, done = false, touchedAt = System.currentTimeMillis() - touchedAgo,
        canRemind = true, time = t[book] ?: BookTime(), kids = kids,
    )

    private fun order(shelf: Map<String, Progress>, evening: Boolean) =
        Progress.nowOrder(shelf.keys.toList(), { shelf.getValue(it) }, evening)

    @Test
    fun recentDaysOutweighMoreTimeBefore() {
        // Пример владельца: SPQR 40 минут за последние двое суток, Bullet
        // Journal - 1:20 за три дня до того. Первая выше: вторую, похоже, бросили.
        val t = Recent.of(
            listOf(
                s("rome", 10 * hour, 20), s("rome", 34 * hour, 20),
                s("bujo", 60 * hour, 27), s("bujo", 84 * hour, 27), s("bujo", 108 * hour, 26),
            ),
            now,
        )
        assertEquals(40 * min, t.getValue("rome").total)
        assertEquals(80 * min, t.getValue("bujo").total)
        assertTrue(t.getValue("rome").weight > 2 * t.getValue("bujo").weight)
        val shelf = mapOf("bujo" to progress("bujo", 60 * hour, t), "rome" to progress("rome", 10 * hour, t))
        assertEquals(listOf("rome", "bujo"), order(shelf, evening = false))
    }

    @Test
    fun weightHalvesEveryDayAndForgetsAfterTenDays() {
        val t = Recent.of(listOf(s("a", 0, 10), s("b", day, 10), s("c", 2 * day, 10)), now)
        assertEquals(10.0 * min, t.getValue("a").weight, 1.0)
        assertEquals(5.0 * min, t.getValue("b").weight, 1.0)
        assertEquals(2.5 * min, t.getValue("c").weight, 1.0)
        val all = Recent.of(journal, now)
        // Подход без активного времени, старше десяти дней - не в счёт.
        assertFalse("opened" in all)
        assertFalse("moved" in all)
        assertFalse("old" in all)
    }

    private fun shelf(t: Map<String, BookTime>) = mapOf(
        "opened" to progress("opened", 20 * hour, t),
        "dropped" to progress("dropped", 60 * hour, t),
        "kids" to progress("kids", 22 * hour, t, kids = true),
        "own" to progress("own", 3 * hour, t),
    )

    @Test
    fun daytimeOwnBookFirstThenByWeight() {
        val t = Recent.of(journal, now)
        // Детская за неделю набрала больше минут, чем своя (47 против 26), но
        // днём первой встаёт своя - её читают сегодня.
        assertTrue(t.getValue("kids").total > t.getValue("own").total)
        assertEquals(listOf("own", "kids", "dropped", "opened"), order(shelf(t), evening = false))
    }

    @Test
    fun eveningKidsBookFirst() {
        val t = Recent.of(journal, now)
        assertEquals(listOf("kids", "own", "dropped", "opened"), order(shelf(t), evening = true))
        // Детскую не открывали неделю, а отметка стоит - вечером она всё равно первая.
        val idle = mapOf(
            "own" to progress("own", 3 * hour, t),
            "kids" to progress("nothing", 7 * day, t, kids = true),
        )
        assertEquals(listOf("kids", "own"), order(idle, evening = true))
    }

    @Test
    fun glancedOwnBookDoesNotLeadOverKids() {
        val t = Recent.of(journal, now)
        // Своя открыта на 12 секунд - днём она не обгонит детскую, которую читали весь вечер.
        val shelf = mapOf(
            "glanced" to progress("glanced", 15 * hour, t),
            "kids" to progress("kids", 22 * hour, t, kids = true),
        )
        assertEquals(listOf("kids", "glanced"), order(shelf, evening = false))
        // Без детской вечер ничего не меняет.
        val plain = shelf(t) - "kids"
        assertEquals(order(plain, evening = false), order(plain, evening = true))
    }

    @Test
    fun touchedButNotReadGoesToLater() {
        val t = Recent.of(journal, now)
        // Аудиокнига: место тронуто неделю назад переездом папок, слушали два месяца назад.
        val moved = progress("moved", 7 * day, t)
        assertFalse(moved.now)
        assertTrue(moved.later)
        // Читали 40 минут, но одиннадцать дней назад - в «Отложено».
        assertFalse(progress("old", 11 * day, t).now)
        // Открытая вчера - в «Читаю», пока не прошло двое суток.
        assertTrue(progress("opened", 20 * hour, t).now)
        assertFalse(progress("opened", 3 * day, t).now)
        // Брошенная три дня назад - пока в «Читаю»: читали больше двух минут.
        assertTrue(progress("dropped", 60 * hour, t).now)
        // Отложенная рукой - в «Отложено», сколько бы ни читали.
        assertFalse(progress("own", 3 * hour, t).copy(shelved = true).now)
    }

    @Test
    fun eveningFromNineTillFive() {
        assertFalse(Recent.isEvening(20))
        assertTrue(Recent.isEvening(21))
        assertTrue(Recent.isEvening(0))
        assertTrue(Recent.isEvening(4))
        assertFalse(Recent.isEvening(5))
        assertEquals(31_000L, Recent.msToSwitch(LocalTime.of(20, 59, 30)))
        assertEquals(8 * hour + 1_000L, Recent.msToSwitch(LocalTime.of(21, 0)))
        assertEquals(hour + 1_000L, Recent.msToSwitch(LocalTime.of(4, 0)))
        assertEquals(16 * hour + 1_000L, Recent.msToSwitch(LocalTime.of(5, 0)))
    }
}
