package ru.zf.slushalka.data

import kotlin.math.abs

/**
 * Место из читалки в вебе «Книг» (панель домашней библиотеки в браузере, 14.10.2026).
 *
 * Владелец: «в вебе надо сделать простенькую читалку… Она должна синхрониться со Слушалкой по последнему месту».
 * Веб открывает книгу там, где остановились последним (он читает файлы мест Слушалки - только читает), а своё
 * место сервер кладёт отдельным файлом [path] - `_Веб/места-<имя>.json`, тем же форматом, что места устройств
 * (`v: 2`, устройство «веб», ключ - имя папки книги в `Книги/`, есть только `read`). Не в `_Слушалка`: туда
 * пишут только телефоны, и сервер её не трогает.
 *
 * Место веба берётся молча, как место своего устройства: новее здешнего - значит, там и остановились
 * (08.12.2026, владелец: «если я открываю какую-то книжку, он открывает её на последнем месте... а вот эти все
 * уведомления не нужны»). До того спрашивали строкой «в вебе дочитал до стр. N - продолжить?», и каждое
 * устройство после перерыва спрашивало про давние книги, открытые в вебе месяц назад.
 */
object WebPlace {
    const val DIR = "_Веб"

    /** Путь файла мест веба от корня облака: `_Веб/места-Саша.json`. */
    fun path(profile: String): String = DIR + "/" + PositionSync.fileName(PositionSync.PLACES_PREFIX, profile)

    /**
     * Знак веба в тексте этой копии. Веб считает знаки тем же разбором Слушалки по тексту сервера; у своей копии
     * на телефоне издание может быть другим - тогда по доле, как сверка справочника с текстом (2 %).
     */
    fun charHere(web: BookState, localChars: Int): Int {
        val of = web.textChars
        if (localChars > 0 && of > 0 && abs(of - localChars) > localChars * FIT) {
            return (web.readChar.toLong() * localChars / of).toInt().coerceIn(0, localChars)
        }
        return if (localChars > 0) web.readChar.coerceIn(0, localChars) else web.readChar.coerceAtLeast(0)
    }

    /**
     * Места веба новее здешних мест чтения - готовые к слиянию ([PositionStore.merge] берёт только свежее): ключ
     * этой полки, знак в тексте этой копии, время места веба. Ключи файла - имена папок; [canonical] переводит их
     * в ключи этой полки (как места других устройств), [exists] - есть ли такая книга на полке или на сервере.
     */
    fun fresher(
        web: Map<String, BookState>,
        canonical: (String) -> String,
        local: (String) -> BookState,
        exists: (String) -> Boolean,
    ): List<BookState> = web.mapNotNull { (key, st) ->
        if (st.readChar < 0 || st.readAt <= 0) return@mapNotNull null
        val id = canonical(key)
        if (!exists(id)) return@mapNotNull null
        val here = local(id)
        if (st.readAt <= here.readAt) return@mapNotNull null
        BookState(
            bookId = id,
            readChar = charHere(st, here.textChars),
            textChars = if (here.textChars > 0) here.textChars else st.textChars,
            readAt = st.readAt,
        )
    }

    private const val FIT = 0.02
}
