package ru.zf.slushalka.data

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import ru.zf.slushalka.text.Alignment
import ru.zf.slushalka.text.Anchor

/** Куда возвращаться: снимок позиции с временем, когда он был сделан. */
data class Mark(val absMs: Long, val at: Long)

data class BookState(
    val bookId: String,
    val fileIndex: Int = 0,
    /** Позиция внутри файла. */
    val posMs: Long = 0,
    /** Она же от начала книги: по ней считаются проценты и место в тексте. */
    val absMs: Long = 0,
    val updatedAt: Long = 0,
    /** 0 - берётся общая скорость из настроек. */
    val speed: Float = 0f,
    val anchors: List<Anchor> = emptyList(),
    /** Последние места: если позиция всё-таки собьётся, есть куда вернуться. */
    val history: List<Mark> = emptyList(),
    val listenedMs: Long = 0,
    val finished: Boolean = false,
    /** Где остановились глазами. -1 - читалку в этой книге ещё не открывали. */
    val readChar: Int = -1,
    /**
     * Длина текста книги в знаках, как её видела читалка. Нужна полке: без
     * неё у книги без записи не посчитать, сколько прочитано, - текст на
     * полке не разбирают, это долго.
     */
    val textChars: Int = 0,
    /**
     * Когда место в записи поставлено слушанием (или рукой в плеере). Не
     * трогается, когда запись лишь подтянули к странице: так видно, что было
     * позже - слушали или читали, - и книга открывается там, где остановился
     * последним, а не там, куда её довела арифметика пересчёта.
     */
    val listenAt: Long = 0,
    /** Когда место чтения поставлено чтением: листанием или озвучкой. */
    val readAt: Long = 0,
    /**
     * Когда книгу отложили рукой (29.11.2026, «Отложено» на полке). Книга
     * отложена, пока её не тронули позже: открыл, послушал, полистал - и она
     * сама вернулась в «Читаю сейчас», снимать отметку не нужно.
     */
    val shelvedAt: Long = 0,
    /**
     * «Читаю детям» (05.12.2026, владелец: «если я читаю детям, это идёт в
     * отдельную статистику»): всё чтение и слушание этой книги - в детский
     * журнал, его темп - в прикидки этой книги. [kidsAt] - когда отметку
     * ставили или снимали: по нему она едет между устройствами.
     */
    val kids: Boolean = false,
    val kidsAt: Long = 0,
    /**
     * Что сделали с прошлым, когда ставили отметку (06.12.2026): 1 - перенесли
     * в детскую (или обратно), 2 - «только дальше», 0 - отметка старше, выбор
     * не записан. Едет вместе с отметкой: другое устройство переносит свои
     * подходы так же - иначе вечера, читанные детям с планшета, оставались
     * своим чтением, хотя на телефоне их перенесли.
     */
    val kidsMove: Int = 0,
    /**
     * Закладка «остановился здесь» (06.12.2026, владелец: «закладка - это
     * место, на котором я остановился, потому что иногда открываешь страницу
     * и начинаешь искать, вспоминать, где же ты остановился»): знак слова, у
     * которого стоит красный курсор с шариком; -1 - закладки нет. Пока она
     * стоит, место чтения - она: листать назад можно, место не уйдёт. Дочитал
     * дальше её страницы - глазами или голосом - и она снята: остановился уже
     * не там. Одна на книгу: поставил в другом месте - в старом её нет.
     * [stopAt] - когда поставили или сняли: по нему она едет между устройствами.
     */
    val stopChar: Int = -1,
    val stopAt: Long = 0,
) {
    /** Отложена рукой и с тех пор не тронута. */
    val shelved: Boolean get() = shelvedAt > 0 && shelvedAt >= maxOf(listenAt, readAt)
    /** Слушали позже, чем читали: место в записи главнее места в тексте. */
    val listenedLast: Boolean get() = listenAt > readAt
    /** Доля прочитанного глазами; 0 - не открывали или длина неизвестна. */
    val readShare: Float
        get() = if (textChars > 0 && readChar > 0) (readChar.toFloat() / textChars).coerceIn(0f, 1f) else 0f

    fun toJson(): JSONObject = JSONObject()
        .put("file", fileIndex)
        .put("pos", posMs)
        .put("abs", absMs)
        .put("at", updatedAt)
        .put("speed", speed.toDouble())
        .put("anchors", Alignment.listToJson(anchors))
        .put("listened", listenedMs)
        .put("finished", finished)
        .put("read", readChar)
        .put("chars", textChars)
        .put("listenAt", listenAt)
        .put("readAt", readAt)
        .put("shelved", shelvedAt)
        .put("kids", kids)
        .put("kidsAt", kidsAt)
        .put("kidsMove", kidsMove)
        .put("stop", stopChar)
        .put("stopAt", stopAt)
        .put("history", JSONArray().apply {
            history.forEach { put(JSONObject().put("abs", it.absMs).put("at", it.at)) }
        })

    companion object {
        fun fromJson(id: String, o: JSONObject): BookState {
            val h = o.optJSONArray("history") ?: JSONArray()
            return BookState(
                bookId = id,
                fileIndex = o.optInt("file"),
                posMs = o.optLong("pos"),
                absMs = o.optLong("abs"),
                updatedAt = o.optLong("at"),
                speed = o.optDouble("speed", 0.0).toFloat(),
                anchors = Alignment.listFromJson(o.optJSONArray("anchors")),
                listenedMs = o.optLong("listened"),
                finished = o.optBoolean("finished"),
                readChar = o.optInt("read", -1),
                textChars = o.optInt("chars"),
                // Позиции до 03.10 знали одно время на оба места: оно и
                // становится временем каждого.
                listenAt = o.optLong("listenAt", o.optLong("at")),
                readAt = o.optLong("readAt", if (o.optInt("read", -1) >= 0) o.optLong("at") else 0L),
                shelvedAt = o.optLong("shelved"),
                kids = o.optBoolean("kids"),
                kidsAt = o.optLong("kidsAt"),
                kidsMove = o.optInt("kidsMove"),
                stopChar = o.optInt("stop", -1),
                stopAt = o.optLong("stopAt"),
                history = (0 until h.length()).map {
                    val m = h.getJSONObject(it)
                    Mark(m.optLong("abs"), m.optLong("at"))
                },
            )
        }
    }
}

