package ru.zf.slushalka

import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.data.BookState
import ru.zf.slushalka.data.PositionSync
import ru.zf.slushalka.data.mergeStates
import ru.zf.slushalka.stats.Awards
import ru.zf.slushalka.stats.Mode
import ru.zf.slushalka.stats.Session

/**
 * Награды за чтение и детская отметка (05.12.2026): ступени считаются из
 * журнала задним числом, детское чтение - отдельно, отметка «детям» едет
 * между устройствами по своему времени.
 */
class AwardsTest {

    private val zone = ZoneId.of("Europe/Moscow")

    /** Подход в день [day] в [hour] часов длиной [minutes] минут. */
    private fun session(
        day: LocalDate,
        hour: Int,
        minutes: Int,
        mode: Mode = Mode.READ,
        chars: Long = 0,
        covered: Long = 0,
        kids: Boolean = false,
        book: String = "b",
    ): Session {
        val start = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val ms = minutes * 60_000L
        return Session(book, mode, start, start + ms, activeMs = ms, coveredMs = covered, chars = chars, kids = kids)
    }

    private fun award(list: List<Awards.Award>, id: String) = list.first { it.family.id == id }

    @Test
    fun streakAndDaysCountFromJournal() {
        val d0 = LocalDate.of(2026, 11, 1)
        // Пять дней подряд, пропуск, ещё два дня.
        val sessions = (0..4).map { session(d0.plusDays(it.toLong()), 20, 20) } +
            listOf(session(d0.plusDays(6), 20, 20), session(d0.plusDays(7), 20, 20))
        val a = Awards.compute(sessions, emptyList(), kids = false, zone = zone)
        val streak = award(a, "streak")
        assertEquals(1, streak.level) // 3 дня - да, 7 - нет
        assertEquals(5.0, streak.value, 0.0)
        // Ступень «3 дня» взята на третий день.
        assertEquals(d0.plusDays(2), java.time.Instant.ofEpochMilli(streak.stepsAt[0]).atZone(zone).toLocalDate())
        val days = award(a, "days")
        assertEquals(1, days.level) // 7 дней с книгой - да
        assertEquals(7.0, days.value, 0.0)
    }

    @Test
    fun pagesAndSpeedUseThousandCharPages() {
        val d = LocalDate.of(2026, 11, 10)
        // Полчаса - 45 000 знаков: 45 страниц, 1500 зн./мин = 90 стр. в час.
        val s = session(d, 21, 30, chars = 45_000)
        val a = Awards.compute(listOf(s), emptyList(), kids = false, zone = zone)
        assertEquals(45.0, award(a, "pages").value, 0.01)
        val speed = award(a, "speed")
        assertEquals(90.0, speed.value, 0.01)
        assertEquals(2, speed.level) // 60 и 90
        assertEquals(1, award(a, "marathon").level) // 30 минут
    }

    @Test
    fun skimmingIsNotSpeed() {
        // 20 минут и 200 000 знаков - это листание, а не чтение.
        val s = session(LocalDate.of(2026, 11, 10), 21, 20, chars = 200_000)
        val a = Awards.compute(listOf(s), emptyList(), kids = false, zone = zone)
        assertEquals(0, award(a, "speed").level)
    }

    @Test
    fun listeningTempoAndHours() {
        val s = session(LocalDate.of(2026, 11, 10), 9, 60, mode = Mode.LISTEN, covered = 90 * 60_000L)
        val a = Awards.compute(listOf(s), emptyList(), kids = false, zone = zone)
        assertEquals(1.5, award(a, "listen_speed").value, 0.001)
        assertEquals(2, award(a, "listen_speed").level) // 1,25 и 1,5
        assertEquals(1, award(a, "listen_hours").level)
    }

    @Test
    fun booksCountAndBigBook() {
        val t0 = LocalDate.of(2026, 10, 1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val finished = listOf(
            Awards.Finished("a", t0, chars = 700_000, audioMs = 0, kids = false),
            Awards.Finished("b", t0 + 1000, chars = 0, audioMs = 10 * 3_600_000L, kids = false),
            Awards.Finished("c", t0 + 2000, chars = 200_000, audioMs = 0, kids = false),
        )
        val a = Awards.compute(emptyList(), finished, kids = false, zone = zone)
        assertEquals(2, award(a, "books").level) // 1 и 3
        // 700 тысяч знаков - 700 страниц: ступени 300 и 600.
        assertEquals(2, award(a, "big_book").level)
        // Десять часов записи - около 580 страниц.
        assertEquals(580.0, finished[1].pages, 1.0)
    }

    @Test
    fun kidsFamiliesAreSeparate() {
        val d = LocalDate.of(2026, 11, 20)
        val kids = (0..2).map { session(d.plusDays(it.toLong()), 20, 25, chars = 18_000, kids = true) }
        val a = Awards.compute(kids, emptyList(), kids = true, zone = zone)
        assertTrue(a.all { it.family.kids })
        assertEquals(1, award(a, "kids_streak").level) // три вечера подряд
        assertEquals(1, award(a, "kids_evenings").level) // первый вечер, до семи далеко
        assertEquals(1, award(a, "kids_pages").level) // 54 страницы
    }

    @Test
    fun progressToNextStep() {
        val a = Awards.Award(Awards.OWN.first { it.id == "streak" }, level = 1, value = 5.0, earnedAt = 1L, stepsAt = listOf(1L))
        // От 3 до 7: пять - половина пути.
        assertEquals(0.5f, a.toNext, 0.001f)
        assertEquals(7.0, a.next!!, 0.0)
        assertEquals("streak:1", a.key())
    }

    @Test
    fun romanNumerals() {
        assertEquals("I", Awards.roman(1))
        assertEquals("IV", Awards.roman(4))
        assertEquals("VIII", Awards.roman(8))
    }

    @Test
    fun sessionKeepsKidsFlag() {
        val s = Session("b", Mode.READ, 1, 2, activeMs = 1, kids = true)
        val back = Session.fromJson(JSONObject(s.toJson().toString()))
        assertTrue(back.kids)
        // Старый журнал без поля - своё чтение.
        val old = JSONObject(s.toJson().toString()).apply { remove("d") }
        assertFalse(Session.fromJson(old).kids)
    }

    @Test
    fun kidsMarkTravelsByItsOwnTime() {
        val id = "Books/Носов - Незнайка"
        val here = BookState(id, readChar = 1000, readAt = 50, updatedAt = 50)
        val phone = BookState(id, readChar = 1000, readAt = 50, kids = true, kidsAt = 60, updatedAt = 60)
        val (merged, _) = mergeStates(here, phone)
        assertTrue(merged.kids)
        assertEquals(60L, merged.kidsAt)
        // Через файл мест - тоже.
        val json = PositionSync.placesJson("саша", "pixel", mapOf(id to phone))
        val remote = PositionSync.parsePlaces(json)
        assertNotNull(remote)
        assertTrue(remote!!.states.getValue(id).kids)
        // Снятая позже отметка побеждает.
        val off = phone.copy(kids = false, kidsAt = 70)
        assertFalse(mergeStates(merged, off).first.kids)
        // Без отметки нигде - ничего не меняется.
        assertNull(PositionSync.parsePlaces(PositionSync.placesJson("саша", "pixel", mapOf(id to here)))!!.states[id]?.takeIf { it.kids })
    }
}
