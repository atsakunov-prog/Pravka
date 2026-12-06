package ru.zf.slushalka.stats

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import org.json.JSONArray

/**
 * Темп чтения по страницам (06.12.2026, владелец: «ты считаешь постоянно
 * среднюю? ... и считаешь медиану. Или как ты считаешь правильно»).
 *
 * Раньше темп был суммой знаков на сумму времени подходов, и в него шло всё.
 * Пролистал книгу в поисках места - «прочитал» 26 тысяч знаков за 15 секунд
 * (в журнале владельца один такой подход дал 105 тысяч знаков в минуту, за всё
 * время вышло 4700 - втрое быстрее настоящего). Страница, висевшая дольше четырёх
 * минут, теряла время, но не знаки - и тоже завышала.
 *
 * Теперь журнал помнит скорость каждой перелистнутой страницы - не списком
 * (тысячи страниц в месяц), а раскладкой по полосам скорости шагом в 10 %:
 * сколько знаков и сколько времени пришлось на каждую полосу. Темп из неё -
 * «медиана как сито, среднее как итог»:
 *
 * - Медиана по времени, а не по числу страниц: листание даёт десятки страниц
 *   за секунды, и медиана по страницам уехала бы в него. По времени она
 *   значит «половину времени читал медленнее, половину быстрее».
 * - Страницы быстрее медианы в [FAST] раза - листание, медленнее в [SLOW] -
 *   картинка, конец главы в три строки, отвлёкся: их нет в счёте.
 * - Остальное - сумма знаков на сумму времени. Не сама медиана: время до конца
 *   книги - это сумма времени страниц, и в нём есть тяжёлые страницы, над
 *   которыми думал. Медиана их выбросила бы, и прикидка «сколько осталось»
 *   вышла бы бодрее жизни.
 */
object PageSpeed {

    /** Полоса k - от 100·1,1^k до 100·1,1^(k+1) знаков в минуту. */
    private const val BASE = 100.0
    private val STEP = ln(1.1)
    private const val TOP = 120

    /** Быстрее медианы во столько раз - листание, а не чтение. */
    const val FAST = 2.5

    /** Медленнее медианы во столько раз - страницу не читали, а держали. */
    const val SLOW = 4.0

    /** Знаки и время одной полосы скорости. */
    data class Bin(val chars: Long, val ms: Long)

    fun bandOf(cpm: Double): Int = floor(ln(maxOf(cpm, BASE) / BASE) / STEP).toInt().coerceIn(0, TOP)

    /** Середина полосы, знаков в минуту. */
    fun cpmOf(band: Int): Double = BASE * exp((band + 0.5) * STEP)

    /** Добавить перелистнутую страницу: [chars] знаков за [ms] миллисекунд. */
    fun add(h: Map<Int, Bin>, chars: Long, ms: Long): Map<Int, Bin> {
        if (chars <= 0 || ms <= 0) return h
        val k = bandOf(chars / (ms / 60_000.0))
        val old = h[k]
        val out = HashMap(h)
        out[k] = Bin((old?.chars ?: 0L) + chars, (old?.ms ?: 0L) + ms)
        return out
    }

    /** Сложить раскладки; [frac] - доля подхода, когда он делится между сутками. */
    fun merge(into: MutableMap<Int, Bin>, h: Map<Int, Bin>, frac: Double = 1.0) {
        for ((k, b) in h) {
            val old = into[k]
            into[k] = Bin((old?.chars ?: 0L) + (b.chars * frac).toLong(), (old?.ms ?: 0L) + (b.ms * frac).toLong())
        }
    }

    /** Темп, знаков в минуту; null - честного чтения в раскладке меньше [minMs]. */
    fun pace(h: Map<Int, Bin>, minMs: Long): Double? {
        val total = h.values.sumOf { it.ms }
        if (total <= 0 || total < minMs) return null
        var acc = 0L
        var median = -1
        for (k in h.keys.sorted()) {
            acc += h.getValue(k).ms
            if (acc * 2 >= total) {
                median = k
                break
            }
        }
        if (median < 0) return null
        val m = cpmOf(median)
        var chars = 0L
        var ms = 0L
        for ((k, b) in h) {
            val v = cpmOf(k)
            if (v <= m * FAST && v >= m / SLOW) {
                chars += b.chars
                ms += b.ms
            }
        }
        if (ms <= 0 || ms < minMs || chars <= 0) return null
        return chars / (ms / 60_000.0)
    }

    /** На диск - тройками [полоса, знаки, мс], только непустые. */
    fun toJson(h: Map<Int, Bin>): JSONArray = JSONArray().apply {
        h.keys.sorted().forEach { k ->
            val b = h.getValue(k)
            put(JSONArray().put(k).put(b.chars).put(b.ms))
        }
    }

    fun fromJson(a: JSONArray): Map<Int, Bin> {
        val out = HashMap<Int, Bin>()
        for (i in 0 until a.length()) {
            val t = a.optJSONArray(i) ?: continue
            if (t.length() < 3) continue
            val k = t.optInt(0, -1)
            if (k !in 0..TOP) continue
            out[k] = Bin(t.optLong(1), t.optLong(2))
        }
        return out
    }
}
