package ru.zf.slushalka.stats

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Награды за чтение - как в Duolingo, только про книги (05.12.2026, владелец:
 * «ачивки по скорости, объёму, количеству прочитанного»).
 *
 * Награда - это семейство ступеней: «Серия» на 3, 7, 14, 30... дней. Ступени
 * не хранятся, а считаются из журнала подходов и дочитанных книг каждый раз
 * заново - поэтому и задним числом, и одинаково на всех устройствах. Хранится
 * только «уже показывал» (`AwardStore`), чтобы плашка не выезжала дважды.
 *
 * Детское чтение - свои семейства по своим подходам ([Session.kids]): вслух
 * детям читают иначе, и смешивать это со своим чтением незачем.
 *
 * Чистый счёт, без Андроида.
 */
object Awards {

    /** Книга дочитана на 90% - она прочитана (05.12.2026, владелец), или отмечена рукой. */
    const val FINISHED_SHARE = 0.90

    /** Как показывать число ступени: страницы, часы, дни, разы, скорость. */
    enum class Unit { BOOKS, PAGES, HOURS, DAYS, MINUTES, PPH, RATE, TIMES }

    /**
     * Семейство: [id] - для «уже показывал» (вместе с номером ступени),
     * [glyph] - имя значка (`Glyphs` в интерфейсе), [steps] - пороги по
     * возрастанию, [what] - что за ступенью, одной фразой с числом.
     */
    class Family(
        val id: String,
        val title: String,
        val glyph: String,
        val unit: Unit,
        val steps: List<Double>,
        val kids: Boolean = false,
        val what: (Double) -> String,
    )

    /** Дочитанная книга: на 90% или отмечена рукой. [at] - когда дочитана. */
    data class Finished(
        val bookId: String,
        val at: Long,
        /** Объём в знаках; 0 - знаем только звук. */
        val chars: Long,
        val audioMs: Long,
        val kids: Boolean,
    ) {
        /** Объём страницами по 1000 знаков; у книги без текста - по длине записи. */
        val pages: Double
            get() = when {
                chars > 0 -> chars / Stats.PAGE_CHARS.toDouble()
                audioMs > 0 -> audioMs / 3_600_000.0 * Stats.AUDIO_CHARS_PER_HOUR / Stats.PAGE_CHARS
                else -> 0.0
            }
    }

    /**
     * Где семейство сейчас: [level] - сколько ступеней взято (0 - ни одной),
     * [value] - нынешнее число, [earnedAt] - когда взята последняя ступень.
     */
    data class Award(
        val family: Family,
        val level: Int,
        val value: Double,
        val earnedAt: Long?,
        /** Когда взята каждая ступень (по порядку), для «получено …». */
        val stepsAt: List<Long>,
    ) {
        val maxed: Boolean get() = level >= family.steps.size
        val next: Double? get() = family.steps.getOrNull(level)
        val current: Double? get() = family.steps.getOrNull(level - 1)
        /** Доля пути до следующей ступени: от прошлой ступени, а не от нуля. */
        val toNext: Float
            get() {
                val n = next ?: return 1f
                val from = current ?: 0.0
                return ((value - from) / (n - from)).toFloat().coerceIn(0f, 1f)
            }
        /** Ключ ступени для «уже показывал». */
        fun key(level: Int = this.level): String = "${family.id}:$level"
    }

    // --------------------------------------------------------------- семейства

    private fun days(n: Double) = n.toInt().let { "$it ${plural(it, "день", "дня", "дней")}" }
    private fun books(n: Double) = n.toInt().let { "$it ${plural(it, "книга", "книги", "книг")}" }
    private fun pages(n: Double) = n.toInt().let { "%,d".format(it).replace(',', ' ') + " стр." }
    private fun hours(n: Double) = n.toInt().let { "$it ${plural(it, "час", "часа", "часов")}" }
    private fun evenings(n: Double) = n.toInt().let { "$it ${plural(it, "вечер", "вечера", "вечеров")}" }
    private fun times(n: Double) = n.toInt().let { "$it ${plural(it, "раз", "раза", "раз")}" }
    private fun minutes(n: Double): String {
        val m = n.toInt()
        return if (m < 60) "$m мин" else if (m % 60 == 0) "${m / 60} ч" else "${m / 60} ч ${m % 60} мин"
    }
    private fun rate(n: Double) = "%.2f".format(n).trimEnd('0').trimEnd('.', ',') + "×"

