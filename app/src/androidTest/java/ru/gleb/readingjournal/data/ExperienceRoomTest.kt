package ru.gleb.readingjournal.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.app.LocalAnalytics
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.achievements.Source
import ru.gleb.readingjournal.ui.library.LibraryState
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExperienceRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "synthetic-f11-${UUID.randomUUID()}.db"
    private val folder = context.cacheDir.resolve("$file-covers")
    private val zone = ZoneId.of("Asia/Yekaterinburg")
    private val today = LocalDate.of(2026, 11, 12)
    private val now = Instant.parse("2026-11-11T20:00:00Z")
    private val book = Book(UUID(1, 1), "Бумажные звёзды", "Тест", 30000)
    private val cycle = ReadingCycle(UUID(1, 2), book.id, 1, CycleStatus.READING, initialAnchor = 180, reachedMax = 180)
    private lateinit var db: JournalDatabase
    private lateinit var clock: Clock
    private lateinit var journal: RoomJournal
    private lateinit var catalog: RoomCatalog

    @Before fun setup() = open(now)
    private fun open(instant: Instant) {
        clock = Clock.fixed(instant, ZoneOffset.UTC)
        db = JournalDatabase.open(context, file) { zone }
        journal = RoomJournal(db, clock)
        catalog = RoomCatalog(db, journal, CoverFiles(folder))
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(file)
        folder.deleteRecursively()
    }

    private suspend fun snapshot(expected: Long): LocalAnalytics {
        val result = catalog.load().toScreen(LibraryState(), clock).analytics
        val state = result.achievements
        assertSame(state.xp, result.statistics.xp)
        assertEquals(expected, state.xp.total)
        assertEquals(expected, state.sources.sumOf { it.total })
        assertEquals(expected, state.sources.first().total + state.history.sumOf { it.amount.toLong() })
        assertEquals(state.history.filter { it.source == Source.STAGES }.size, result.index.activity.experience.earned.size)
        return result
    }

    private suspend fun revision(id: UUID) = checkNotNull(db.journal().cycle(book.id, id)).revision
    private suspend fun transition(change: CycleChange, id: UUID = cycle.id): CycleCommand {
        val command = CycleCommand(UUID.randomUUID(), book.id, id, revision(id), change)
        journal.change(command)
        return command
    }

    @Test fun a2IsIndependentOfEveryEndPrecisionAndOneReconfirmationReplacesTheCancelledFact() = runBlocking {
        journal.insertBook(book, cycle)
        snapshot(0)
        transition(CycleTransition.DEFER)
        snapshot(0)
        transition(CycleTransition.RESUME)
        val complete = transition(CycleTransition.COMPLETE)
        journal.change(complete)
        val result = snapshot(125).achievements
        assertEquals(listOf(0L, 100L, 25L, 0L), result.sources.map { it.total })
        assertEquals(listOf(today, today), result.history.map { it.date })
        for (end in listOf(DateValue.Day(today.minusDays(2)), DateValue.Month(YearMonth.from(today)),
            DateValue.YearOnly(Year.from(today)), DateValue.Unknown)) {
            transition(CycleChange.Dates(DateValue.Unknown, end))
            assertEquals(result, snapshot(125).achievements)
        }
        db.close()
        open(now.plusSeconds(86400))
        assertEquals(result, snapshot(125).achievements)
        val revoke = transition(CycleTransition.REVOKE)
        journal.change(revoke)
        assertTrue(snapshot(0).achievements.history.isEmpty())
        transition(CycleTransition.COMPLETE)
        assertEquals(listOf(today.plusDays(1), today.plusDays(1)), snapshot(125).achievements.history.map { it.date })
    }

    @Test fun overlapRetainsFirstOwnerAndEditDeleteReplayAndReopenRebuildDates() = runBlocking {
        journal.insertBook(book, cycle)
        val first = PageCommand(UUID(2, 1), book.id, cycle.id, PageChange.Range(21..120, today))
        val next = PageCommand(UUID(2, 2), book.id, cycle.id, PageChange.Range(1..110, today.minusDays(12)))
        journal.applyPages(first)
        journal.applyPages(next)
        journal.applyPages(first)
        assertNull(journal.applyPages(first.copy(id = UUID(2, 3))))
        val initial = snapshot(145).achievements
        assertEquals(listOf(100L, 0L, 25L, 0L), initial.sources.map { it.selected })
        assertEquals(today, initial.history.single().date)
        val edit = PageCommand(UUID(2, 4), book.id, cycle.id, PageChange.Edit(first.id, revision(cycle.id),
            21..120, today.minusDays(16)))
        journal.applyPages(edit)
        journal.applyPages(edit)
        val moved = snapshot(145).achievements
        assertEquals(today.minusDays(16), moved.history.single().date)
        assertTrue(moved.sources.all { it.selected == 0L })
        val delete = PageCommand(UUID(2, 5), book.id, cycle.id, PageChange.Delete(first.id, revision(cycle.id)))
        journal.applyPages(delete)
        journal.applyPages(delete)
        assertNull(journal.applyPages(first))
        val inherited = snapshot(135).achievements
        assertEquals(today.minusDays(12), inherited.history.single().date)
        db.close()
        open(now)
        assertEquals(inherited, snapshot(135).achievements)
        journal.applyPages(PageCommand(UUID(2, 6), book.id, cycle.id, PageChange.Edit(next.id, revision(cycle.id),
            1..99, today)))
        assertTrue(snapshot(99).achievements.history.isEmpty())
    }

    @Test fun legacyAndHistoricalStatusesDoNotPayAndRereadsOwnTheirPagesAgain() = runBlocking {
        val old = cycle.copy(status = CycleStatus.COMPLETE, historical = true, endedOn = DateValue.Day(today))
        journal.insertBook(book, old)
        journal.insertCycle(old.copy(id = UUID(1, 3), ordinal = 2, historical = false))
        assertTrue(snapshot(0).achievements.history.isEmpty())
        val first = transition(CycleTransition.REREAD, UUID(1, 3)).id
        journal.applyPages(PageCommand(UUID(3, 1), book.id, first, PageChange.Range(1..30000, today)))
        assertEquals(5, snapshot(30525).achievements.history.size)
        transition(CycleTransition.COMPLETE, first)
        snapshot(30650)
        val next = transition(CycleTransition.REREAD, first).id
        journal.applyPages(PageCommand(UUID(3, 2), book.id, next, PageChange.Range(1..30000, today)))
        val second = transition(CycleTransition.COMPLETE, next)
        journal.change(second)
        val earned = snapshot(60750).achievements
        assertEquals(listOf(60000L, 200L, 550L, 0L), earned.sources.map { it.total })
        assertEquals(8, earned.history.size)
        transition(CycleTransition.REVOKE, next)
        val after = snapshot(60650).achievements
        assertEquals(1, after.history.count { it.source == Source.FINISH })
        assertEquals(6, after.history.count { it.source == Source.STAGES })
        db.close()
        open(now)
        assertEquals(after, snapshot(60650).achievements)
    }
}
