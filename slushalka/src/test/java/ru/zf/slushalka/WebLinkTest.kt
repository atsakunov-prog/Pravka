package ru.zf.slushalka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Веб «Книг» и Слушалка (14.10.2026): ссылка «Открыть в Слушалке» и пересадка в Jellyfin. Места веба Слушалка
 * не берёт (08.12.2026), поэтому здесь только ссылки.
 */
class WebLinkTest {

    private val folder = "Борис Акунин - 4 - Между Европой и Азией. Семнадцатый век"

    // --- ссылки -------------------------------------------------------------------------------------------

    @Test
    fun bookLinkEncodedAsChromeSendsIt() {
        val enc = java.net.URLEncoder.encode(folder, "UTF-8").replace("+", "%20")
        assertEquals(DeepLink.Link.Book(folder), DeepLink.parse("slushalka://book?folder=$enc"))
    }

    @Test
    fun bookLinkRawCyrillicAndPlusInName() {
        assertEquals(DeepLink.Link.Book(folder), DeepLink.parse("slushalka://book?folder=$folder"))
        // «+» в имени папки страница кодирует как %2B - он остаётся плюсом, а не пробелом
        assertEquals(DeepLink.Link.Book("C++ - Книга"), DeepLink.parse("slushalka://book?folder=C%2B%2B%20-%20%D0%9A%D0%BD%D0%B8%D0%B3%D0%B0"))
    }

    @Test
    fun badLinksAreNotBooks() {
        assertNull(DeepLink.parse(null))
        assertNull(DeepLink.parse("https://book?folder=x"))
        assertNull(DeepLink.parse("slushalka://book"))
        assertNull(DeepLink.parse("slushalka://book?folder="))
        assertNull(DeepLink.parse("slushalka://book?folder=..%2F_%D0%A1%D0%BB%D1%83%D1%88%D0%B0%D0%BB%D0%BA%D0%B0"))
        assertNull(DeepLink.parse("slushalka://book?folder=a%5Cb"))
        assertNull(DeepLink.parse("slushalka://elsewhere?folder=x"))
        // Битый %-код - не падение: имя как есть
        assertEquals(DeepLink.Link.Book("50%"), DeepLink.parse("slushalka://book?folder=50%"))
    }

    @Test
    fun appLinkOnlyFromWhitelist() {
        val web = "https://media.example:8443"
        val l = DeepLink.parse("slushalka://app?id=jellyfin&url=" + java.net.URLEncoder.encode(web, "UTF-8"))
        assertEquals(DeepLink.Link.App("jellyfin", "org.jellyfin.mobile", web), l)
        assertNull(DeepLink.parse("slushalka://app?id=com.android.settings"))
        // Запасной адрес - только https: javascript:, file: и прочее не открываем
        assertEquals(DeepLink.Link.App("jellyfin", "org.jellyfin.mobile", null),
            DeepLink.parse("slushalka://app?id=JELLYFIN&url=javascript%3Aalert(1)"))
    }
}