    val OWN: List<Family> = listOf(
        Family("books", "Книги", "books", Unit.BOOKS, listOf(1.0, 3.0, 5.0, 10.0, 25.0, 50.0, 100.0, 250.0)) {
            if (it <= 1.0) "Первая дочитанная книга" else "Дочитано ${books(it)}"
        },
        Family("pages", "Страницы", "pages", Unit.PAGES, listOf(100.0, 500.0, 1000.0, 2500.0, 5000.0, 10000.0, 25000.0, 50000.0)) {
            "${pages(it)} глазами (страница - 1000 знаков)"
        },
        Family("streak", "Серия", "streak", Unit.DAYS, listOf(3.0, 7.0, 14.0, 30.0, 60.0, 100.0, 200.0, 365.0)) {
            "${days(it)} подряд с книгой"
        },
        Family("days", "Дни с книгой", "days", Unit.DAYS, listOf(7.0, 30.0, 60.0, 100.0, 200.0, 365.0, 500.0, 1000.0)) {
            "${days(it)} с книгой всего"
        },
        Family("read_hours", "Часы с текстом", "read", Unit.HOURS, listOf(1.0, 5.0, 10.0, 25.0, 50.0, 100.0, 250.0, 500.0)) {
            "${hours(it)} чтения глазами"
        },
        Family("listen_hours", "Часы в наушниках", "listen", Unit.HOURS, listOf(1.0, 5.0, 10.0, 25.0, 50.0, 100.0, 250.0, 500.0)) {
            "${hours(it)} слушания"
        },
        Family("speed", "Скорость", "speed", Unit.PPH, listOf(60.0, 90.0, 120.0, 150.0, 180.0)) {
            "${it.toInt()} стр. в час за подход от четверти часа"
        },
        Family("listen_speed", "Темп", "tempo", Unit.RATE, listOf(1.25, 1.5, 1.75, 2.0)) {
            "Полчаса подряд на ${rate(it)}"
        },
        Family("day_volume", "Запоем", "flame", Unit.PAGES, listOf(25.0, 50.0, 100.0, 200.0)) {
            "${pages(it)} глазами за один день"
        },
        Family("marathon", "Марафон", "timer", Unit.MINUTES, listOf(30.0, 60.0, 120.0, 180.0, 300.0)) {
            "${minutes(it)} с книгой за один подход"
        },
        Family("big_book", "Толстяк", "brick", Unit.PAGES, listOf(300.0, 600.0, 1000.0, 2000.0)) {
            "Дочитана книга от ${pages(it)}"
        },
        Family("night", "Сова", "night", Unit.TIMES, listOf(1.0, 10.0, 50.0, 100.0)) {
            "С книгой после полуночи - ${times(it)}"
        },
        Family("morning", "Жаворонок", "morning", Unit.TIMES, listOf(1.0, 10.0, 50.0, 100.0)) {
            "С книгой до восьми утра - ${times(it)}"
        },
    )

    val KIDS: List<Family> = listOf(
        Family("kids_books", "Книги детям", "books", Unit.BOOKS, listOf(1.0, 3.0, 5.0, 10.0, 25.0, 50.0, 100.0), kids = true) {
            if (it <= 1.0) "Первая книга, прочитанная детям" else "Детям прочитано ${books(it)}"
        },
        Family("kids_evenings", "Вечера с книгой", "night", Unit.DAYS, listOf(1.0, 7.0, 30.0, 100.0, 200.0, 365.0), kids = true) {
            if (it <= 1.0) "Первый вечер с книгой детям" else "${evenings(it)} с чтением детям"
        },
        Family("kids_streak", "Вечер за вечером", "streak", Unit.DAYS, listOf(3.0, 7.0, 14.0, 30.0, 60.0, 100.0), kids = true) {
            "${evenings(it)} подряд читаем детям"
        },
        Family("kids_pages", "Страницы вслух", "pages", Unit.PAGES, listOf(50.0, 200.0, 500.0, 1000.0, 2500.0, 5000.0), kids = true) {
            "${pages(it)} детям вслух"
        },
        Family("kids_hours", "Часы вслух", "read", Unit.HOURS, listOf(1.0, 5.0, 10.0, 25.0, 50.0, 100.0), kids = true) {
            "${hours(it)} чтения детям"
        },
        Family("kids_marathon", "Ещё главу!", "timer", Unit.MINUTES, listOf(30.0, 45.0, 60.0, 90.0), kids = true) {
            "${minutes(it)} детям за один вечер подряд"
        },
    )

    // -------------------------------------------------------------------- счёт

    /** Подход длиннее этого годится в скорость: на пяти минутах темп случаен. */
    private const val SPEED_MIN_MS = 15 * 60_000L
    private const val TEMPO_MIN_MS = 30 * 60_000L
    /**
     * Выше этого - не чтение, а пролистывание: 5000 знаков в минуту (300
     * страниц в час) не читает почти никто, а листать можно сколько угодно.
     */
    private const val MAX_CPM = 5000.0
    private const val MAX_RATE = 3.5
    /** Вечер детям засчитывается от пяти минут: одна страница перед сном - тоже вечер, но не случайный тап. */
    private const val KIDS_EVENING_MS = 5 * 60_000L

