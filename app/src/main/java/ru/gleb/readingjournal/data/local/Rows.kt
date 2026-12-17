package ru.gleb.readingjournal.data.local

import androidx.room.Embedded
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import ru.gleb.readingjournal.domain.model.Book
import ru.gleb.readingjournal.domain.model.BookNote
import ru.gleb.readingjournal.domain.model.CycleReview
import ru.gleb.readingjournal.domain.model.CompletionFact
import ru.gleb.readingjournal.domain.model.CycleStatus
import ru.gleb.readingjournal.domain.model.DisplayPreferences
import ru.gleb.readingjournal.domain.model.GoalDetails
import ru.gleb.readingjournal.domain.model.PersonalGrant
import ru.gleb.readingjournal.domain.model.JournalSettings
import ru.gleb.readingjournal.domain.model.ReadingCycle
import ru.gleb.readingjournal.domain.model.ReadingRecord
import ru.gleb.readingjournal.domain.model.RecordInput
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

@Entity(tableName = "journal_settings")
internal data class SettingsRow(
    val zone: ZoneId,
    val zoneLocked: Boolean,
    @Embedded val display: DisplayPreferences,
    val lastOrder: Long = 0,
    @PrimaryKey val singleton: Int = 1,
) {
    init {
        require(singleton == 1 && lastOrder >= 0)
    }

    fun toSettings() = JournalSettings(zone, zoneLocked, display)
}

@Entity(tableName = "books", primaryKeys = ["id"])
internal data class BookRow(@Embedded val book: Book, val addedAt: Instant)

@Entity(
    tableName = "reading_cycles",
    primaryKeys = ["id"],
    foreignKeys = [
        ForeignKey(BookRow::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["bookId", "ordinal"], unique = true),
        Index(value = ["bookId", "openSlot"], unique = true),
        Index(value = ["bookId", "id"], unique = true),
    ],
)
internal data class CycleRow(
    @Embedded val cycle: ReadingCycle,
    // SQLite permits any number of NULLs in a unique index, but only one open slot per book.
    val openSlot: Int? = if (cycle.status == CycleStatus.COMPLETE) null else 1,
    @ColumnInfo(defaultValue = "0") val revision: Long = 0,
    val lastCommandId: UUID? = null,
    // Explicit progress from outside reading records survives their correction/removal.
    val independentReached: Int? = cycle.reachedMax,
) {
    init {
        require(openSlot == if (cycle.status == CycleStatus.COMPLETE) null else 1)
    }
}

@Entity(
    tableName = "completion_facts",
    primaryKeys = ["cycleId"],
    foreignKeys = [ForeignKey(CycleRow::class, ["id"], ["cycleId"], onDelete = ForeignKey.CASCADE)],
)
internal data class CompletionRow(@Embedded val fact: CompletionFact)

@Entity(
    tableName = "reading_records",
    primaryKeys = ["id"],
    foreignKeys = [
        ForeignKey(CycleRow::class, ["bookId", "id"], ["bookId", "cycleId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index("bookId", "cycleId"),
        Index("cycleId", "rangeStart"),
        Index("readingDate"),
        Index(value = ["savedOrder"], unique = true),
    ],
)
internal data class RecordRow(
    @Embedded val input: RecordInput,
    val anchorAtSave: Int,
    val savedOrder: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun toRecord() = ReadingRecord(input, anchorAtSave, savedOrder, createdAt, updatedAt)
}

/** Initial span covers the whole interval, including overlap. Split spans can retain old priority. */
@Entity(
    tableName = "confirmation_spans",
    primaryKeys = ["recordId", "rangeStart"],
    foreignKeys = [
        ForeignKey(RecordRow::class, ["id"], ["recordId"], onDelete = ForeignKey.CASCADE),
    ],
)
internal data class ConfirmationSpan(
    val recordId: UUID,
    val rangeStart: Int,
    val rangeEnd: Int,
    val confirmationOrder: Long,
) {
    init {
        require(rangeStart > 0 && rangeEnd >= rangeStart && confirmationOrder > 0)
    }
}

@Entity(tableName = "tags", indices = [Index(value = ["normalized"], unique = true)])
internal data class TagRow(
    @PrimaryKey val id: UUID,
    val label: String,
    val normalized: String,
)

@Entity(
    tableName = "book_tags",
    primaryKeys = ["bookId", "tagId"],
    foreignKeys = [
        ForeignKey(BookRow::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(TagRow::class, ["id"], ["tagId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tagId")],
)
internal data class BookTagRow(val bookId: UUID, val tagId: UUID)

/** Retain a receipt across record deletion, without retaining deleted reading content. */
@Entity(
    tableName = "page_commands",
    foreignKeys = [ForeignKey(CycleRow::class, ["id"], ["cycleId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("cycleId")],
)
internal data class PageReceipt(@PrimaryKey val id: UUID, val cycleId: UUID, val digest: String)

@Entity(
    tableName = "book_notes", primaryKeys = ["id"],
    foreignKeys = [ForeignKey(BookRow::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId")],
)
internal data class BookNoteRow(@Embedded val note: BookNote)

@Entity(
    tableName = "cycle_reviews", primaryKeys = ["cycleId"],
    foreignKeys = [ForeignKey(CycleRow::class, ["id"], ["cycleId"], onDelete = ForeignKey.CASCADE)],
)
internal data class ReviewRow(@Embedded val review: CycleReview)

@Entity(
    tableName = "note_commands",
    foreignKeys = [ForeignKey(BookRow::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId")],
)
internal data class NoteReceipt(@PrimaryKey val id: UUID, val bookId: UUID, val digest: String)

@Entity(tableName = "personal_goals")
internal data class GoalRow(
    @Embedded val details: GoalDetails,
    val revision: UUID,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

// Deliberately independent of the card. Its removal must never cascade to earned XP.
@Entity(tableName = "personal_grants", primaryKeys = ["goalId"], indices = [Index(value = ["grantId"], unique = true)])
internal data class GrantRow(@Embedded val grant: PersonalGrant)

@Entity(tableName = "goal_commands")
internal data class GoalReceipt(@PrimaryKey val id: UUID, val digest: String)

/** Local only. A regular write invalidates a pending import, a restore also invalidates open forms. */
@Entity(tableName = "library_version")
internal data class LibraryVersion(
    @PrimaryKey val singleton: Int,
    val generation: Long,
    val revision: Long,
)
