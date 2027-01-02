package ru.gleb.readingjournal.ui.book

import java.time.Instant
import java.time.LocalDate
import ru.gleb.readingjournal.ui.notes.NoteKind
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.LibraryBook
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.QuantityUi
import ru.gleb.readingjournal.ui.overview.ReadingBook
/** Source IDs are deliberately distinct even when titles or covers resemble one another. */
internal fun findBookDetails(
    id: BookId,
    library: List<LibraryBook>,
    reading: List<ReadingBook>,
): BookDetails? {
    library.firstOrNull { it.id == id }?.let { book ->
        return demoDetails(id, book.title, book.author, book.status, book.cover,
            ReachedProgress(book.reached, book.pages), book.confirmedPages?.let { QuantityUi(it) }
                ?: QuantityUi(null, "Пересчёт подтверждений недоступен в демонстрации"), book.lastRead,
            cycleNumber = book.cycles.maxOfOrNull { it.ordinal } ?: 1)
    }
    return reading.firstOrNull { it.id == id }?.let { book ->
        demoDetails(id, book.title, book.author, book.status, book.cover,
            ReachedProgress(book.reachedPage, book.totalPages), book.confirmedPages,
            cycleNumber = book.cycleId.value.removePrefix("${id.value}-").toIntOrNull() ?: 1,
            cycleId = book.cycleId)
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
    cycleNumber: Int,
    cycleId: CycleId = CycleId("${id.value}-$cycleNumber"),
): BookDetails {
    val lastPage = progress.reached ?: 0
    val lastDay = lastRead ?: LocalDate.of(2026, 11, 18)
    // Atlas includes a later-saved record with an earlier exact date and a four-page overlap.
    val count = confirmed.value
    val history = if (count != null && count in 1..lastPage) {
        val earliest = lastPage - count + 1
        generateSequence(lastPage) { it - 12 }.takeWhile { it >= earliest }.mapIndexed { index, end ->
            val start = maxOf(end - 11, earliest)
            val rangeEnd = if (id.value == "atlas" && index == 1) end + 4 else end
            BookReadingSample(lastDay.minusDays(index.toLong()), start..rangeEnd, end - start + 1, id = index.toLong())
        }.toList()
    } else emptyList()
    val excerpts = when (id.value) {
        "atlas", "library-1" -> listOf(
            BookExcerpt("note", NoteKind.NOTE, "Вернуться к разделу о картах и сравнить два способа описания маршрута.",
                createdAt = Instant.parse("2026-11-17T12:00:00Z")),
            BookExcerpt("quote", NoteKind.QUOTE, "Знакомая дорога кажется новой, если заметить, как меняется свет.",
                createdAt = Instant.parse("2026-11-18T12:00:00Z")),
        )
        "library-3" -> listOf(BookExcerpt("review", NoteKind.REVIEW,
            "Больше всего запомнились главы о том, как город живёт рядом с рекой.",
            createdAt = Instant.parse("2026-11-12T12:00:00Z")))
        else -> emptyList()
    }
    return BookDetails(id, title, author, status, cover, progress, history, excerpts, confirmed, cycleNumber, cycleId)
}