    /**
     * Где каждое семейство: [sessions] - подходы своего вида (свои или
     * детские, уже отобранные), [finished] - дочитанные книги того же вида.
     */
    fun compute(
        sessions: List<Session>,
        finished: List<Finished>,
        kids: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Award> {
        val families = if (kids) KIDS else OWN
        val ordered = sessions.sortedBy { it.startAt }
        val report = Stats.report(ordered, zone = zone)
        val days = report.days
        fun noon(d: LocalDate): Long = d.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        /** Растущая лента (время, значение) - ступени берутся по первому достижению порога. */
        fun award(f: Family, timeline: List<Pair<Long, Double>>): Award {
            val at = ArrayList<Long>()
            var value = 0.0
            for ((t, v) in timeline) {
                value = maxOf(value, v)
                while (at.size < f.steps.size && value >= f.steps[at.size] - 1e-9) at += t
            }
            return Award(f, at.size, value, at.lastOrNull(), at)
        }

        /** Нарастающий итог по дням. */
        fun cumulative(pick: (Stats.Totals) -> Double): List<Pair<Long, Double>> {
            var sum = 0.0
            return days.map { (d, t) -> sum += pick(t); noon(d) to sum }
        }

        /** Лучшая серия дней подряд, где [counts] - день засчитан. */
        fun streaks(counts: (Stats.Totals) -> Boolean): List<Pair<Long, Double>> {
            val out = ArrayList<Pair<Long, Double>>()
            var run = 0
            var prev: LocalDate? = null
            for ((d, t) in days) {
                if (!counts(t)) continue
                run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
                prev = d
                out += noon(d) to run.toDouble()
            }
            return out
        }

        fun count(counts: (Stats.Totals) -> Boolean): List<Pair<Long, Double>> {
            var n = 0
            return days.mapNotNull { (d, t) -> if (counts(t)) noon(d) to (++n).toDouble() else null }
        }

        fun hourOf(at: Long): Int = Instant.ofEpochMilli(at).atZone(zone).hour

        val done = finished.sortedBy { it.at }
        return families.map { f ->
            when (f.id) {
                "books", "kids_books" -> award(f, done.mapIndexed { i, b -> b.at to (i + 1).toDouble() })
                "pages" -> award(f, cumulative { it.readPages })
                "kids_pages" -> award(f, cumulative { it.pages + it.coveredMs / 3_600_000.0 * Stats.AUDIO_CHARS_PER_HOUR / Stats.PAGE_CHARS })
                "streak" -> award(f, streaks { it.activeMs >= Stats.DAY_COUNTS_MS })
                "kids_streak" -> award(f, streaks { it.activeMs >= KIDS_EVENING_MS })
                "days" -> award(f, count { it.activeMs >= Stats.DAY_COUNTS_MS })
                "kids_evenings" -> award(f, count { it.activeMs >= KIDS_EVENING_MS })
                "read_hours" -> award(f, cumulative { it.readMs / 3_600_000.0 })
                "listen_hours" -> award(f, cumulative { it.listenMs / 3_600_000.0 })
                "kids_hours" -> award(f, cumulative { it.activeMs / 3_600_000.0 })
                "speed" -> award(f, ordered.mapNotNull { s ->
                    if (s.mode != Mode.READ || s.activeMs < SPEED_MIN_MS || s.chars <= 0) return@mapNotNull null
                    // С 06.12.2026 - по страницам подхода, без пролистанных.
                    val cpm = when (val p = s.pages) {
                        null -> s.chars / (s.activeMs / 60_000.0)
                        else -> PageSpeed.pace(p, 10 * 60_000L) ?: return@mapNotNull null
                    }
                    if (cpm > MAX_CPM) null else s.endAt to cpm * 60 / Stats.PAGE_CHARS
                })
                "listen_speed" -> award(f, ordered.mapNotNull { s ->
                    if (s.mode != Mode.LISTEN || s.activeMs < TEMPO_MIN_MS || s.coveredMs <= 0) return@mapNotNull null
                    val r = s.coveredMs.toDouble() / s.activeMs
                    if (r > MAX_RATE) null else s.endAt to r
                })
                "day_volume" -> award(f, days.map { (d, t) -> noon(d) to t.readPages })
                "marathon", "kids_marathon" -> award(f, ordered.map { it.endAt to it.activeMs / 60_000.0 })
                "big_book" -> award(f, done.map { it.at to it.pages })
                "night" -> {
                    var n = 0
                    award(f, ordered.mapNotNull { s ->
                        if (s.activeMs >= 5 * 60_000L && hourOf(s.startAt) < Stats.DAY_START_HOUR) s.startAt to (++n).toDouble() else null
                    })
                }
                "morning" -> {
                    var n = 0
                    award(f, ordered.mapNotNull { s ->
                        if (s.activeMs >= 5 * 60_000L && hourOf(s.startAt) in 5..7) s.startAt to (++n).toDouble() else null
                    })
                }
                else -> Award(f, 0, 0.0, null, emptyList())
            }
        }
    }

    /** Подпись ступени: «Серия · 3» - номер ступени римскими, как у медалей. */
    fun roman(n: Int): String {
        val table = listOf(10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
        var x = n
        val sb = StringBuilder()
        for ((v, r) in table) while (x >= v) { sb.append(r); x -= v }
        return sb.toString()
    }

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val m10 = n % 10
        val m100 = n % 100
        return when {
            m10 == 1 && m100 != 11 -> one
            m10 in 2..4 && m100 !in 12..14 -> few
            else -> many
        }
    }
}
