package ru.zf.slushalka.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ru.zf.slushalka.BuildConfig
import ru.zf.slushalka.text.Block

/**
 * Вся книга страницами - ради честных номеров (05.12.2026, владелец:
 * «перелистываю страницу - и она меняется на +1, а то сейчас раз в 2-3
 * листания»).
 *
 * Читалка режет на страницы только окно вокруг места: так книга открывается
 * сразу. Но из окна не узнать, какая это страница по счёту, - номер
 * прикидывался делением знаков на среднюю страницу, и на коротких страницах
 * (диалог, конец главы) он стоял, а потом прыгал через один. Здесь та же
 * разбивка (`Paginator`) проходит книгу целиком в фоне своим измерителем
 * текста, и номер - это просто место страницы в списке, а «из» - их число.
 *
 * Разбивка зависит от всего, что меняет строку: ширина и высота полосы,
 * шрифт, кегль, интерлиньяж, отбивки, капитель, заголовки, типограф. Всё это -
 * в ключе ([keyOf]); цвет - нет, иначе вечерняя бумага пересчитывала бы
 * книгу. Готовая разбивка ложится на диск (`cache/whole`): второе открытие
 * книги - с номерами сразу, без пересчёта и без перескока полосы.
 */
internal object WholeBook {

    /** Последняя разбивка в памяти: вернулся в книгу - номера уже есть. */
    @Volatile private var memo: Pair<String, List<Page>>? = null

    private const val MAGIC = 0x57484231 // "WHB1"
    /**
     * Версия правил разбивки: поменялся `Paginator` - старые разбивки с диска
     * не годятся, даже если сборка та же (05.12.2026: строка, выросшая при
     * отрезании, больше не встаёт на страницу).
     */
    private const val RULES = 2
    private const val KEEP_FILES = 40

    /**
     * Ключ разбивки. Заголовки и первые абзацы глав (без отступа) снимаются
     * значениями по всем блокам: правила их выбора живут в читалке лямбдами,
     * и сравнить лямбды нельзя, а их ответы - можно.
     */
    fun keyOf(
        bookId: String,
        blocks: List<Block>,
        widthPx: Int,
        heightPx: Int,
        style: TextStyle,
        contStyle: TextStyle,
        headingStyle: TextStyle,
        gapPx: Int,
        headingTopPx: Int,
        headingGapPx: Int,
        lineHeightPx: Int,
        smallCaps: Boolean,
        density: Density,
        isHeading: (Block) -> Boolean,
        noIndent: (Int) -> Boolean,
    ): String {
        var h = 17L
        fun mix(x: Long) { h = h * 1_000_003L xor x }
        for (b in blocks) {
            mix(b.start.toLong())
            mix(b.text.length.toLong())
            mix(b.text.hashCode().toLong())
            mix(if (b.picture != null) 1 else 0)
            mix(if (isHeading(b)) 2 else 0)
            mix(if (noIndent(b.start)) 3 else 0)
        }
        val raw = listOf(
            BuildConfig.VERSION_CODE, RULES, bookId, blocks.size, h,
            // Язык телефона: по нему Android переносит слова, а переносы
            // меняют число строк. Сменил язык - разбивка с диска не годится
            // (05.12.2026: на эмуляторе разбивка, посчитанная по-английски,
            // без переносов, досталась русскому).
            android.os.LocaleList.getDefault().toLanguageTags(),
            widthPx, heightPx, gapPx, headingTopPx, headingGapPx, lineHeightPx, smallCaps,
            density.density, density.fontScale,
            shape(style), shape(contStyle), shape(headingStyle),
        ).joinToString("|")
        val md = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return md.joinToString("") { "%02x".format(it) }
    }

    /** Стиль без цвета: только то, что меняет размеры строк. */
    private fun shape(s: TextStyle): Int =
        s.copy(color = Color.Unspecified, background = Color.Unspecified, shadow = null, textDecoration = null).hashCode()

    /** Готовая разбивка: из памяти или с диска; null - считать. */
    suspend fun cached(context: Context, key: String, blocks: List<Block>): List<Page>? {
        memo?.takeIf { it.first == key }?.let { return it.second }
        return withContext(Dispatchers.IO) {
            val f = fileOf(context, key)
            if (!f.exists()) return@withContext null
            runCatching { decode(f.readBytes(), blocks) }.getOrNull()?.also {
                memo = key to it
                f.setLastModified(System.currentTimeMillis())
            }
        }
    }

