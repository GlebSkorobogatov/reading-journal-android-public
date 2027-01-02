package ru.gleb.readingjournal.data

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.data.local.ConfirmationSpan
import ru.gleb.readingjournal.data.local.CycleRow
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.local.RecordRow
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.Book
import ru.gleb.readingjournal.domain.model.CycleStatus
import ru.gleb.readingjournal.domain.model.DateValue
import ru.gleb.readingjournal.domain.model.DisplayPreferences
import ru.gleb.readingjournal.domain.model.JournalPeriod
import ru.gleb.readingjournal.domain.model.Layout
import ru.gleb.readingjournal.domain.model.ReadingCycle
import ru.gleb.readingjournal.domain.model.RecordInput
import ru.gleb.readingjournal.domain.model.RecordOrigin
import ru.gleb.readingjournal.domain.model.SortDirection
import ru.gleb.readingjournal.domain.model.SortKey
import ru.gleb.readingjournal.domain.model.Theme
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class JournalDatabaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val filename = "synthetic-f01-${UUID.randomUUID()}.db"
    private val now = Instant.parse("2026-11-12T19:00:00.123456789Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val utc = ZoneId.of("UTC")
    private val urals = ZoneId.of("Asia/Yekaterinburg")
    private val today = LocalDate.of(2026, 11, 12)
    private val book = Book(id(1), "Synthetic", "Fixture", 500)
    private val cycle = ReadingCycle(id(2), book.id, 1, CycleStatus.READING, initialAnchor = 120, reachedMax = 170)
    private val input = RecordInput(id(3), book.id, cycle.id, today, 121, 150, RecordOrigin.POSITION)
    private lateinit var db: JournalDatabase
    private lateinit var journal: RoomJournal

    private fun id(number: Long) = UUID(1, number)

    @Before fun create() {
        db = JournalDatabase.open(context, filename) { utc }
        journal = RoomJournal(db, clock)
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(filename)
    }

    private fun reopen() {
        db.close()
        db = JournalDatabase.open(context, filename) { error("Must not follow device zone on reopen") }
        journal = RoomJournal(db, clock)
    }

    private suspend inline fun <reified T : Exception> rejects(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected ${T::class.java.simpleName}")
        } catch (failure: Exception) {
            if (failure !is T) throw failure
        }
    }

    @Test fun currentSchemaCreationAndReopenPreserveTheNamedZoneAndLock() = runBlocking {
        assertEquals(7, db.openHelper.readableDatabase.version)
        assertFalse(journal.settings().zoneLocked)
        assertEquals(utc, journal.settings().zone)
        rejects<IllegalArgumentException> { journal.changeZone(ZoneOffset.ofHours(5)) }
        journal.insertBook(book, cycle)
        assertEquals(now, db.journal().book(book.id)?.addedAt)
        assertFalse(journal.settings().zoneLocked)
        journal.changeZone(urals)
        reopen()
        assertEquals(today.plusDays(1), journal.calendar().today)
        val saved = requireNotNull(journal.append(input.copy(readingDate = today.plusDays(1))))
        val display = DisplayPreferences(Theme.DARK, Layout.LIST, SortKey.TITLE, SortDirection.ASC, JournalPeriod.YEAR)
        journal.updateDisplay(display)
        reopen()
        assertEquals(urals, journal.settings().zone)
        assertTrue(journal.settings().zoneLocked)
        assertEquals(display, journal.settings().display)
        assertEquals(book, journal.book(book.id))
        assertEquals(listOf(cycle), journal.cycles(book.id))
        assertEquals(listOf(saved), journal.records(cycle.id))
        assertEquals(now, saved.createdAt)
        assertEquals(now, saved.updatedAt)
        assertEquals(today.plusDays(1), saved.input.readingDate)
        assertEquals(listOf(ConfirmationSpan(input.id, 121, 150, 1)), db.journal().spans(input.id))
        rejects<IllegalStateException> { journal.changeZone(utc) }
    }

    @Test fun partialCompletionIsNotADayAndOnlyExactCompletionLocks() = runBlocking {
        val unknown = cycle.copy(
            status = CycleStatus.COMPLETE, historical = true, initialAnchor = 0, reachedMax = null,
        )
        val year = unknown.copy(id = id(4), ordinal = 2, endedOn = DateValue.YearOnly(Year.of(2020)))
        val month = unknown.copy(
            id = id(5), ordinal = 3,
            startedOn = DateValue.Day(LocalDate.of(2024, 2, 29)),
            endedOn = DateValue.Month(YearMonth.of(2024, 3)),
        )
        journal.insertBook(book, unknown)
        journal.insertCycle(year)
        journal.insertCycle(month)
        reopen()
        assertEquals(listOf(unknown, year, month), journal.cycles(book.id))
        assertFalse(journal.settings().zoneLocked)
        journal.changeZone(urals)
        val exact = unknown.copy(id = id(6), ordinal = 4, endedOn = DateValue.Day(today))
        journal.insertCycle(exact)
        reopen()
        assertTrue(journal.settings().zoneLocked)
        assertEquals(exact, journal.cycles(book.id).last())
        assertTrue(journal.cycles(book.id).all { journal.records(it.id).isEmpty() })
    }

    @Test fun badDatesPagesAndCrossBookCommandsLeaveNoPartialFacts() = runBlocking {
        rejects<IllegalArgumentException> { journal.insertBook(book, cycle.copy(reachedMax = 501)) }
        assertNull(journal.book(book.id))
        rejects<IllegalArgumentException> {
            journal.insertBook(book, cycle.copy(status = CycleStatus.COMPLETE, endedOn = DateValue.Day(today.plusDays(1))))
        }
        assertNull(journal.book(book.id))
        journal.insertBook(book, cycle)
        journal.insertBook(book.copy(id = id(8)))
        rejects<IllegalArgumentException> { journal.append(input.copy(readingDate = today.plusDays(1))) }
        rejects<IllegalArgumentException> { journal.append(input.copy(rangeEnd = 501)) }
        rejects<IllegalArgumentException> { journal.append(input.copy(bookId = id(8))) }
        rejects<IllegalArgumentException> { journal.append(input.copy(rangeStart = 100)) }
        assertTrue(journal.records(cycle.id).isEmpty())
        assertFalse(journal.settings().zoneLocked)
        assertEquals(0L, db.journal().settings()?.lastOrder)
    }

    @Test fun sqliteRejectsOrphansMismatchedParentsAndDuplicateKeys() = runBlocking {
        val dao = db.journal()
        rejects<SQLiteConstraintException> { dao.insert(CycleRow(cycle)) }
        journal.insertBook(book, cycle)
        journal.insertBook(book.copy(id = id(8)))
        rejects<SQLiteConstraintException> { journal.insertBook(book) }
        rejects<SQLiteConstraintException> { journal.insertCycle(cycle.copy(id = id(4), status = CycleStatus.COMPLETE)) }
        rejects<SQLiteConstraintException> { journal.insertCycle(cycle.copy(id = id(5), ordinal = 2, status = CycleStatus.DEFERRED)) }
        val row = RecordRow(input, 120, 1, now, now)
        rejects<SQLiteConstraintException> { dao.insert(row.copy(input = input.copy(bookId = id(8)))) }
        rejects<SQLiteConstraintException> { dao.insert(row.copy(input = input.copy(cycleId = id(9)))) }
        rejects<SQLiteConstraintException> { dao.insert(ConfirmationSpan(id(10), 1, 2, 1)) }
        journal.append(input)
        rejects<SQLiteConstraintException> { dao.insert(row.copy(input = input.copy(id = id(11)))) }
        rejects<SQLiteConstraintException> { dao.insert(ConfirmationSpan(input.id, 121, 150, 1)) }
        assertEquals(1, journal.records(cycle.id).size)
    }

    @Test fun originalOverlapsOrderAndAnchorSurviveBackdatingDeletionAndReopen() = runBlocking {
        journal.insertBook(book, cycle)
        val first = requireNotNull(journal.append(input))
        val earlier = input.copy(
            id = id(4), rangeStart = 111, rangeEnd = 130, readingDate = today.minusDays(2), origin = RecordOrigin.RANGE,
        )
        val second = requireNotNull(journal.append(earlier))
        assertEquals(120, first.anchorAtSave)
        assertEquals(150, second.anchorAtSave)
        assertEquals(1L, first.savedOrder)
        assertEquals(2L, second.savedOrder)
        assertEquals(first.createdAt, second.createdAt)
        assertNull(journal.append(earlier.copy(id = id(5), rangeEnd = 150)))
        assertEquals(listOf(first, second), journal.records(cycle.id))
        val third = input.copy(id = id(6), rangeStart = 151, rangeEnd = 200, readingDate = today.minusDays(5))
        assertEquals(150, journal.append(third)?.anchorAtSave)
        assertEquals(200, journal.cycles(book.id).single().reachedMax)
        db.openHelper.writableDatabase.execSQL("DELETE FROM reading_records WHERE savedOrder = 1")
        reopen()
        assertTrue(db.journal().spans(input.id).isEmpty())
        assertEquals(listOf(ConfirmationSpan(earlier.id, 111, 130, 2)), db.journal().spans(earlier.id))
        assertEquals(listOf(earlier, third), journal.records(cycle.id).map { it.input })
        assertEquals(150, journal.records(cycle.id).last().anchorAtSave)
    }

    @Test fun deletingAllFactsDoesNotUnlockOrRecyclePriority() = runBlocking {
        journal.insertBook(book, cycle)
        journal.append(input)
        db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        reopen()
        assertTrue(journal.cycles(book.id).isEmpty())
        assertTrue(journal.records(cycle.id).isEmpty())
        assertTrue(db.journal().spans(input.id).isEmpty())
        assertTrue(journal.settings().zoneLocked)
        rejects<IllegalStateException> { journal.changeZone(urals) }
        val next = book.copy(id = id(11))
        val newCycle = cycle.copy(id = id(12), bookId = next.id)
        journal.insertBook(next, newCycle)
        assertEquals(2L, journal.append(input.copy(id = id(13), bookId = next.id, cycleId = newCycle.id))?.savedOrder)
    }

    @Test fun lateFailureRollsBackLockSequenceAndFactTogether() = runBlocking {
        journal.insertBook(book, cycle)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_span BEFORE INSERT ON confirmation_spans BEGIN SELECT RAISE(ABORT, 'fixture'); END",
        )
        rejects<SQLiteConstraintException> { journal.append(input) }
        reopen()
        assertEquals(0L, db.journal().settings()?.lastOrder)
        assertFalse(journal.settings().zoneLocked)
        assertTrue(journal.records(cycle.id).isEmpty())
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_span")
        assertEquals(1L, journal.append(input)?.savedOrder)
    }

    @Test fun outerRollbackAlsoRevertsAnExactCompletionAndItsBook() = runBlocking {
        rejects<IllegalStateException> {
            db.withTransaction {
                journal.insertBook(book, cycle.copy(status = CycleStatus.COMPLETE, endedOn = DateValue.Day(today)))
                assertTrue(journal.settings().zoneLocked)
                error("Synthetic failure after write")
            }
        }
        assertNull(journal.book(book.id))
        assertFalse(journal.settings().zoneLocked)
    }

    private suspend fun <T> race(count: Int, block: suspend (Int) -> T): List<T> = coroutineScope {
        val start = CompletableDeferred<Unit>()
        val jobs = List(count) { index -> async(Dispatchers.IO) { start.await(); block(index) } }
        start.complete(Unit)
        jobs.awaitAll()
    }

    @Test fun concurrentOpenCyclesHaveExactlyOneWinner() = runBlocking {
        journal.insertBook(book)
        val results = race(8) { index ->
            try {
                journal.insertCycle(cycle.copy(id = id(20L + index), ordinal = index + 1))
                true
            } catch (_: SQLiteConstraintException) {
                false
            }
        }
        assertEquals(1, results.count { it })
        assertEquals(1, journal.cycles(book.id).size)
    }

    @Test fun concurrentReplaysRepeatsAndDistinctWritesAreSerialized() = runBlocking {
        journal.insertBook(book, cycle)
        val replays = race(8) { journal.append(input) }
        val first = requireNotNull(replays.first())
        assertTrue(replays.all { it == first })
        rejects<IllegalArgumentException> { journal.append(input.copy(rangeEnd = 151)) }
        val lower = input.copy(rangeStart = 50, rangeEnd = 60, origin = RecordOrigin.RANGE)
        val copies = race(8) { journal.append(lower.copy(id = id(40L + it))) }
        assertEquals(1, copies.filterNotNull().size)
        race(8) { journal.append(lower.copy(id = id(50L + it), rangeStart = it + 1, rangeEnd = it + 1)) }
        reopen()
        assertEquals((1L..10L).toList(), journal.records(cycle.id).map { it.savedOrder })
        assertEquals(first, journal.append(input))
    }

    @Test fun concurrentZoneChangeAndFirstFactShareOneCommitOrder() = runBlocking {
        journal.insertBook(book, cycle)
        val result = race(2) { index ->
            if (index == 0) {
                try {
                    journal.changeZone(urals)
                    true
                } catch (_: IllegalStateException) {
                    false
                }
            } else {
                journal.append(input) != null
            }
        }
        assertTrue(result.last())
        assertEquals(if (result.first()) urals else utc, journal.settings().zone)
        assertTrue(journal.settings().zoneLocked)
        rejects<IllegalStateException> { journal.changeZone(ZoneId.of("Europe/Berlin")) }
    }

    @Test fun lostSettingsCannotResetTheLockEvenWhenNoFactsRemain() = runBlocking {
        journal.insertBook(book, cycle)
        journal.append(input)
        val raw = db.openHelper.writableDatabase
        raw.execSQL("DELETE FROM books")
        raw.execSQL("DELETE FROM journal_settings")
        reopen()
        rejects<IllegalStateException> { journal.settings() }
        rejects<IllegalStateException> { journal.insertBook(book) }
        assertNull(db.journal().settings())
        assertNull(journal.book(book.id))
    }

    @Test fun unavailablePersistedZoneFailsWithoutFallingBackToDeviceTime() = runBlocking {
        journal.insertBook(book, cycle)
        db.openHelper.writableDatabase.execSQL("UPDATE journal_settings SET zone = 'Invalid/Zone'")
        reopen()
        rejects<IllegalArgumentException> { journal.calendar() }
        rejects<IllegalArgumentException> { journal.append(input) }
        assertTrue(journal.records(cycle.id).isEmpty())
        db.openHelper.readableDatabase.query("SELECT zone FROM journal_settings").use {
            assertTrue(it.moveToFirst())
            assertEquals("Invalid/Zone", it.getString(0))
        }
    }

    @Test fun unrecognizedIdentityDoesNotReplaceSameVersionData() = runBlocking {
        journal.insertBook(book, cycle)
        db.openHelper.writableDatabase.execSQL("UPDATE room_master_table SET identity_hash = 'incompatible'")
        reopen()
        rejects<IllegalStateException> { journal.settings() }
        db.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(filename).path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            raw.rawQuery("SELECT title FROM books", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(book.title, it.getString(0))
            }
        }
    }

    @Test fun unsupportedNewerVersionFailsClosedAndLeavesRowsIntact() = runBlocking {
        journal.insertBook(book, cycle)
        journal.append(input)
        db.openHelper.writableDatabase.version = 8 // Deliberately unsupported marker, not a released schema.
        db.close()
        db = JournalDatabase.open(context, filename) { urals }
        rejects<IllegalStateException> { RoomJournal(db, clock).settings() }
        db.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(filename).path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertEquals(8, raw.version)
            raw.rawQuery("SELECT zone, zoneLocked, lastOrder FROM journal_settings", null).use {
                assertTrue(it.moveToFirst())
                assertEquals("UTC", it.getString(0))
                assertEquals(1, it.getInt(1))
                assertEquals(1L, it.getLong(2))
            }
            raw.rawQuery("SELECT rangeStart, rangeEnd FROM reading_records", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(121, it.getInt(0))
                assertEquals(150, it.getInt(1))
            }
        }
    }
}
