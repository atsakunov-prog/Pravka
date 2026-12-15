package ru.zf.pravka.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Календари телефона — в Дела, помощнику (15.12.2026, `docs/dela.md` «Календарь телефона — помощнику»). Владелец
 * выбрал «помощник видит её календарь»: у человека с помощником (`settings.helper`) Правка читает все видимые
 * календари телефона — только читает — и кладёт окно «неделя назад — восемь недель вперёд» операцией `cal.put` его
 * токеном. Помощник читает их видом `cal` и знает, когда человек занят.
 *
 * Здесь — что и в каком виде уходит (под JVM-тестом `PhoneCalTest`); чтение и отправка — `data/PhoneCalSync.kt`.
 * `cal.put` ЗАМЕНЯЕТ окно целиком: присылка без события — событие уходит и из Дел. Поэтому id у события стабильный
 * (событие + начало вхождения: у повторяющихся — своё на каждый раз), и повтор присылки безвреден.
 */
object PhoneCal {
    /** Окно как у зеркала Google службы встреч: неделя назад и восемь недель вперёд (сервер — не больше 120 дней). */
    const val BACK_DAYS = 7L
    const val AHEAD_DAYS = 56L

    /** Сервер берёт не больше 3000 событий за присылку (`cal.EVENTS_MAX`). */
    const val EVENTS_MAX = 3000

    const val ID_PREFIX = "phone:"

    /** Вхождение события из `CalendarContract.Instances`. [owner] — владелец календаря (`OWNER_ACCOUNT`). */
    data class Event(
        val eventId: Long,
        val title: String,
        val location: String,
        val begin: Long,
        val end: Long,
        val allDay: Boolean,
        val declined: Boolean = false,
        val free: Boolean = false,
        val canceled: Boolean = false,
        val calendar: String = "",
        val owner: String = "",
    )

    /**
     * Не её расписание: государственные праздники и дни рождения контактов — календари Google с владельцем
     * `…#holiday@group.v.calendar.google.com` и `…#contacts@group.v.calendar.google.com` (и такие же по имени у
     * календарей телефона). Их десятки на окно, и занятой они человека не делают.
     */
    fun skipCalendar(name: String, owner: String): Boolean {
        val o = owner.lowercase()
        if (o.endsWith("@group.v.calendar.google.com") && ("#holiday" in o || "#contacts" in o)) return true
        val n = name.lowercase()
        return SKIP_NAMES.any { it in n }
    }

    private val SKIP_NAMES = listOf("дни рождения", "дней рождения", "birthdays", "праздники", "holidays")

    /** Дни окна: с [today] − [BACK_DAYS] по [today] + [AHEAD_DAYS] включительно. */
    fun window(today: LocalDate): Pair<LocalDate, LocalDate> = today.minusDays(BACK_DAYS) to today.plusDays(AHEAD_DAYS)

    private val MOMENT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")

    /**
     * Событие присылки (поля — `norm_event` в `server/pravka_dela/cal.py`) или null: отклонённое, отменённое, праздник,
     * день рождения. Со временем — моменты ISO с поясом телефона; «весь день» Android хранит в UTC (полночь начала и
     * исключительная полночь конца) — дни берём в UTC, последний — включительно.
     */
    fun eventJson(e: Event, zone: ZoneId): JSONObject? {
        if (e.declined || e.canceled || skipCalendar(e.calendar, e.owner)) return null
        val end = maxOf(e.end, e.begin)
        val o = JSONObject()
            .put("id", "$ID_PREFIX${e.eventId}:${e.begin}")
            .put("title", e.title.trim())
            .put("location", e.location.trim())
            .put("busy", !e.free)
        if (e.allDay) {
            val a = Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate()
            val b = Instant.ofEpochMilli(maxOf(e.begin, end - 1)).atZone(ZoneOffset.UTC).toLocalDate()
            o.put("all_day", true).put("start_day", a.toString()).put("end_day", maxOf(a, b).toString())
        } else {
            o.put("all_day", false)
                .put("start", MOMENT.format(Instant.ofEpochMilli(e.begin).atZone(zone)))
                .put("end", MOMENT.format(Instant.ofEpochMilli(end).atZone(zone)))
        }
        return o
    }

    /** Операция `cal.put` на окно вокруг [today]: события по началу, без повторов id, не больше [EVENTS_MAX]. */
    fun putOp(events: List<Event>, today: LocalDate, zone: ZoneId): JSONObject {
        val (a, b) = window(today)
        val arr = JSONArray()
        val seen = HashSet<String>()
        for (e in events.sortedWith(compareBy<Event> { it.begin }.thenBy { it.eventId })) {
            val j = eventJson(e, zone) ?: continue
            if (!seen.add(j.getString("id"))) continue
            arr.put(j)
            if (arr.length() >= EVENTS_MAX) break
        }
        return JSONObject().put("op", "cal.put").put("from", a.toString()).put("to", b.toString()).put("events", arr)
    }

    /** Отпечаток присылки: то же окно и те же события — слать незачем (кроме освежения, см. `PhoneCalSync`). */
    fun fingerprint(op: JSONObject): String =
        op.optString("from") + "|" + op.optString("to") + "|" + op.optJSONArray("events")?.toString().orEmpty().hashCode()
}
