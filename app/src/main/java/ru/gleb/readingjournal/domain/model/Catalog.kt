package ru.gleb.readingjournal.domain.model

import java.text.Normalizer
import java.time.Instant
import java.util.UUID

internal fun String.tagLabel() = trim().replace(Regex("[\\p{Z}\\s]+"), " ")

internal fun String.tagKey(): String =
    Normalizer.normalize(tagLabel(), Normalizer.Form.NFC).uppercase().lowercase()

internal data class Tag(val id: UUID, val label: String)

internal data class CatalogCycle(
    val cycle: ReadingCycle,
    val revision: Long,
    val records: List<ConfirmedRecord>,
    val completion: CompletionFact? = null,
    val review: CycleReview? = null,
) {
    val activeCompletion = completion != null && completion.active && completion.cycleId == cycle.id &&
        cycle.status == CycleStatus.COMPLETE && !cycle.historical
    val hasRecords get() = records.isNotEmpty()
    val pages = cycle.projectPages(records)
}

internal data class CatalogEntry(
    val book: Book,
    val addedAt: Instant,
    val cycles: List<CatalogCycle>,
    val tags: Set<Tag>,
    val notes: List<BookNote> = emptyList(),
) {
    // Catalog cycles are in descending ordinal order. A reopened cycle can be older.
    val current: CatalogCycle? = cycles.firstOrNull { it.cycle.status != CycleStatus.COMPLETE }
        ?: cycles.firstOrNull()
    val cycle: ReadingCycle? = current?.cycle
}

internal data class Catalog(
    val entries: List<CatalogEntry>,
    val tags: List<Tag>,
    val settings: JournalSettings,
    val personal: PersonalCollection = PersonalCollection(),
)

internal fun List<CatalogEntry>.readingPins() = asSequence()
    .filter { it.cycle?.status == CycleStatus.READING && it.book.pinOrder != null }
    .sortedBy { it.book.pinOrder }.map { it.book.id }.toList()

internal data class EditionInput(
    val book: Book,
    val tags: Set<Tag>,
    val initial: Int,
    val status: CycleStatus,
    val start: DateValue = DateValue.Unknown,
    val end: DateValue = DateValue.Unknown,
) {
    init {
        require(initial in 0..book.pageCount)
        require(status == CycleStatus.COMPLETE || (start == DateValue.Unknown && end == DateValue.Unknown))
    }
}
