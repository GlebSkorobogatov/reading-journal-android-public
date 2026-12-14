package ru.gleb.readingjournal.ui.book

import java.time.LocalDate
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.LibraryBook
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.QuantityUi
import ru.gleb.readingjournal.ui.overview.ReadingBook

internal enum class BookTab(val label: String) {
    READING("Чтение"), STATISTICS("Статистика"), NOTES("Записи");
}

/** pageCount is the interval length. Its contribution is unknown after demo corrections. */
internal data class BookReadingSample(val date: LocalDate, val range: IntRange, val pageCount: Int)

internal data class BookExcerpt(val id: String, val kind: String, val text: String)

internal data class BookDetails(
    val id: BookId,
    val title: String,
    val author: String,
    val status: ReadingStatus,
    val cover: Int?,
    val progress: ReachedProgress,
    val history: List<BookReadingSample>,
    val excerpts: List<BookExcerpt>,
    val confirmed: QuantityUi,
)

/** Source IDs are deliberately distinct even when titles or covers resemble one another. */
internal fun findBookDetails(
    id: BookId,
    library: List<LibraryBook>,
    reading: List<ReadingBook>,
): BookDetails? {
    library.firstOrNull { it.id == id }?.let { book ->
        return demoDetails(id, book.title, book.author, book.status, book.cover,
            ReachedProgress(book.reached, book.pages), book.confirmedPages?.let { QuantityUi(it) }
                ?: QuantityUi(null, "Пересчёт подтверждений недоступен в демонстрации"), book.lastRead)
    }
    return reading.firstOrNull { it.id == id }?.let { book ->
        demoDetails(id, book.title, book.author, book.status, book.cover,
            ReachedProgress(book.reachedPage, book.totalPages), book.confirmedPages)
    }
}

private fun demoDetails(
    id: BookId,
    title: String,
    author: String,
    status: ReadingStatus,
    cover: Int?,
    progress: ReachedProgress,
    confirmed: QuantityUi,
    lastRead: LocalDate? = null,
): BookDetails {
    val lastPage = progress.reached ?: 0
    val lastDay = lastRead ?: LocalDate.of(2026, 11, 18)
    // Synthetic intervals are disjoint, fit the reached page and sum to the source fixture's total.
    val count = confirmed.value
    val history = if (count != null && count in 1..lastPage) {
        val earliest = lastPage - count + 1
        generateSequence(lastPage) { it - 12 }.takeWhile { it >= earliest }.mapIndexed { index, end ->
            val start = maxOf(end - 11, earliest)
            BookReadingSample(lastDay.minusDays(index.toLong()), start..end, end - start + 1)
        }.toList()
    } else emptyList()
    val excerpts = when (id.value) {
        "atlas", "library-1" -> listOf(
            BookExcerpt("note", "Заметка", "Вернуться к разделу о картах и сравнить два способа описания маршрута."),
            BookExcerpt("quote", "Цитата", "Знакомая дорога кажется новой, если заметить, как меняется свет."),
        )
        "library-3" -> listOf(BookExcerpt("review", "Отзыв",
            "Больше всего запомнились главы о том, как город живёт рядом с рекой."))
        else -> emptyList()
    }
    return BookDetails(id, title, author, status, cover, progress, history, excerpts, confirmed)
}
