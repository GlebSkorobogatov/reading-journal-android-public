package ru.gleb.readingjournal.app

import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.model.BookFormat as StoredFormat
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookExcerpt
import ru.gleb.readingjournal.ui.notes.NoteKind
import ru.gleb.readingjournal.ui.notes.NoteRating
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.forms.BookFormat
import ru.gleb.readingjournal.ui.library.*
import ru.gleb.readingjournal.ui.library.SortDirection
import ru.gleb.readingjournal.ui.overview.*
import java.time.Clock
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.util.UUID

internal data class LocalEdition(
    val source: CatalogEntry,
    val draft: BookDraft,
    val added: LocalDate,
    val details: BookDetails,
    val cycles: List<BookReadingCycle>,
)

internal data class CatalogState(
    val settings: JournalSettings,
    val editions: Map<BookId, LocalEdition>,
    val library: LibraryState,
    val reading: CurrentlyReadingUi,
    val analytics: LocalAnalytics,
    val generation: Long = 0,
)

internal fun DateValue.field() = when (this) {
    DateValue.Unknown -> HistoricalDate()
    is DateValue.Day -> HistoricalDate(DatePrecision.DAY, day = value)
    is DateValue.Month -> HistoricalDate(DatePrecision.MONTH, value.year.toString(), value.monthValue)
    is DateValue.YearOnly -> HistoricalDate(DatePrecision.YEAR, value.value.toString())
}

internal fun HistoricalDate.fact() = when (precision) {
    DatePrecision.UNKNOWN -> DateValue.Unknown
    DatePrecision.DAY -> DateValue.Day(requireNotNull(day))
    DatePrecision.MONTH -> DateValue.Month(YearMonth.of(year.trim().toInt(), requireNotNull(month)))
    DatePrecision.YEAR -> DateValue.YearOnly(Year.of(year.trim().toInt()))
}

internal fun BookDraft.input(id: BookId): EditionInput {
    val fields = forDisplay()
    fun String.optional() = trim().ifEmpty { null }
    val year = publicationYear.optional()
    val numericYear = year?.toIntOrNull()?.takeIf { it.toString() == year }
    return EditionInput(
        Book(UUID.fromString(id.value), fields.title, fields.author, fields.pages.toInt(),
            StoredFormat.valueOf(format.name), publisher.optional(), numericYear,
            translator.optional(), isbn.optional(), edition.optional(), coverKey,
            publicationYearText = year.takeIf { numericYear == null }),
        tags.mapTo(mutableSetOf()) {
            // The picker uses form-local tokens for new tags until this one transaction.
            Tag(if (it.id.startsWith("tag-")) UUID.randomUUID() else UUID.fromString(it.id), it.label)
        },
        fields.initial.toInt(), CycleStatus.valueOf(requireNotNull(status).name), fields.start.fact(), fields.end.fact(),
    )
}

private fun Tag.chip() = LibraryTag(id.toString(), label)

private fun CatalogCycle.toScreen(limit: Int) = BookReadingCycle(
    CycleId(cycle.id.toString()), cycle.ordinal, ReadingStatus.valueOf(cycle.status.name),
    ReachedProgress(cycle.reachedMax.takeUnless { cycle.historical && it == 0 }, limit),
    records.map { fact ->
        BookReadingSample(fact.input.readingDate, fact.input.pages, pages.contributions.getValue(fact.input.id),
            id = fact.record.savedOrder)
    },
    confirmed = when {
        hasRecords -> QuantityUi(pages.count)
        cycle.historical -> QuantityUi(null, "Сведения о подтверждённых страницах не сохранились")
        else -> QuantityUi(0)
    },
    start = cycle.startedOn.field(), end = cycle.endedOn.field(), initial = cycle.initialAnchor,
    noteRating = cycle.rating?.let { NoteRating(it, cycle.ratedAt) },
    review = review?.let { BookExcerpt(it.cycleId.toString(), NoteKind.REVIEW, it.text, createdAt = it.createdAt) },
    historical = cycle.historical, canRevoke = activeCompletion,
    recordsUnavailable = cycle.historical && !hasRecords,
    confirmedRanges = pages.confirmed, recordingAnchor = pages.anchor,
)