/** Что изменило слияние: место в записи, место чтения или ничего. */
data class Merged(val listen: Boolean, val read: Boolean, val before: BookState) {
    val any: Boolean get() = listen || read
}

/**
 * Слить своё место с другого устройства - каждое место по своему времени:
 * слушал позже на планшете - место в записи оттуда, читал позже здесь -
 * место чтения здешнее. Раньше было одно время на оба места, и чтение на
 * одном устройстве затирало слушание на другом. Отметки «я тут» и история -
 * хозяйство этого телефона, они не едут. Старый файл без места чтения (-1)
 * своё место не стирает. «Дочитано» едет вместе с более свежим временем.
 */
fun mergeStates(local: BookState, remote: BookState): Pair<BookState, Merged> {
    val listen = remote.listenAt > local.listenAt
    val read = remote.readChar >= 0 && remote.readAt > local.readAt
    val finishedNews = remote.updatedAt > local.updatedAt && remote.finished != local.finished
    val shelvedNews = remote.shelvedAt > local.shelvedAt
    val kidsNews = remote.kidsAt > local.kidsAt
    val stopNews = remote.stopAt > local.stopAt
    if (!listen && !read && !finishedNews && !shelvedNews && !kidsNews && !stopNews) return local to Merged(false, false, local)
    var s = local
    if (listen) {
        s = s.copy(fileIndex = remote.fileIndex, posMs = remote.posMs, absMs = remote.absMs, listenAt = remote.listenAt)
    }
    if (read) {
        s = s.copy(
            readChar = remote.readChar,
            readAt = remote.readAt,
            textChars = if (remote.textChars > 0) remote.textChars else s.textChars,
        )
    }
    if (remote.updatedAt > local.updatedAt) s = s.copy(finished = remote.finished)
    if (shelvedNews) s = s.copy(shelvedAt = remote.shelvedAt)
    if (kidsNews) s = s.copy(kids = remote.kids, kidsAt = remote.kidsAt, kidsMove = remote.kidsMove)
    if (stopNews) s = s.copy(stopChar = remote.stopChar, stopAt = remote.stopAt)
    // Закладку поставили здесь, а читали позже на другом устройстве, которое о ней
    // не знало: остановился уже там, а не у закладки.
    else if (read && s.stopChar >= 0 && remote.readAt > s.stopAt) s = s.copy(stopChar = -1, stopAt = remote.readAt)
    s = s.copy(updatedAt = maxOf(local.updatedAt, remote.updatedAt, s.listenAt, s.readAt))
    return s to Merged(listen, read, local)
}

