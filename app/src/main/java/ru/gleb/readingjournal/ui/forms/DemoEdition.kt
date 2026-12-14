package ru.gleb.readingjournal.ui.forms

import java.time.LocalDate
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.findBookDetails
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.LibraryBook
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryState
import ru.gleb.readingjournal.ui.overview.*

/** Only changed editions are retained, in memory. Built-in sources keep their distinct IDs. */
internal data class DemoEdition(
    val details: BookDetails,
    val draft: BookDraft,
    val added: LocalDate,
    val tags: List<String>,
    val createdHere: Boolean = false,
    val corrections: Map<String, ConflictAnswer> = emptyMap(),
) {
    val id get() = details.id

    fun edit(input: BookDraft, result: ConflictResult?): DemoEdition {
        val fields = input.forDisplay()
        val initial = result?.initial ?: fields.initial.toInt()
        val history = result?.history ?: details.history
        val reached = when {
            result != null -> result.reached
            history.isEmpty() && details.progress.reached == draft.initial.toIntOrNull() -> initial
            else -> details.progress.reached
        }
        // Never synthesize intervals from a changed milestone or guess the total after overlaps.
        val confirmed = if (history == details.history) details.confirmed
            else QuantityUi(null, "Пересчёт подтверждений недоступен в демонстрации")
        return copy(
            draft = fields.copy(status = details.status, initial = initial.toString()),
            details = details.copy(title = fields.title, author = fields.author, cover = fields.cover,
                progress = ReachedProgress(reached, fields.pages.toInt()), history = history, confirmed = confirmed),
            corrections = result?.corrections ?: corrections,
        )
    }

    fun libraryEntry(source: LibraryBook? = null): LibraryBook = LibraryBook(
        id, details.title, details.author, details.status, added, source?.lastRead,
        checkNotNull(details.progress.pages), checkNotNull(details.progress.reached),
        details.confirmed.value, source?.tagIds.orEmpty(),
        source?.cycles.orEmpty(), details.cover,
    )

    fun readingEntry(source: ReadingBook? = null) = ReadingBook(
        id, source?.cycleId ?: CycleId("${id.value}-1"), details.title, details.author,
        details.progress.reached, details.progress.pages, details.confirmed,
        source?.activityOrder ?: 0, details.cover, details.status,
    )
}

internal fun newEdition(id: BookId, draft: BookDraft, added: LocalDate): DemoEdition {
    val fields = draft.forDisplay()
    val book = BookDetails(id, fields.title, fields.author, checkNotNull(fields.status), fields.cover,
        ReachedProgress(fields.initial.toInt(), fields.pages.toInt()), emptyList(), emptyList(), QuantityUi(0))
    return DemoEdition(book, fields, added, emptyList(), createdHere = true)
}

internal fun findEdition(id: BookId, library: LibraryState, reading: List<ReadingBook>): DemoEdition? {
    val source = library.books.firstOrNull { it.id == id }
    if (source == null && reading.none { it.id == id }) return null
    library.editions[id]?.let { return it }
    val book = findBookDetails(id, library.books, reading) ?: return null
    val initial = if (book.history.isEmpty()) book.progress.reached else 0
    val fields = BookDraft(book.title, book.author, book.progress.pages?.toString().orEmpty(),
        initial?.toString().orEmpty(), book.status, book.cover,
        previousCompletion = source?.cycles.orEmpty().any { it.rating != null })
    val draft = when (id.value) {
        "library-1", "atlas" -> fields.copy(
            format = BookFormat.PAPER, publisher = "Северный свет", publicationYear = "2024",
            translator = "Тамара Озёрная", isbn = "0-306-40615-2", edition = "Второе, дополненное",
        )
        "library-7" -> fields.copy(format = BookFormat.DIGITAL)
        else -> fields
    }
    val tags = LibraryFixtures.tags.filter { it.id in source?.tagIds.orEmpty() }.map { it.label }
    return DemoEdition(book, draft, source?.added ?: LocalDate.of(2026, 11, 1), tags)
}

internal fun LibraryState.withEdition(edition: DemoEdition): LibraryState {
    val add = edition.createdHere && edition.id !in editions
    val next = if (add) listOf(edition.libraryEntry()) + books
        else books.map { if (it.id == edition.id) edition.libraryEntry(it) else it }
    return copy(
        editions = editions + (edition.id to edition),
        rangeOffer = edition.id.takeIf { add && edition.draft.initial.toInt() > 0 },
        books = next,
        manualOrder = if (add) listOf(edition.id) + manualOrder else manualOrder,
        undoOrder = if (add) null else undoOrder,
    )
}

internal fun Map<BookId, DemoEdition>.libraryEntries(fixtures: List<LibraryBook>) =
    values.filter { it.createdHere }.map { it.libraryEntry() } +
        fixtures.map { get(it.id)?.libraryEntry(it) ?: it }

internal fun Map<BookId, DemoEdition>.readingEntries(fixtures: List<ReadingBook>) =
    values.filter { it.createdHere && it.details.status == ReadingStatus.READING }.map { it.readingEntry() } +
        fixtures.map { get(it.id)?.readingEntry(it) ?: it }
