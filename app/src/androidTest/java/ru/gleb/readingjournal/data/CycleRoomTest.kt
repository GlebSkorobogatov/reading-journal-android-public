package ru.gleb.readingjournal.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.port.DependentFacts
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CycleRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val filename = "synthetic-f03-${UUID.randomUUID()}.db"
    private val folder = context.cacheDir.resolve("$filename-covers")
    private val now = Instant.parse("2026-11-11T20:00:00.123456789Z")
    private val zone = ZoneId.of("Asia/Yekaterinburg")
    private val today = LocalDate.of(2026, 11, 12)
    private val book = Book(UUID(0, 1), "Бумажный сад", "Синтетика", 300)
    private lateinit var db: JournalDatabase
    private lateinit var journal: RoomJournal
    private lateinit var catalog: RoomCatalog

    @Before fun open() = openAt(now)

    private fun openAt(time: Instant) {
        db = JournalDatabase.open(context, filename) { zone }
        journal = RoomJournal(db, Clock.fixed(time, ZoneOffset.UTC))
        catalog = RoomCatalog(db, journal, CoverFiles(folder))
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(filename)
        folder.deleteRecursively()
    }

    private fun reopen(time: Instant = now) {
        db.close()
        openAt(time)
    }

    private suspend fun create(status: CycleStatus, initial: Int = 0,
        start: DateValue = DateValue.Unknown, end: DateValue = DateValue.Unknown): ReadingCycle {
        catalog.save(EditionInput(book, emptySet(), initial, status, start, end), null)
        return journal.cycles(book.id).single()
    }

    private suspend fun command(cycle: ReadingCycle, change: CycleChange): CycleCommand {
        val revision = checkNotNull(db.journal().cycle(book.id, cycle.id)).revision
        return CycleCommand(UUID.randomUUID(), book.id, cycle.id, revision, change)
    }

    private suspend fun change(cycle: ReadingCycle, change: CycleChange) = journal.change(command(cycle, change))

    private suspend inline fun <reified T : Exception> rejects(block: () -> Unit): T {
        try { block() } catch (failure: Exception) { if (failure is T) return failure else throw failure }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    @Test fun wantedDeferResumeAndRereadPreserveTheOldCycleAndItsFacts() = runBlocking {
        val initial = create(CycleStatus.WANTED, initial = 280)
        change(initial, CycleTransition.START)
        val record = journal.append(RecordInput(UUID(0, 3), book.id, initial.id, today, 281, 300, RecordOrigin.POSITION))
        val reading = journal.cycles(book.id).single()
        assertEquals(CycleStatus.READING, reading.status)
        assertEquals(300, reading.reachedMax)
        assertNull(journal.completion(reading.id))
        change(reading, CycleTransition.DEFER)
        assertEquals(CycleStatus.DEFERRED, catalog.load().entries.single().cycle?.status)
        change(reading, CycleTransition.RESUME)
        assertEquals(reading, journal.cycles(book.id).single())
        change(reading, CycleTransition.COMPLETE)
        val saved = journal.cycles(book.id).single()
        val fact = journal.completion(saved.id)
        change(saved, CycleTransition.REREAD)
        reopen()
        val cycles = journal.cycles(book.id)
        assertEquals(saved, cycles.first())
        assertEquals(listOf(record), journal.records(saved.id))
        assertEquals(fact, journal.completion(saved.id))
        assertEquals(saved.copy(id = cycles.last().id, ordinal = 2, status = CycleStatus.READING,
            endedOn = DateValue.Unknown, initialAnchor = 0, reachedMax = 0), cycles.last())
        assertEquals(cycles.last(), catalog.load().entries.single().cycle)
        val current = catalog.load().entries.single()
        rejects<DependentFacts> {
            catalog.save(EditionInput(book.copy(pageCount = 299), emptySet(), 0, CycleStatus.READING), current)
        }
        assertEquals(book.pageCount, journal.book(book.id)?.pageCount)
    }

    @Test fun ordinaryConfirmationKeepsTheActualDayThroughDateEditsCancellationAndReopen() = runBlocking {
        val cycle = create(CycleStatus.READING)
        val complete = command(cycle, CycleTransition.COMPLETE)
        journal.change(complete)
        journal.change(complete)
        val fact = CompletionFact(cycle.id, now, today, active = true)
        assertEquals(fact, journal.completion(cycle.id))
        assertTrue(journal.settings().zoneLocked)
        val dates = listOf(DateValue.Day(today.minusDays(2)), DateValue.Month(YearMonth.of(2026, 11)),
            DateValue.YearOnly(Year.of(2026)), DateValue.Unknown)
        for (end in dates) {
            change(cycle, CycleChange.Dates(DateValue.Unknown, end))
            assertEquals(end, journal.cycles(book.id).single().endedOn)
            assertEquals(fact, journal.completion(cycle.id))
        }
        reopen(now.plusSeconds(86_400))
        assertEquals(fact, journal.completion(cycle.id))
        change(cycle, CycleTransition.REVOKE)
        assertEquals(fact.copy(active = false), journal.completion(cycle.id))
        assertEquals(cycle, journal.cycles(book.id).single())
        assertTrue(journal.settings().zoneLocked)
        assertEquals(CycleProblem.STALE, rejects<CycleConflict> { journal.change(complete) }.problem)
        change(cycle, CycleTransition.COMPLETE)
        assertEquals(fact.copy(confirmedAt = now.plusSeconds(86_400), confirmedOn = today.plusDays(1)), journal.completion(cycle.id))
    }

    @Test fun historicalCompletionHasItsOwnPrecisionAndNeverReceivesAnA2Timestamp() = runBlocking {
        val date = DateValue.YearOnly(Year.of(2001))
        val cycle = create(CycleStatus.COMPLETE, end = date)
        assertTrue(cycle.historical)
        assertEquals(date, cycle.endedOn)
        assertFalse(journal.settings().zoneLocked)
        assertNull(journal.completion(cycle.id))
        assertEquals(CycleProblem.STALE, rejects<CycleConflict> { change(cycle, CycleTransition.REVOKE) }.problem)
        assertEquals(cycle, journal.cycles(book.id).single())
        val exact = DateValue.Day(LocalDate.of(2001, 10, 14))
        change(cycle, CycleChange.Dates(DateValue.Unknown, exact))
        assertTrue(journal.settings().zoneLocked)
        change(cycle, CycleTransition.REREAD)
        reopen()
        assertTrue(journal.records(cycle.id).isEmpty())
        assertEquals(cycle.copy(endedOn = exact), journal.cycles(book.id).first())
        assertNull(journal.completion(cycle.id))
    }

    @Test fun concurrentRereadsAndRevokeCannotCreateASecondOpenCycle() = runBlocking {
        val cycle = create(CycleStatus.READING)
        change(cycle, CycleTransition.COMPLETE)
        val first = command(cycle, CycleTransition.REREAD)
        val second = first.copy(id = UUID.randomUUID())
        val conflicts = coroutineScope {
            listOf(first, first, second, second).map { request ->
                async(Dispatchers.IO) {
                    try { journal.change(request); null } catch (failure: CycleConflict) { failure.problem }
                }
            }.awaitAll()
        }
        assertEquals(2, conflicts.count { it == null })
        assertEquals(2, conflicts.count { it == CycleProblem.STALE })
        val before = journal.cycles(book.id)
        assertEquals(1, before.count { it.status != CycleStatus.COMPLETE })
        assertEquals(CycleProblem.OPEN_CYCLE, rejects<CycleConflict> { change(cycle, CycleTransition.REVOKE) }.problem)
        assertEquals(before, journal.cycles(book.id))
        assertTrue(checkNotNull(journal.completion(cycle.id)).active)

        val latest = before.last()
        change(latest, CycleTransition.COMPLETE)
        change(cycle, CycleTransition.REVOKE)
        assertEquals(cycle.id, catalog.load().entries.single().current?.cycle?.id)
        assertEquals(CycleStatus.READING, journal.cycles(book.id).first().status)
        assertTrue(checkNotNull(journal.completion(latest.id)).active)
    }

    @Test fun failureAfterCycleAndFactWritesRollsBackEverythingAndAllowsRetry() = runBlocking {
        val cycle = create(CycleStatus.READING)
        val complete = command(cycle, CycleTransition.COMPLETE)
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER reject_lock BEFORE UPDATE OF zoneLocked ON journal_settings
            WHEN NEW.zoneLocked = 1 BEGIN SELECT RAISE(ABORT, 'synthetic lock failure'); END""")
        rejects<android.database.SQLException> { journal.change(complete) }
        reopen()
        assertEquals(cycle, journal.cycles(book.id).single())
        assertNull(journal.completion(cycle.id))
        assertFalse(journal.settings().zoneLocked)
        assertEquals(complete.expectedRevision, db.journal().cycle(book.id, cycle.id)?.revision)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_lock")
        journal.change(complete)
        assertTrue(journal.settings().zoneLocked)
        assertTrue(checkNotNull(journal.completion(cycle.id)).active)
        // Verify the FK contract on this fixture without adding a library delete command.
        db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        assertNull(journal.completion(cycle.id))
        assertTrue(journal.cycles(book.id).isEmpty())
        assertTrue(journal.settings().zoneLocked)
    }

    @Test fun dateCommandsRecheckExistingExactReadingDaysAndPreserveThem() = runBlocking {
        val cycle = create(CycleStatus.READING)
        journal.append(RecordInput(UUID(0, 3), book.id, cycle.id, today.minusDays(2), 1, 1, RecordOrigin.RANGE))
        change(cycle, CycleTransition.COMPLETE)
        val saved = journal.cycles(book.id).single()
        val fact = journal.completion(cycle.id)
        val invalid = CycleChange.Dates(DateValue.Unknown, DateValue.Day(today.minusDays(3)))
        assertEquals(CycleProblem.DATES, rejects<CycleConflict> { change(cycle, invalid) }.problem)
        assertEquals(saved, journal.cycles(book.id).single())
        assertEquals(fact, journal.completion(cycle.id))
        assertEquals(today.minusDays(2), journal.records(cycle.id).single().input.readingDate)
    }
}