/**
 * Две копии одной книги в один ключ ([PositionStore.rekey]): у Синдбада и
 * Джорджа места жили под двумя-тремя ключами. Каждое место - самое свежее
 * по своему времени, как при слиянии с другим устройством; прослушанное
 * складывается (это разные часы), история - вместе. Отметки «я тут» - одной
 * копии целиком, смешивать нельзя: они про свою запись. [fromAnchors] -
 * отметки копии [from] главнее (она - главная копия, её звук и играет).
 */
fun mergeCopies(into: BookState, from: BookState, fromAnchors: Boolean): BookState {
    var s = mergeStates(into, from).first
    val newer = if (from.updatedAt > into.updatedAt) from else into
    val anchors = when {
        fromAnchors && from.anchors.isNotEmpty() -> from.anchors
        into.anchors.isNotEmpty() -> into.anchors
        else -> from.anchors
    }
    s = s.copy(
        bookId = into.bookId,
        speed = newer.speed.takeIf { it > 0f } ?: into.speed.takeIf { it > 0f } ?: from.speed,
        anchors = anchors,
        listenedMs = into.listenedMs + from.listenedMs,
        history = (into.history + from.history).sortedBy { it.at }.distinct().takeLast(40),
        finished = newer.finished,
        shelvedAt = maxOf(into.shelvedAt, from.shelvedAt),
        kids = if (from.kidsAt > into.kidsAt) from.kids else into.kids,
        kidsAt = maxOf(into.kidsAt, from.kidsAt),
        kidsMove = if (from.kidsAt > into.kidsAt) from.kidsMove else into.kidsMove,
        updatedAt = maxOf(into.updatedAt, from.updatedAt, s.updatedAt),
    )
    return s
}

/**
 * Позиции в книгах - самое незаменимое, что здесь есть.
 *
 * Пишется на диск не «когда-нибудь потом», а тиком раз в двадцать секунд плюс
 * на каждой паузе, перемотке, смене файла и уходе приложения. Приложение,
 * выгруженное системой из памяти, ничего не теряет: последняя запись старше
 * максимум двадцати секунд.
 */
class PositionStore(context: Context) {

    private val file = File(context.filesDir, "positions.json")
    private val states = HashMap<String, BookState>()
    private var lastBookId: String? = null

    init {
        Store.readOrQuarantine(file) { text ->
            val root = JSONObject(text)
            lastBookId = root.optString("last").takeIf { it.isNotBlank() }
            val books = root.optJSONObject("books") ?: JSONObject()
            for (id in books.keys()) {
                states[id] = BookState.fromJson(id, books.getJSONObject(id))
            }
        }
    }

    @Synchronized
    fun get(bookId: String): BookState = states[bookId] ?: BookState(bookId)

    @Synchronized
    fun all(): Map<String, BookState> = HashMap(states)

    fun lastBook(): String? = lastBookId

