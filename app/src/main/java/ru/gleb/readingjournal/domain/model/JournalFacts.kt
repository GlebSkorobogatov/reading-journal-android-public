package ru.gleb.readingjournal.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// Names of persisted enums are schema identifiers, never localized labels or ordinals.
internal enum class Theme { SYSTEM, LIGHT, DARK }
internal enum class Layout { GRID, LIST }
internal enum class SortKey { ADDED, LAST_READ, TITLE, AUTHOR, PROGRESS, RATING, MANUAL }
internal enum class SortDirection { ASC, DESC }

internal data class DisplayPreferences(
    val theme: Theme = Theme.SYSTEM,
    val layout: Layout = Layout.GRID,
    val sortKey: SortKey = SortKey.ADDED,
    val direction: SortDirection = SortDirection.DESC,
    val period: JournalPeriod = JournalPeriod.DAYS_7,
)

internal data class JournalSettings(
    val zone: ZoneId,
    val zoneLocked: Boolean,
    val display: DisplayPreferences,
) {
    init {
        zone.requireNamed()
    }
}

internal enum class BookFormat { PAPER, DIGITAL, BOTH, UNSPECIFIED }

internal data class Book(
    val id: UUID,
    val title: String,
    val author: String,
    val pageCount: Int,
    val format: BookFormat = BookFormat.UNSPECIFIED,
    val publisher: String? = null,
    val publicationYear: Int? = null,
    val translator: String? = null,
    val isbn: String? = null,
    val edition: String? = null,
    val coverKey: String? = null,
    val manualOrder: Long? = null,
    val pinOrder: Long? = null,
    // UI-05 also accepts approximate bibliographic labels such as “ок. 1917”.
    val publicationYearText: String? = null,
) {
    init {
        require(title.isNotBlank() && author.isNotBlank() && pageCount > 0)
    }
}

internal enum class CycleStatus { WANTED, READING, DEFERRED, COMPLETE }

internal data class ReadingCycle(
    val id: UUID,
    val bookId: UUID,
    val ordinal: Int,
    val status: CycleStatus,
    val historical: Boolean = false,
    val startedOn: DateValue = DateValue.Unknown,
    val endedOn: DateValue = DateValue.Unknown,
    val initialAnchor: Int = 0,
    val reachedMax: Int? = null,
    val rating: Int? = null,
    val ratedAt: Instant? = null,
) {
    init {
        require(ordinal > 0 && initialAnchor >= 0)
        require(reachedMax == null || reachedMax >= initialAnchor)
        require(initialAnchor == 0 || reachedMax != null)
        require(rating == null || rating in 1..10)
        require(rating != null || ratedAt == null)
        require(status == CycleStatus.COMPLETE || endedOn == DateValue.Unknown)
    }
}

internal enum class RecordOrigin { POSITION, RANGE }

/** A validated command will supply a stable UUID and an explicit, inclusive original interval. */
internal data class RecordInput(
    val id: UUID,
    val bookId: UUID,
    val cycleId: UUID,
    val readingDate: LocalDate,
    val rangeStart: Int,
    val rangeEnd: Int,
    val origin: RecordOrigin,
) {
    init {
        require(rangeStart > 0 && rangeEnd >= rangeStart)
    }
}

internal data class ReadingRecord(
    val input: RecordInput,
    val anchorAtSave: Int,
    val savedOrder: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)
