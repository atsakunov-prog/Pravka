package ru.zf.slushalka.library

import ru.zf.slushalka.text.BookMeta

/**
 * Следующая книга серии (06.12.2026). Владелец про сына: «он любит очень
 * читать сериями… когда он дочитывает, ему Литрес обычно предлагал: "Начнём
 * читать следующую?" - и прямо вот можно было нажать и начать читать».
 *
 * Серия и номер - из оглавления сервера или головы файла ([Book.series],
 * [Book.seriesNum]); одна серия у разных авторов («Иван Петров, Анна
 * Петрова» и «Анна Петрова») - одна, ключ - название ([BookMeta.key]).
 */
object SeriesNext {
    /** Ключ серии книги; null - серии нет. */
    fun key(book: Book): String? =
        book.series?.takeIf { it.isNotBlank() }?.let(BookMeta::key)?.takeIf { it.isNotEmpty() }

    /**
     * Что читать после [book] среди [books]: первая по номеру книга той же
     * серии после неё, которую ещё не дочитали ([done]) - прочитанные раньше
     * перескакиваются. Без номера у самой книги - null: неизвестно, что
     * «после»; книги серии без номера не предлагаются по той же причине.
     */
    fun of(book: Book, books: List<Book>, done: (Book) -> Boolean): Book? {
        val k = key(book) ?: return null
        val n = BookMeta.order(book.seriesNum)
        if (n == Double.MAX_VALUE) return null
        return books.asSequence()
            .filter { it.id != book.id && key(it) == k }
            .filter { BookMeta.order(it.seriesNum).let { m -> m > n && m != Double.MAX_VALUE } }
            .filterNot(done)
            .minWithOrNull(compareBy<Book>({ BookMeta.order(it.seriesNum) }, { it.title }))
    }
}
