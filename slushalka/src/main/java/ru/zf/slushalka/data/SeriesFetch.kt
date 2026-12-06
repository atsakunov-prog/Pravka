package ru.zf.slushalka.data

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.library.Book
import ru.zf.slushalka.library.SeriesNext

/**
 * Серия - на устройство заранее (06.12.2026, владелец про сына: «надо скачать
 * всех Джорджей в фоне на читалку»). Открыли книгу серии - её остальные
 * непрочитанные книги с сервера тихо ложатся на полку по одной: следующая по
 * номеру первой, потом пропущенные, сама открытая - последней. Книга со звуком - только текстом (звук и
 * так играет потоком), без звука - папкой целиком: кроме текста, в ней только
 * обложка и файлы Слушалки. Тогда «Читать дальше» открывается сразу и без
 * сети, а не качает 30 МБ картинок на глазах у ребёнка.
 *
 * Только по Wi-Fi и при настроенной библиотеке. Ручная закачка не ждёт:
 * фоновая ей уступает ([CloudBooks]) и после продолжает. Не скачалась - в
 * этом запуске больше не пробуется: ошибки на полку не выносятся, это не
 * просьба человека.
 */
class SeriesFetch(private val app: SlushalkaApp) {

    /** Книга, по серии которой качаем: последняя открытая. */
    @Volatile private var anchor: String? = null
    private var job: Job? = null
    private val failed = HashSet<String>()

    /** Открыли книгу [book] - если она из серии, поставить остальное из серии на устройство. */
    fun opened(book: Book) {
        if (SeriesNext.key(book) == null) return
        anchor = book.id
        if (job?.isActive == true) return
        job = app.scope.launch {
            // Книга только открылась - сперва пусть поднимется её собственный текст.
            delay(START_DELAY_MS)
            runCatching { pump() }
        }
    }

    private suspend fun pump() {
        var left = MAX_BOOKS
        while (left > 0) {
            val next = pick() ?: return
            if (!ready()) return
            // Руками качают другое - дождаться своей очереди.
            while (app.cloudBooks.busy) delay(5_000)
            val idx = app.server.index.value ?: return
            val sb = idx.byFolder(next.id.substringAfter('/'))
            if (sb == null) {
                failed += next.id
                continue
            }
            val started = if (sb.audio.isEmpty()) app.cloudBooks.download(sb.folder, idx.booksDir, quiet = true)
            else app.cloudBooks.downloadText(idx, sb, quiet = true)
            if (started == null) {
                // Перехватила ручная закачка - ещё круг; нет папки библиотеки - всё.
                if (app.cloudBooks.busy) continue else return
            }
            started.join()
            // Уступила закачке руками - не неудача: книга пойдёт следующим кругом.
            if (started.isCancelled) continue
            left--
            if (!onPhone(next.id)) failed += next.id
        }
    }

    /**
     * Следующая книга серии, которой нет на устройстве. Открытая - последней: её текст уже
     * разобран и читается, а на полке она нужна, чтобы открыться и без сети.
     */
    private fun pick(): Book? {
        val st = app.state
        val book = anchor?.let { st.bookById(it) } ?: return null
        val here = st.books.value.filter { it.onPhone }.mapTo(HashSet()) { st.canonicalOf(it.id) }
        val server = st.serverBooks.value
        val self = server.firstOrNull { st.canonicalOf(it.id) == st.canonicalOf(book.id) }
        return (SeriesNext.rest(book, server) { ru.zf.slushalka.ui.progressOf(app, it).done } + listOfNotNull(self))
            .firstOrNull { it.hasText && st.canonicalOf(it.id) !in here && it.id !in failed }
    }

    private fun onPhone(id: String): Boolean {
        val st = app.state
        val key = st.canonicalOf(id)
        return st.books.value.any { it.onPhone && st.canonicalOf(it.id) == key }
    }

    private fun ready(): Boolean =
        app.settings.now().cloudReady && app.server.index.value != null && app.state.treeUri() != null && unmetered()

    private fun unmetered(): Boolean = runCatching {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.activeNetwork != null && !cm.isActiveNetworkMetered
    }.getOrDefault(false)

    private companion object {
        /** Пауза после открытия книги, прежде чем качать соседей. */
        const val START_DELAY_MS = 20_000L

        /** Книг за одно открытие: длинная серия ляжет за несколько. */
        const val MAX_BOOKS = 8
    }
}
