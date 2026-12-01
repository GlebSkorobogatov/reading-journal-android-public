package ru.gleb.readingjournal.ui.book

import java.time.LocalDate
import kotlin.math.roundToInt
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.LibraryBook
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.ReadingBook

internal enum class BookTab(val label: String) {
    READING("Чтение"), STATISTICS("Статистика"), NOTES("Записи");
}

internal data class BookProgress(val reached: Int?, val pages: Int?) {
    val fraction = if (reached != null && pages != null && pages > 0 && reached in 0..pages) {
        reached.toFloat() / pages
    } else null
    val label = when {
        fraction != null -> "$reached из $pages стр. — ${(fraction * 100).roundToInt()}%"
        reached != null -> "Рубеж: $reached стр. · объём неизвестен"
        else -> "Достигнутый рубеж неизвестен"
    }
}

internal data class BookReadingSample(val date: LocalDate, val range: IntRange) {
    val pageCount: Int get() = range.last - range.first + 1
}

internal data class BookExcerpt(val id: String, val kind: String, val text: String)

internal data class BookDetails(
    val id: BookId,
    val title: String,
    val author: String,
    val status: ReadingStatus,
    val cover: Int?,
    val progress: BookProgress,
    val history: List<BookReadingSample>,
    val excerpts: List<BookExcerpt>,
) {
    val confirmedPages: Int get() = history.sumOf { it.pageCount }
}

/** Source IDs are deliberately distinct even when titles or covers resemble one another. */
internal fun findBookDetails(
    id: BookId,
    library: List<LibraryBook>,
    reading: List<ReadingBook>,
): BookDetails? {
    library.firstOrNull { it.id == id }?.let { book ->
        return demoDetails(id, book.title, book.author, book.status, book.cover,
            BookProgress(book.reached, book.pages), book.confirmedPages, book.lastRead)
    }
    return reading.firstOrNull { it.id == id }?.let { book ->
        demoDetails(id, book.title, book.author, book.status, book.cover,
            BookProgress(book.reachedPage, book.totalPages), book.confirmedPages)
    }
}

private fun demoDetails(
    id: BookId,
    title: String,
    author: String,
    status: ReadingStatus,
    cover: Int?,
    progress: BookProgress,
    confirmed: Int,
    lastRead: LocalDate? = null,
): BookDetails {
    val lastPage = progress.reached ?: 0
    val lastDay = lastRead ?: LocalDate.of(2026, 11, 18)
    // Synthetic intervals are disjoint, fit the reached page and sum to the source fixture's total.
    val history = generateSequence(lastPage.takeIf { confirmed > 0 }) { it - 12 }
        .takeWhile { it > lastPage - confirmed }
        .mapIndexed { index, end -> BookReadingSample(
            lastDay.minusDays(index.toLong()), maxOf(end - 11, lastPage - confirmed + 1)..end,
        ) }.toList()
    val excerpts = when (id.value) {
        "atlas", "library-1" -> listOf(
            BookExcerpt("note", "Заметка", "Вернуться к разделу о картах и сравнить два способа описания маршрута."),
            BookExcerpt("quote", "Цитата", "Знакомая дорога кажется новой, если заметить, как меняется свет."),
        )
        "library-3" -> listOf(BookExcerpt("review", "Отзыв",
            "Больше всего запомнились главы о том, как город живёт рядом с рекой."))
        else -> emptyList()
    }
    return BookDetails(id, title, author, status, cover, progress, history, excerpts)
}
