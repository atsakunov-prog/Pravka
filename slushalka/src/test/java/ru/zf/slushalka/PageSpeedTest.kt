package ru.zf.slushalka

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.data.BookState
import ru.zf.slushalka.data.PositionSync
import ru.zf.slushalka.data.mergeStates
import ru.zf.slushalka.stats.Mode
import ru.zf.slushalka.stats.PageSpeed
import ru.zf.slushalka.stats.Session
import ru.zf.slushalka.stats.Stats

/**
 * Темп по страницам (06.12.2026): медиана по времени - сито, итог - сумма
 * знаков на сумму времени честных страниц. Листание и брошенные страницы не
 * делают из человека скорочтеца, тяжёлые страницы в прикидке остаются.
 */
class PageSpeedTest {

    /** [n] страниц по [chars] знаков, каждая за [sec] секунд. */
    private fun pages(h: Map<Int, PageSpeed.Bin>, n: Int, chars: Long, sec: Double): Map<Int, PageSpeed.Bin> {
        var out = h
        repeat(n) { out = PageSpeed.add(out, chars, (sec * 1000).toLong()) }
        return out
    }

    @Test
    fun flippingDoesNotMakeASpeedReader() {
        // 30 страниц по 1800 знаков за 72 секунды - 1500 знаков в минуту, 36 минут.
        var h = pages(emptyMap(), 30, 1800, 72.0)
        // Полистал в поисках места: 60 страниц по секунде.
        h = pages(h, 60, 1800, 1.0)
        assertEquals(1500.0, PageSpeed.pace(h, 10 * 60_000L)!!, 1.0)
        // По-старому, всё на всё, вышло бы почти 4000.
        val all = h.values.sumOf { it.chars } / (h.values.sumOf { it.ms } / 60_000.0)
        assertTrue(all > 3500)
    }

    @Test
    fun heavyPagesStayInTheForecast() {
        // Обычные страницы - 1500 зн./мин, а над шестью думал вдвое дольше.
        var h = pages(emptyMap(), 30, 1800, 72.0)
        h = pages(h, 6, 1800, 144.0)
        val pace = PageSpeed.pace(h, 10 * 60_000L)!!
        // Медиана сказала бы 1500, но время до конца книги - сумма страниц.
        assertEquals(36 * 1800 / ((30 * 72.0 + 6 * 144.0) / 60), pace, 1.0)
        assertTrue(pace < 1400)
    }

    @Test
    fun aPictureOrAThreeLineEndIsNotReading() {
        var h = pages(emptyMap(), 30, 1800, 72.0)
        // Страница с картинкой: 40 знаков за минуту.
        h = pages(h, 3, 40, 60.0)
        assertEquals(1500.0, PageSpeed.pace(h, 10 * 60_000L)!!, 1.0)
    }

    @Test
    fun tooLittleHonestReadingIsNoPace() {
        val h = pages(emptyMap(), 5, 1800, 72.0) // шесть минут
        assertNull(PageSpeed.pace(h, 10 * 60_000L))
        assertNull(PageSpeed.pace(emptyMap(), 10 * 60_000L))
    }

    @Test
    fun totalsPreferPagesAndSieveOldSessions() {
        val t = Stats.Totals()
        // Старые подходы (до 06.12.2026): честный - 20 минут по 1500, и
        // пролистанный - 26 тысяч знаков за полторы минуты.
        t.add(Session("b", Mode.READ, 0, 1, activeMs = 20 * 60_000L, chars = 30_000))
        t.add(Session("b", Mode.READ, 0, 1, activeMs = 90_000L, chars = 26_000))
        assertEquals(1500.0, t.readCpm()!!, 1.0)
        // Появились страницы - темп по ним, старое больше не в счёт.
        val h = pages(emptyMap(), 15, 1800, 54.0) // 2000 зн./мин, 13,5 мин
        t.add(Session("b", Mode.READ, 0, 1, activeMs = 15 * 60_000L, chars = 27_000, pages = h))
        assertEquals(2000.0, t.readCpm()!!, 1.0)
    }

    @Test
    fun pagesSurviveTheJournalFile() {
        val h = pages(emptyMap(), 3, 1800, 72.0)
        val s = Session("b", Mode.READ, 1, 2, activeMs = 216_000L, chars = 5400, pages = h)
        val back = Session.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(h, back.pages)
        // Подход нового журнала без перелистнутых страниц - пустая раскладка, не «старый».
        val empty = Session.fromJson(JSONObject(s.copy(pages = emptyMap()).toJson().toString()))
        assertEquals(emptyMap<Int, PageSpeed.Bin>(), empty.pages)
        // Старый журнал без поля - раскладки нет.
        val old = JSONObject(s.toJson().toString()).apply { remove("h") }
        assertNull(Session.fromJson(old).pages)
    }

    @Test
    fun kidsTransferChoiceTravelsWithTheMark() {
        val id = "Books/Жюль Верн - Вокруг света за восемьдесят дней"
        val tablet = BookState(id, readChar = 1000, readAt = 50, updatedAt = 50)
        val phone = BookState(id, readChar = 1000, readAt = 50, kids = true, kidsAt = 60, kidsMove = 1, updatedAt = 60)
        assertEquals(1, mergeStates(tablet, phone).first.kidsMove)
        val remote = PositionSync.parsePlaces(PositionSync.placesJson("саша", "pixel", mapOf(id to phone)))
        assertNotNull(remote)
        assertEquals(1, remote!!.states.getValue(id).kidsMove)
        // «Только дальше» - тоже доезжает.
        val forward = phone.copy(kidsMove = 2, kidsAt = 70)
        assertEquals(2, PositionSync.parsePlaces(PositionSync.placesJson("саша", "pixel", mapOf(id to forward)))!!.states.getValue(id).kidsMove)
    }
}