    /**
     * Записать место в записи. [listened] - его поставило слушание или рука в
     * плеере: у места новое время, книга - последняя тронутая. Иначе (запись
     * подтянули к странице, сменили скорость) время места прежнее: «тронуто» -
     * это когда слушали или читали, а не когда приложение что-то пересчитало.
     * Отметка в истории ставится не чаще раза в две минуты.
     */
    @Synchronized
    fun save(state: BookState, markHistory: Boolean = false, listened: Boolean = false) {
        val now = System.currentTimeMillis()
        val prev = states[state.bookId]
        var history = state.history
        if (markHistory && listened) {
            val last = history.lastOrNull()
            if (last == null || now - last.at > 2 * 60_000) {
                history = (history + Mark(state.absMs, now)).takeLast(40)
            }
        }
        // Пустая позиция поверх непустой - это не «начал заново», а баг:
        // так же, как лента Правки не умеет стираться целиком.
        if (prev != null && prev.absMs > 60_000 && state.absMs == 0L && !state.finished) return
        val listenAt = if (listened) now else prev?.listenAt ?: state.listenAt
        states[state.bookId] = state.copy(
            listenAt = listenAt,
            readAt = prev?.readAt ?: state.readAt,
            updatedAt = maxOf(listenAt, prev?.readAt ?: state.readAt, if (listened) now else prev?.updatedAt ?: 0L),
            history = history,
            // Плеер пишет свой снимок места - отметку «детям» он не ставит и
            // стирать её не должен.
            kids = prev?.kids ?: state.kids,
            kidsAt = prev?.kidsAt ?: state.kidsAt,
            kidsMove = prev?.kidsMove ?: state.kidsMove,
            // И закладку «остановился здесь» - тоже не его дело.
            stopChar = prev?.stopChar ?: state.stopChar,
            stopAt = prev?.stopAt ?: state.stopAt,
        )
        if (listened) lastBookId = state.bookId
        persist()
    }

    @Synchronized
    fun merge(bookId: String, remote: BookState): Merged {
        val local = states[bookId] ?: BookState(bookId)
        val (merged, m) = mergeStates(local, remote)
        if (!m.any && merged == local) return m
        states[bookId] = merged
        persist()
        return m
    }

    /** Вернуть место, как было до слияния, - и сделать его самым свежим, чтобы оно и уехало. */
    @Synchronized
    fun restore(before: BookState) {
        val now = System.currentTimeMillis()
        val cur = states[before.bookId] ?: BookState(before.bookId)
        states[before.bookId] = cur.copy(
            fileIndex = before.fileIndex,
            posMs = before.posMs,
            absMs = before.absMs,
            readChar = before.readChar,
            finished = before.finished,
            listenAt = now,
            readAt = if (before.readChar >= 0) now else cur.readAt,
            updatedAt = now,
        )
        persist()
    }

    /**
     * Место в читалке: поставлено чтением - листанием или озвучкой. Пока стоит
     * закладка «остановился здесь», место до неё и на ней не двигается (полистал
     * назад - место то же), дальше неё - закладка снимается. [overStop] - место
     * выбрано рукой («Продолжить» с веба): закладка снимается в любом случае.
     */
    @Synchronized
    fun setReadChar(bookId: String, offset: Int, textChars: Int = 0, overStop: Boolean = false) {
        val was = states[bookId] ?: BookState(bookId)
        val now = System.currentTimeMillis()
        var s = was
        if (s.stopChar >= 0) {
            if (offset <= s.stopChar && !overStop) {
                if (textChars > 0 && s.textChars != textChars) {
                    states[bookId] = s.copy(textChars = textChars)
                    persist()
                }
                return
            }
            s = s.copy(stopChar = -1, stopAt = now)
        }
        val moved = s.readChar != offset || s !== was
        if (!moved && (textChars <= 0 || s.textChars == textChars)) return
        states[bookId] = s.copy(
            readChar = offset,
            textChars = if (textChars > 0) textChars else s.textChars,
            readAt = if (moved) now else s.readAt,
            updatedAt = if (moved) now else s.updatedAt,
        )
        lastBookId = bookId
        persist()
    }

