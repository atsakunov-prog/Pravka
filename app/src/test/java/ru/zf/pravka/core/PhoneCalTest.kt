package ru.zf.pravka.core

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Календари телефона — в Дела, помощнику (15.12.2026, `core/PhoneCal.kt`): что и в каком виде уходит в `cal.put`. */
class PhoneCalTest {
    private val msk = ZoneId.of("Europe/Moscow")
    private val utc = ZoneId.of("UTC")

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0, zone: ZoneId = msk): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    private fun ev(
        id: Long, begin: Long, end: Long, allDay: Boolean = false, title: String = "Встреча",
        declined: Boolean = false, free: Boolean = false, canceled: Boolean = false,
        calendar: String = "Личный", owner: String = "someone@example.com",
    ) = PhoneCal.Event(id, title, " Место ", begin, end, allDay, declined, free, canceled, calendar, owner)

    @Test
    fun `событие со временем — моменты с поясом и стабильный id`() {
        val e = ev(42, at(2026, 12, 16, 10), at(2026, 12, 16, 11, 30))
        val j = PhoneCal.eventJson(e, msk)!!
        assertEquals("phone:42:${e.begin}", j.getString("id"))
        assertEquals("2026-12-16T10:00:00+03:00", j.getString("start"))
        assertEquals("2026-12-16T11:30:00+03:00", j.getString("end"))
        assertFalse(j.getBoolean("all_day"))
        assertTrue(j.getBoolean("busy"))
        assertEquals("Место", j.getString("location"))
    }

    @Test
    fun `весь день — дни в UTC, последний включительно`() {
        // Android: «весь день» 16–17 декабря — полночь 16-го и исключительная полночь 18-го в UTC
        val j = PhoneCal.eventJson(ev(7, at(2026, 12, 16, 0, zone = utc), at(2026, 12, 18, 0, zone = utc), allDay = true), msk)!!
        assertTrue(j.getBoolean("all_day"))
        assertEquals("2026-12-16", j.getString("start_day"))
        assertEquals("2026-12-17", j.getString("end_day"))
        // однодневное
        val one = PhoneCal.eventJson(ev(8, at(2026, 12, 16, 0, zone = utc), at(2026, 12, 17, 0, zone = utc), allDay = true), msk)!!
        assertEquals("2026-12-16", one.getString("end_day"))
    }

    @Test
    fun `отклонённое, отменённое, праздники и дни рождения — не её расписание`() {
        val b = at(2026, 12, 16, 10)
        assertNull(PhoneCal.eventJson(ev(1, b, b + 3_600_000, declined = true), msk))
        assertNull(PhoneCal.eventJson(ev(2, b, b + 3_600_000, canceled = true), msk))
        assertNull(PhoneCal.eventJson(ev(3, b, b, owner = "ru.russian#holiday@group.v.calendar.google.com"), msk))
        assertNull(PhoneCal.eventJson(ev(4, b, b, owner = "addressbook#contacts@group.v.calendar.google.com"), msk))
        assertNull(PhoneCal.eventJson(ev(5, b, b, calendar = "Дни рождения"), msk))
        // «свободна» — событие есть, но не занимает
        assertFalse(PhoneCal.eventJson(ev(6, b, b + 3_600_000, free = true), msk)!!.getBoolean("busy"))
    }

    @Test
    fun `операция — окно неделя назад и восемь вперёд, без повторов`() {
        val b = at(2026, 12, 16, 10)
        val op = PhoneCal.putOp(
            listOf(ev(9, b, b + 1), ev(9, b, b + 1), ev(10, b - 1, b), ev(11, b, b, declined = true), ev(12, b, b - 5)),
            LocalDate.of(2026, 12, 15), msk,
        )
        assertEquals("cal.put", op.getString("op"))
        assertEquals("2026-12-08", op.getString("from"))
        assertEquals("2027-02-09", op.getString("to"))
        val ids = (0 until op.getJSONArray("events").length()).map { op.getJSONArray("events").getJSONObject(it).getString("id") }
        assertEquals(listOf("phone:10:${b - 1}", "phone:9:$b", "phone:12:$b"), ids)
        // конец раньше начала (кривое событие) — конец = начало, сервер не отвергнет присылку
        val bad = op.getJSONArray("events").getJSONObject(2)
        assertEquals(bad.getString("start"), bad.getString("end"))
        // тот же набор — тот же отпечаток, другой — другой
        val again = PhoneCal.putOp(listOf(ev(10, b - 1, b), ev(9, b, b + 1), ev(12, b, b - 5)), LocalDate.of(2026, 12, 15), msk)
        assertEquals(PhoneCal.fingerprint(op), PhoneCal.fingerprint(again))
        val other = PhoneCal.putOp(listOf(ev(10, b - 1, b)), LocalDate.of(2026, 12, 15), msk)
        assertFalse(PhoneCal.fingerprint(op) == PhoneCal.fingerprint(other))
    }
}
