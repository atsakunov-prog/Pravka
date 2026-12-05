package ru.zf.slushalka.data

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Сколько страниц в книге у читалки этого устройства (05.12.2026): читалка
 * разбивает книгу целиком (`WholeBook`) и записывает сюда число страниц, а
 * полка, виджет и строки «стр. N» считают номер в той же мерке. Иначе в
 * читалке «стр. 46 из 380», а на полке - «стр. 20 из 160» по машинописным
 * страницам в 1800 знаков.
 *
 * Своё у каждого устройства: страница телефона и страница читалки разные.
 * Пока книгу не открывали - по 1800 знаков, как было.
 */
object PageCounts {

    private var file: File? = null
    /** Ключ книги - [страниц, знаков в тексте, когда разбита]. */
    private val map = HashMap<String, LongArray>()

    fun init(context: Context) {
        val f = File(context.filesDir, "page-counts.json")
        file = f
        Store.readOrQuarantine(f) { text ->
            val root = JSONObject(text)
            synchronized(map) {
                root.keys().forEach { id ->
                    val a = root.optJSONArray(id) ?: return@forEach
                    if (a.length() >= 2) map[id] = longArrayOf(a.optLong(0), a.optLong(1), a.optLong(2))
                }
            }
        }
    }

    /** Читалка разбила книгу: [pages] страниц на [chars] знаков. */
    fun put(bookId: String, pages: Int, chars: Int) {
        if (pages <= 0 || chars <= 0) return
        val snapshot = synchronized(map) {
            val old = map[bookId]
            if (old != null && old[0] == pages.toLong() && old[1] == chars.toLong()) return
            map[bookId] = longArrayOf(pages.toLong(), chars.toLong(), System.currentTimeMillis())
            // Сотня последних книг: дальше старое уступает.
            if (map.size > 120) {
                map.entries.sortedBy { it.value[2] }.take(map.size - 100).forEach { map.remove(it.key) }
            }
            JSONObject().apply {
                map.forEach { (id, v) -> put(id, JSONArray().put(v[0]).put(v[1]).put(v[2])) }
            }.toString()
        }
        val f = file ?: return
        Store.post { Store.writeAtomic(f, snapshot) }
    }

    /**
     * Страница места [readChar] и всего страниц в мерке читалки; всего - null,
     * если длина текста неизвестна.
     */
    fun pageOf(bookId: String, readChar: Int, textChars: Int): Pair<Int, Int?> {
        val known = synchronized(map) { map[bookId] }
        if (known != null && known[0] > 0 && known[1] > 0) {
            val pages = known[0].toInt()
            val chars = known[1]
            val page = (readChar.coerceAtLeast(0).toLong() * pages / chars + 1).toInt().coerceIn(1, pages)
            return page to pages
        }
        val page = readChar.coerceAtLeast(0) / Settings.PAGE_CHARS + 1
        return page to (if (textChars > 0) textChars / Settings.PAGE_CHARS + 1 else null)
    }

    /** «стр. 46 из 380» / «стр. 46». */
    fun label(bookId: String, readChar: Int, textChars: Int): String {
        val (page, total) = pageOf(bookId, readChar, textChars)
        return "стр. $page" + (total?.let { " из $it" } ?: "")
    }
}