    /**
     * Посчитать книгу целиком. Свой измеритель текста: общий из композиции
     * живёт на главном потоке, а этот - на фоне; кэш у измерителя не
     * потокобезопасен, делить его нельзя.
     */
    suspend fun paginate(
        context: Context,
        key: String,
        blocks: List<Block>,
        fonts: FontFamily.Resolver,
        density: Density,
        direction: LayoutDirection,
        style: TextStyle,
        contStyle: TextStyle,
        headingStyle: TextStyle,
        isHeading: (Block) -> Boolean,
        noIndent: (Int) -> Boolean,
        annotate: (text: String, opens: Boolean) -> AnnotatedString,
        widthPx: Int,
        heightPx: Int,
        gapPx: Int,
        headingTopPx: Int,
        headingGapPx: Int,
        lineHeightPx: Int,
    ): List<Page> = withContext(Dispatchers.Default) {
        val ctx = coroutineContext
        val measurer = TextMeasurer(fonts, density, direction, 16)
        val pages = Paginator.paginate(
            blocks = blocks,
            range = blocks.indices,
            measurer = measurer,
            style = style,
            contStyle = contStyle,
            headingStyle = headingStyle,
            isHeading = isHeading,
            noIndent = noIndent,
            annotate = annotate,
            widthPx = widthPx,
            heightPx = heightPx,
            gapPx = gapPx,
            headingTopPx = headingTopPx,
            headingGapPx = headingGapPx,
            lineHeightPx = lineHeightPx,
            checkpoint = { ctx.ensureActive() },
        )
        memo = key to pages
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "whole").apply { mkdirs() }
                val tmp = File(dir, "$key.part")
                tmp.writeBytes(encode(pages))
                tmp.renameTo(File(dir, "$key.bin"))
                // Старые разбивки - прочь: по одной на книгу и вид, держим последние.
                dir.listFiles { f -> f.name.endsWith(".bin") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(KEEP_FILES)
                    ?.forEach { it.delete() }
            }
        }
        pages
    }

    private fun fileOf(context: Context, key: String) = File(File(context.cacheDir, "whole"), "$key.bin")

    /**
     * На диске - только числа: начало страницы, остаток места и куски
     * (откуда, сколько знаков, флаги). Текст кусков берётся из блоков книги
     * при чтении, он и так в памяти.
     */
    private fun encode(pages: List<Page>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(pages.size)
            for (p in pages) {
                out.writeInt(p.startChar)
                out.writeInt(p.slack)
                out.writeInt(p.pieces.size)
                for (c in p.pieces) {
                    out.writeInt(c.start)
                    out.writeInt(c.text.length)
                    var flags = 0
                    if (c.head) flags = flags or 1
                    if (c.heading) flags = flags or 2
                    if (c.picture != null) flags = flags or 4
                    out.writeByte(flags)
                }
            }
        }
        return bytes.toByteArray()
    }

    private fun decode(data: ByteArray, blocks: List<Block>): List<Page>? {
        val starts = IntArray(blocks.size) { blocks[it].start }
        fun blockAt(pos: Int): Block? {
            var lo = 0
            var hi = starts.size - 1
            var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (starts[mid] <= pos) { found = mid; lo = mid + 1 } else hi = mid - 1
            }
            return blocks.getOrNull(found)
        }
        DataInputStream(data.inputStream()).use { inp ->
            if (inp.readInt() != MAGIC) return null
            val n = inp.readInt()
            if (n <= 0 || n > 200_000) return null
            val pages = ArrayList<Page>(n)
            repeat(n) {
                val start = inp.readInt()
                val slack = inp.readInt()
                val count = inp.readInt()
                if (count < 0 || count > 10_000) return null
                val pieces = ArrayList<PagePiece>(count)
                repeat(count) {
                    val at = inp.readInt()
                    val len = inp.readInt()
                    val flags = inp.readByte().toInt()
                    val b = blockAt(at) ?: return null
                    if (flags and 4 != 0) {
                        val pic = b.picture?.takeIf { b.start == at } ?: return null
                        pieces += PagePiece("", pic, at)
                    } else {
                        val from = at - b.start
                        if (from < 0 || len < 0 || from + len > b.text.length) return null
                        pieces += PagePiece(b.text.substring(from, from + len), null, at, flags and 1 != 0, flags and 2 != 0)
                    }
                }
                pages += Page(start, pieces, slack)
            }
            return pages
        }
    }

    /** Номер страницы с этим знаком в разбивке: двоичный поиск, книга в тысячу страниц. */
    fun indexOf(pages: List<Page>, charOffset: Int): Int {
        var lo = 0
        var hi = pages.size - 1
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (pages[mid].startChar <= charOffset) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }
}
