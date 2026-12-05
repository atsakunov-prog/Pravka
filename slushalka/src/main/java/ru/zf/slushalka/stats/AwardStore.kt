package ru.zf.slushalka.stats

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import ru.zf.slushalka.data.Store

/**
 * Какие ступени наград уже показаны плашкой - по человеку (профиль «кто
 * слушает»): сами награды считаются из журнала каждый раз, а поздравлять
 * дважды с одним и тем же нельзя.
 *
 * Первый счёт у человека - тихий: всё, что набежало задним числом до
 * появления наград, отмечается показанным без плашек. Иначе в первый же день
 * выехало бы два десятка поздравлений разом.
 */
class AwardStore(context: Context) {

    private val file = File(context.filesDir, "awards-seen.json")
    private val seen = HashMap<String, MutableSet<String>>()

    init {
        Store.readOrQuarantine(file) { text ->
            val root = JSONObject(text)
            root.keys().forEach { who ->
                val arr = root.optJSONArray(who) ?: return@forEach
                seen[who] = (0 until arr.length()).map { arr.getString(it) }.toMutableSet()
            }
        }
    }

    /**
     * Новые ступени из [awards]: каждая взятая ступень, которой ещё не
     * показывали. Первый раз у этого человека - пусто, а всё взятое
     * отмечается показанным.
     */
    @Synchronized
    fun fresh(who: String, awards: List<Awards.Award>): List<Awards.Award> {
        val key = who.ifBlank { "-" }
        val known = seen[key]
        val earned = awards.flatMap { a -> (1..a.level).map { a.key(it) } }
        if (known == null) {
            seen[key] = earned.toMutableSet()
            persist()
            return emptyList()
        }
        // Взятое давно - журнал другого устройства приехал позже, полка
        // поднялась и досчитала дослушанные книги - отмечается тихо: плашка
        // поздравляет с тем, что случилось только что, а не с прошлым месяцем.
        val now = System.currentTimeMillis()
        val out = ArrayList<Awards.Award>()
        var changed = false
        for (a in awards) {
            if (a.level <= 0 || a.key() in known) continue
            val at = a.earnedAt ?: 0L
            if (now - at > FRESH_MS) {
                for (l in 1..a.level) if (known.add(a.key(l))) changed = true
            } else {
                // Если разом взято несколько ступеней одного семейства,
                // поздравляем только с верхней.
                out += a
            }
        }
        if (changed) persist()
        return out
    }

    private companion object {
        /** Свежая ступень - взятая за последние двое суток. */
        const val FRESH_MS = 48 * 3600_000L
    }

    /** Показали (или смахнули) - больше не показывать эту и все ступени ниже. */
    @Synchronized
    fun markSeen(who: String, award: Awards.Award) {
        val key = who.ifBlank { "-" }
        val set = seen.getOrPut(key) { HashSet() }
        var changed = false
        for (l in 1..award.level) if (set.add(award.key(l))) changed = true
        if (changed) persist()
    }

    private fun persist() {
        val snapshot = JSONObject().apply {
            seen.forEach { (who, set) -> put(who, JSONArray().apply { set.sorted().forEach { put(it) } }) }
        }.toString()
        Store.post { Store.writeAtomic(file, snapshot) }
    }
}
