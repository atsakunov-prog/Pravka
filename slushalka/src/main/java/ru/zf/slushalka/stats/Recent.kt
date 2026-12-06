package ru.zf.slushalka.stats

/**
 * Сколько книгу на самом деле читали и слушали недавно - для «Читаю сейчас».
 *
 * 06.12.2026, первый шаг: «Читаю» шло по последнему касанию места, и книга,
 * открытая один раз на минуту, висела наверху. Владелец: «Нужно показывать те
 * книги, в которых я проводил больше всего времени за последние пару дней».
 *
 * 06.12.2026, второй шаг - средневзвешенное вместо окна в двое суток:
 * «если я за последние два дня читал больше SPQR, то она встанет выше, чем
 * если я последние там 3 дня читал даже больше другой книги… самым последним
 * дням выдаётся больше веса». Каждая минута весит вдвое меньше за каждые сутки
 * давности ([HALF_LIFE]): 40 минут за последние двое суток перевешивают
 * 80 минут трёх дней до того (примерно 20 против 8) - ту книгу, похоже, бросили.
 *
 * Время - активное время подходов журнала ([Session.activeMs]) со всех своих
 * устройств, своё и «Читаю детям» вместе. Кто первым - днём своя, вечером
 * детская - решает порядок полки (`Progress.nowOrder`), а не этот счёт.
 */
data class BookTime(
    /** За [WINDOW] как есть: читалась ли вообще - для «Читаю» или «Отложено». */
    val total: Long = 0,
    /** Те же миллисекунды, но каждая весит 0,5^(давность в сутках): порядок «Читаю». */
    val weight: Double = 0.0,
)

object Recent {
    private const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    const val TWO_DAYS = 2 * DAY

    /**
     * Сколько помнится чтение: дольше - книга в «Отложено», пока снова не
     * почитаешь. Десять дней, а не месяц (было до второго шага): книга,
     * брошенная на неделю с лишним, в «Читаю» не нужна, а та, что читается раз
     * в неделю, переживает паузу с запасом.
     */
    const val WINDOW = 10 * DAY

    /** Вес минуты падает вдвое за сутки. */
    const val HALF_LIFE = DAY

    /** Меньше этого за [WINDOW] - заглянул, а не читал: в «Читаю» не держит. */
    const val GLANCE_MS = 2 * 60_000L

    /**
     * Первое место по времени суток (`Progress.nowOrder`) достаётся своей книге,
     * только если её вес не меньше минуты: открытая на минуту вчера своя не
     * встанет днём выше детской, которую читали весь вечер.
     */
    const val LEAD_MS = 60_000.0

    /**
     * Вечер детской книги: с 21:00 до 5 утра. Владелец: «с детьми обычно я читаю
     * какую-то одну книгу, но открываю её после 9:00 вечера… в 9:00 вечера
     * будет вылезать книжка первая с детьми каждый день». По журналу так и есть:
     * детскую открывают в 21:35-23:00.
     */
    const val EVENING_FROM = 21
    const val EVENING_TO = 5

    fun of(sessions: List<Session>, now: Long): Map<String, BookTime> {
        val out = HashMap<String, BookTime>()
        for (s in sessions) {
            val a = s.activeMs
            if (a <= 0) continue
            val age = (now - s.endAt).coerceAtLeast(0)
            if (age > WINDOW) continue
            val t = out[s.bookId] ?: BookTime()
            out[s.bookId] = BookTime(
                total = t.total + a,
                weight = t.weight + a * Math.pow(0.5, age.toDouble() / HALF_LIFE),
            )
        }
        return out
    }

    /** Вечер ли сейчас по часам устройства - детская книга первой. */
    fun isEvening(hour: Int): Boolean = hour >= EVENING_FROM || hour < EVENING_TO

    fun isEvening(now: java.time.LocalTime = java.time.LocalTime.now()): Boolean = isEvening(now.hour)

    /** Через сколько миллисекунд вечер начнётся или кончится - полка перестроится сама. */
    fun msToSwitch(now: java.time.LocalTime = java.time.LocalTime.now()): Long {
        val next = if (isEvening(now)) EVENING_TO else EVENING_FROM
        val sec = now.toSecondOfDay().toLong()
        var until = next * 3600L - sec
        if (until <= 0) until += 24 * 3600L
        return until * 1000L + 1000L
    }
}