internal fun Catalog.toScreen(previous: LibraryState, clock: Clock = Clock.systemUTC()): CatalogState {
    val display = settings.display
    val allTags = tags.map { it.chip() }
    val known = allTags.map { it.id }.toSet()
    val filters = previous.filters
    val sortKey = LibrarySortKey.valueOf(display.sortKey.name)
    val editions = entries.associate { entry ->
        val book = entry.book
        val id = BookId(book.id.toString())
        val cycle = entry.cycle
        // BookScreen opens the current cycle by default, including a reopened older cycle.
        val ordered = listOfNotNull(entry.current) + entry.cycles.filter { it != entry.current }
        val cycles = ordered.map { it.toScreen(book.pageCount) }
        val shown = cycles.firstOrNull()
        val status = cycle?.status?.let { ReadingStatus.valueOf(it.name) } ?: ReadingStatus.WANTED
        val draft = BookDraft(
            book.title, book.author, book.pageCount.toString(), (cycle?.initialAnchor ?: 0).toString(), status,
            format = BookFormat.valueOf(book.format.name), publisher = book.publisher.orEmpty(),
            publicationYear = book.publicationYearText ?: book.publicationYear?.toString().orEmpty(), translator = book.translator.orEmpty(),
            isbn = book.isbn.orEmpty(), edition = book.edition.orEmpty(),
            start = cycle?.startedOn?.field() ?: HistoricalDate(), end = cycle?.endedOn?.field() ?: HistoricalDate(),
            tags = entry.tags.mapTo(linkedSetOf()) { it.chip() }, coverKey = book.coverKey,
        )
        val details = BookDetails(
            id, book.title, book.author, status, null, shown?.progress ?: ReachedProgress(null, book.pageCount),
            shown?.history.orEmpty(), entry.notes.map {
                BookExcerpt(it.id.toString(), NoteKind.valueOf(it.kind.name), it.text, it.page, it.createdAt)
            }, shown?.confirmed ?: QuantityUi(0), shown?.number ?: 0, shown?.id ?: CycleId(""),
            book.coverKey,
        )
        id to LocalEdition(entry, draft, entry.addedAt.atZone(settings.zone).toLocalDate(), details, cycles)
    }
    val pins = entries.readingPins().map { BookId(it.toString()) }
    val positions = pins.withIndex().associate { it.value to it.index }
    val lastActivity = entries.associate { entry ->
        BookId(entry.book.id.toString()) to entry.cycles.maxOfOrNull { cycle ->
            cycle.records.maxOfOrNull { it.input.readingDate } ?: LocalDate.MIN
        }
    }
    val active = editions.values.mapNotNull { edition ->
        val book = edition.details
        if (book.status != ReadingStatus.READING) return@mapNotNull null
        ReadingBook(book.id, book.cycleId, book.title, book.author, book.progress.reached, book.progress.pages,
            book.confirmed, 0, coverKey = book.coverKey)
    }.sortedWith(compareBy<ReadingBook> { positions[it.id] ?: Int.MAX_VALUE }
        .thenByDescending { lastActivity[it.id] })
    val index = LocalActivityIndex(entries, active, personal)
    val books = editions.values.map { edition ->
        val details = edition.details
        val lastRead = index.byBook[details.id]?.firstOrNull()?.sample?.date
        LibraryBook(details.id, details.title, details.author, details.status, edition.added, lastRead,
            details.progress.pages, details.progress.reached, details.confirmed.value,
            edition.draft.tags.map { it.id }.toSet(), edition.cycles.map { CycleRating(it.number, it.noteRating?.stars) },
            coverKey = details.coverKey, addedAt = edition.source.addedAt)
    }
    val order = entries.sortedBy { it.book.manualOrder ?: Long.MAX_VALUE }.map { BookId(it.book.id.toString()) }
    val library = previous.copy(
        books = books, tags = allTags, manualOrder = order,
        filters = filters.copy(tags = filters.tags.copy(ids = filters.tags.ids intersect known)),
        sort = LibrarySort(sortKey, SortDirection.valueOf(display.direction.name)),
        layout = LibraryLayout.valueOf(display.layout.name),
    )
    val analytics = LocalAnalytics(index, JournalCalendar(clock, settings.zone), display.period)
    return CatalogState(settings, editions, library, CurrentlyReadingUi(active, pins), analytics)
}
