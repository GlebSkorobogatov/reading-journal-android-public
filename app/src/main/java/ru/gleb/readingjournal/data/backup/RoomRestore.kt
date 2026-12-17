package ru.gleb.readingjournal.data.backup

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.domain.model.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal class LibraryChanged : IllegalStateException()

internal data class Restored<T>(val projection: T, val version: LibraryVersion, val cleanupComplete: Boolean)

/** The transaction never opens an external document or changes a cover file. */
internal class RoomRestore(
    private val db: JournalDatabase,
    private val catalog: RoomCatalog,
    private val clock: Clock,
    private val retireCovers: (Set<String>) -> Boolean,
) {
    private val dao = db.journal()

    suspend fun <T> replace(stage: RestoreStage, expected: LibraryVersion, project: (Catalog) -> T): Restored<T> =
        withContext(Dispatchers.IO) {
            val payload = stage.verified(clock.instant())
            RoomCatalog.fileLock.withLock {
                val oldKeys = mutableSetOf<String>()
                val result = db.withTransaction {
                    if (dao.version() != expected) throw LibraryChanged()
                    oldKeys.addAll(dao.covers())
                    replaceRows(payload)
                    check(dao.advanceGeneration() == 1)
                    // Verify what Room can actually read, including counters, converters and FK cascades.
                    check(db.backupSnapshot() == payload && dao.covers().isEmpty())
                    Restored(project(catalog.readCatalog()), dao.version(), cleanupComplete = true)
                }
                // withTransaction has returned. Never translate an orphan cleanup error into a rollback.
                val cleaned = try {
                    retireCovers(oldKeys - dao.covers().toSet())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                result.copy(cleanupComplete = cleaned)
            }
        }

    private suspend fun replaceRows(data: BackupPayload) {
        dao.clearBooks()
        dao.clearTags()
        dao.clearGoalReceipts()
        dao.clearGrants()
        dao.clearGoals()
        with(data.settings) {
            val display = DisplayPreferences(theme, layout, sortKey, direction, period)
            check(dao.update(SettingsRow(ZoneId.of(zone), zoneLocked, display, lastOrder)) == 1)
        }

        val dates = JournalConverters()
        // Local edit tokens are never copied out of the previous session or imported from the file.
        val revision = UUID.randomUUID().mostSignificantBits ushr 2
        for (b in data.books) with(b) {
            val book = Book(id.uuid(), title, author, pageCount, format, publisher, publicationYear, translator,
                isbn, edition, coverKey = null, manualOrder, pinOrder, publicationYearText)
            dao.insert(BookRow(book, Instant.parse(addedAt)))
        }
        for (c in data.cycles) with(c) {
            val cycle = ReadingCycle(id.uuid(), bookId.uuid(), ordinal, status, historical,
                dates.readCycleDate(startedOn), dates.readCycleDate(endedOn), initialAnchor, reachedMax,
                rating, ratedAt?.let(Instant::parse))
            dao.insert(CycleRow(cycle, revision = revision, independentReached = independentReached))
        }
        for (r in data.records) with(r) {
            val input = RecordInput(id.uuid(), bookId.uuid(), cycleId.uuid(), LocalDate.parse(readingDate),
                rangeStart, rangeEnd, origin)
            dao.insert(RecordRow(input, anchorAtSave, savedOrder, Instant.parse(createdAt), Instant.parse(updatedAt)))
        }
        for (part in data.spans) with(part) {
            dao.insert(ConfirmationSpan(recordId.uuid(), rangeStart, rangeEnd, confirmationOrder))
        }
        for (completion in data.completions) with(completion) {
            dao.store(CompletionRow(CompletionFact(cycleId.uuid(), Instant.parse(confirmedAt),
                LocalDate.parse(confirmedOn), active)))
        }
        for (tag in data.tags) dao.insert(TagRow(tag.id.uuid(), tag.label, tag.label.tagKey()))
        dao.insert(data.bookTags.map { BookTagRow(it.bookId.uuid(), it.tagId.uuid()) })
        for (note in data.notes) with(note) {
            dao.insert(BookNoteRow(BookNote(id.uuid(), bookId.uuid(), kind, text, page,
                Instant.parse(createdAt), Instant.parse(updatedAt), revision)))
        }
        for (review in data.reviews) with(review) {
            dao.insert(ReviewRow(CycleReview(cycleId.uuid(), text, Instant.parse(createdAt), Instant.parse(updatedAt))))
        }
        for (goal in data.goals) with(goal) {
            dao.insert(GoalRow(GoalDetails(title, condition, nominal, icon, accent), UUID.randomUUID(), id))
        }
        for (fact in data.grants) with(fact) {
            dao.store(GrantRow(PersonalGrant(goalId, grantId.uuid(), LocalDate.parse(confirmedOn), actualXp, active)))
        }
        // Even if all cards were deleted, their numbers must never be reused for orphaned grants.
        val sqlite = db.openHelper.writableDatabase
        sqlite.execSQL("DELETE FROM sqlite_sequence WHERE name = 'personal_goals'")
        sqlite.execSQL("INSERT INTO sqlite_sequence(name, seq) VALUES('personal_goals', ?)",
            arrayOf(data.settings.lastGoalId))
    }
}