    /** Закладка «остановился здесь»: место чтения встаёт на неё, прежняя закладка книги снимается. */
    @Synchronized
    fun setStop(bookId: String, at: Int, textChars: Int = 0) {
        val s = states[bookId] ?: BookState(bookId)
        val now = System.currentTimeMillis()
        states[bookId] = s.copy(
            stopChar = at,
            stopAt = now,
            readChar = at,
            readAt = now,
            updatedAt = now,
            textChars = if (textChars > 0) textChars else s.textChars,
        )
        lastBookId = bookId
        persist()
    }

    /** Снять закладку рукой: место чтения остаётся, где было. */
    @Synchronized
    fun clearStop(bookId: String) {
        val s = states[bookId] ?: return
        if (s.stopChar < 0) return
        val now = System.currentTimeMillis()
        states[bookId] = s.copy(stopChar = -1, stopAt = now, updatedAt = now)
        persist()
    }

    /**
     * Данные книги - под другой ключ: копия на телефоне узнана как книга
     * сервера. Под новым ключом уже что-то есть - сливается ([mergeCopies]).
     * «Продолжить» переезжает вместе. true - что-то перенеслось.
     */
    @Synchronized
    fun rekey(old: String, new: String, fromAnchors: Boolean): Boolean {
        if (old == new) return false
        val from = states.remove(old)
        val last = lastBookId == old
        if (from == null && !last) return false
        if (from != null) {
            val moved = from.copy(bookId = new)
            val into = states[new]
            states[new] = if (into == null) moved else mergeCopies(into, moved, fromAnchors)
        }
        if (last) lastBookId = new
        persist()
        return true
    }

    /** Книгу открыли: она - последняя, даже если ещё не слушали и не листали. */
    @Synchronized
    fun touchLast(bookId: String) {
        if (lastBookId == bookId) return
        lastBookId = bookId
        persist()
    }

    /**
     * «Прочитано» рукой (29.11.2026): раньше прочитанной книга становилась
     * только на 98%, а последние страницы - примечания, их не листают. Снять -
     * тем же тапом. Время новое: отметка едет на другие устройства.
     */
    @Synchronized
    fun setFinished(bookId: String, on: Boolean) {
        val s = states[bookId] ?: BookState(bookId)
        if (s.finished == on) return
        states[bookId] = s.copy(finished = on, updatedAt = System.currentTimeMillis())
        persist()
    }

    /** «Читаю детям» - и снять. Время новое: отметка едет на другие устройства. */
    @Synchronized
    fun setKids(bookId: String, on: Boolean, move: Int = 0) {
        val s = states[bookId] ?: BookState(bookId)
        if (s.kids == on) return
        val now = System.currentTimeMillis()
        states[bookId] = s.copy(kids = on, kidsAt = now, kidsMove = move, updatedAt = now)
        persist()
    }

    /** «Отложить»: книга уходит из «Читаю сейчас», пока её не тронут. null - вернуть сейчас. */
    @Synchronized
    fun setShelved(bookId: String, on: Boolean) {
        val s = states[bookId] ?: BookState(bookId)
        val now = System.currentTimeMillis()
        states[bookId] = if (on) s.copy(shelvedAt = now, updatedAt = now)
        // Вернуть - то же, что тронуть: место чтения не меняется, отметка снимается.
        else s.copy(shelvedAt = 0L, updatedAt = now)
        persist()
    }

    @Synchronized
    fun setAnchors(bookId: String, anchors: List<Anchor>) {
        val s = states[bookId] ?: BookState(bookId)
        states[bookId] = s.copy(anchors = anchors.sortedBy { it.audioMs })
        persist()
    }

    private fun persist() {
        val snapshot = JSONObject().apply {
            put("last", lastBookId ?: "")
            put("books", JSONObject().apply {
                states.forEach { (id, s) -> put(id, s.toJson()) }
            })
        }.toString()
        Store.post { Store.writeAtomic(file, snapshot) }
    }

    fun flush() = Store.flush()
}
