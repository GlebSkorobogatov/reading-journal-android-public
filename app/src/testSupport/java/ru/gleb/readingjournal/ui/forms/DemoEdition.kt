package ru.gleb.readingjournal.ui.forms

import java.time.LocalDate
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.book.findBookDetails
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.CycleRating
import ru.gleb.readingjournal.ui.library.LibraryBook
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.notes.NoteRating
import ru.gleb.readingjournal.ui.overview.*

/** Only changed editions are retained, in memory. Built-in sources keep their distinct IDs. */
internal data class DemoEdition(
    val details: BookDetails,
    val draft: BookDraft,
    val added: LocalDate,
    val createdHere: Boolean = false,
    val corrections: Map<String, ConflictAnswer> = emptyMap(),
    val earlierCycles: List<BookReadingCycle> = emptyList(),
    val cycleRating: Double? = null,
    val changedCycle: Boolean = false,
    val fromLibrary: Boolean = false,
    val nextRecordId: Long = -1,
    val historicalCycle: Boolean = false,
    val cycleNoteRating: NoteRating? = null,
    val nextExcerptId: Long = 1,
) {
    val tags get() = draft.tags.map { it.label }
    val id get() = details.id
    val addedToDemoLibrary get() = createdHere || (!fromLibrary && changedCycle)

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
            draft = fields.copy(status = details.status, initial = initial.toString(),
                start = if (fields.historical) fields.start else draft.start,
                end = if (fields.historical) fields.end else draft.end),
            details = details.copy(title = fields.title, author = fields.author, cover = fields.cover,
                progress = ReachedProgress(reached, fields.pages.toInt()), history = history, confirmed = confirmed),
            corrections = result?.corrections ?: corrections,
            earlierCycles = correctEarlierPages(fields.pages.toInt(), result?.corrections ?: corrections),
        )
    }

    fun libraryEntry(source: LibraryBook? = null): LibraryBook = LibraryBook(
        id, details.title, details.author, details.status, added,
        source?.lastRead ?: readingCycles().flatMap { it.history }.maxOfOrNull { it.date },
        details.progress.pages, details.progress.reached,
        details.confirmed.value, draft.tags.mapTo(mutableSetOf()) { it.id },
        readingCycles().map { CycleRating(it.number, it.rating) }, details.cover,
    )

    fun readingEntry(source: ReadingBook? = null) = ReadingBook(
        id, details.cycleId, details.title, details.author,
        details.progress.reached, details.progress.pages, details.confirmed,
        source?.activityOrder ?: 0, details.cover, details.status,
    )
}

internal fun newEdition(id: BookId, draft: BookDraft, added: LocalDate): DemoEdition {
    val fields = draft.forDisplay()
    val book = BookDetails(id, fields.title, fields.author, checkNotNull(fields.status), fields.cover,
        ReachedProgress(fields.initial.toInt(), fields.pages.toInt()), emptyList(), emptyList(), QuantityUi(0))
    return DemoEdition(book, fields, added, createdHere = true, historicalCycle = fields.historical)
}

internal fun findEdition(id: BookId, library: FixtureLibrary, reading: List<ReadingBook>): DemoEdition? {
    if (id in library.deleted) return null
    val source = library.books.firstOrNull { it.id == id }
    if (source == null && reading.none { it.id == id }) return null
    library.editions[id]?.let { return it }
    val book = findBookDetails(id, library.books, reading) ?: return null
    val initial = if (book.history.isEmpty()) book.progress.reached else 0
    val fields = BookDraft(book.title, book.author, book.progress.pages?.toString().orEmpty(),
        initial?.toString().orEmpty(), book.status, book.cover,
        previousCompletion = source?.cycles.orEmpty().any { it.ordinal < book.cycleNumber })
    val draft = when (id.value) {
        "library-1", "atlas" -> fields.copy(
            format = BookFormat.PAPER, publisher = "Северный свет", publicationYear = "2024",
            translator = "Тамара Озёрная", isbn = "0-306-40615-2", edition = "Второе, дополненное",
        )
        "library-7" -> fields.copy(format = BookFormat.DIGITAL)
        else -> fields
    }
    val tags = library.tags.filter { it.id in source?.tagIds.orEmpty() }.toSet()
    return DemoEdition(book, draft.copy(tags = tags), source?.added ?: LocalDate.of(2026, 11, 1),
        fromLibrary = source != null,
        historicalCycle = book.status == ReadingStatus.COMPLETE && book.history.isEmpty() && book.confirmed.value == null,
    ).withEarlierFixtures(source?.cycles.orEmpty())
}

internal fun FixtureLibrary.withEdition(edition: DemoEdition): FixtureLibrary {
    val add = edition.addedToDemoLibrary && books.none { it.id == edition.id }
    val next = if (add) listOf(edition.libraryEntry()) + books
        else books.map { if (it.id == edition.id) edition.libraryEntry(it) else it }
    return copy(
        editions = editions + (edition.id to edition),
        analyticsEdited = true,
        tags = (tags + edition.draft.tags).distinctBy { it.id },
        rangeOffer = edition.id.takeIf { edition.createdHere && it !in editions && (edition.draft.initial.toIntOrNull() ?: 0) > 0 },
        books = next,
        manualOrder = if (add) listOf(edition.id) + (manualOrder - edition.id) else manualOrder,
        undoOrder = if (add) null else undoOrder,
    )
}

internal fun Map<BookId, DemoEdition>.libraryEntries(fixtures: List<LibraryBook>) =
    values.filter { it.addedToDemoLibrary }.map { it.libraryEntry() } +
        fixtures.map { get(it.id)?.libraryEntry(it) ?: it }

internal fun Map<BookId, DemoEdition>.readingEntries(
    fixtures: List<ReadingBook>,
    includeInactive: Boolean = false,
): List<ReadingBook> {
    val fixtureIds = fixtures.mapTo(mutableSetOf()) { it.id }
    return values.filter { edition ->
        edition.id !in fixtureIds &&
            (edition.createdHere || (edition.fromLibrary && edition.changedCycle)) &&
            (includeInactive || edition.details.status == ReadingStatus.READING)
    }.map { it.readingEntry() } +
        fixtures.map { get(it.id)?.readingEntry(it) ?: it }
}
