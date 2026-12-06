package ru.zf.slushalka.stats

/**
 * Сколько книгу на самом деле читали и слушали недавно - для «Читаю сейчас»
 * (06.12.2026). До этого «Читаю» шло по последнему касанию места: книга,
 * открытая один раз на минуту, вставала наверх и висела там месяц, а та, что
 * читаешь каждый вечер, уезжала вниз. Владелец: «я просто один раз открыл и
 * всё… показывается каждый день с какой-то глупой настойчивостью. Нужно
 * показывать те книги, в которых я проводил больше всего времени за
 * последние пару дней».
 *
 * Время - активное время подходов журнала ([Session.activeMs]) со всех своих
 * устройств, своё и детское вместе: «Читаю детям» - тоже книга в работе.
 */
data class BookTime(
    /** За последние двое суток - как есть. */
    val twoDays: Long = 0,
    /** За последние 30 дней - как есть: читалась ли вообще. */
    val month: Long = 0,
    /** За 30 дней, но давнее весит меньше: двое суток - целиком, дальше вдвое за каждые три дня. */
    val faded: Double = 0.0,
)

object Recent {
    private const val HOUR = 3_600_000L
    const val TWO_DAYS = 48 * HOUR
    const val MONTH = 30 * 24 * HOUR
    private const val HALF = 72 * HOUR

    /** Меньше этого за двое суток - заглянул, а не читал: наверх не поднимает. */
    const val GLANCE_MS = 2 * 60_000L

    fun of(sessions: List<Session>, now: Long): Map<String, BookTime> {
        val out = HashMap<String, BookTime>()
        for (s in sessions) {
            val a = s.activeMs
            if (a <= 0) continue
            val age = (now - s.endAt).coerceAtLeast(0)
            if (age > MONTH) continue
            val w = if (age <= TWO_DAYS) 1.0 else Math.pow(0.5, (age - TWO_DAYS).toDouble() / HALF)
            val t = out[s.bookId] ?: BookTime()
            out[s.bookId] = t.copy(
                twoDays = t.twoDays + if (age <= TWO_DAYS) a else 0,
                month = t.month + a,
                faded = t.faded + a * w,
            )
        }
        return out
    }
}
