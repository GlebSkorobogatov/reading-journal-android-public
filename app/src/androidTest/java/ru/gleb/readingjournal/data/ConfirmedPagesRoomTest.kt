package ru.gleb.readingjournal.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.app.deleteCommand
import ru.gleb.readingjournal.app.saveCommand
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.ui.book.ReadingRecordInput
import ru.gleb.readingjournal.ui.book.BookStatisticsUi
import ru.gleb.readingjournal.ui.library.LibrarySort
import ru.gleb.readingjournal.ui.library.LibrarySortKey
import ru.gleb.readingjournal.ui.library.LibraryState
import ru.gleb.readingjournal.ui.library.sortBooks
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.port.DependentFacts
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ConfirmedPagesRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "synthetic-f04-${UUID.randomUUID()}.db"
    private val directory = context.cacheDir.resolve("$file-covers")
    private val clock = Clock.fixed(Instant.parse("2026-11-11T19:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 11, 12)
    private val book = Book(UUID(0, 1), "Осень", "Синтетика", 500)
    private val cycle = ReadingCycle(UUID(0, 2), book.id, 1, CycleStatus.READING, initialAnchor = 120, reachedMax = 170)
    private lateinit var db: JournalDatabase
    private lateinit var journal: RoomJournal
    private lateinit var catalog: RoomCatalog

    @Before fun open() {
        db = JournalDatabase.open(context, file) { ZoneId.of("Asia/Yekaterinburg") }
        journal = RoomJournal(db, clock)
        catalog = RoomCatalog(db, journal, CoverFiles(directory))
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(file)
        directory.deleteRecursively()
    }

    private fun reopen() {
        db.close()
        open()
    }

    private suspend inline fun <reified T : Exception> rejects(block: () -> Unit) {
        try { block() } catch (failure: Exception) { if (failure is T) return else throw failure }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    private fun command(change: PageChange, target: ReadingCycle = cycle) =
        PageCommand(UUID.randomUUID(), book.id, target.id, change)

    private suspend fun revision() = checkNotNull(db.journal().cycle(book.id, cycle.id)).revision

    @Test fun storedArchiveFeedsBookStatisticsAndExistingSortsAfterReopen() = runBlocking {
        val first = cycle.copy(rating = 8)
        journal.insertBook(book, first)
        journal.applyPages(command(PageChange.Range(121..140, today.minusDays(1)), first))
        change(CycleTransition.COMPLETE)
        change(CycleTransition.REREAD)
        val next = journal.cycles(book.id).last()
        journal.applyPages(command(PageChange.Range(121..130, today), next))
        val old = book.copy(id = UUID(0, 10), title = "Архив без записей")
        journal.insertBook(old, ReadingCycle(UUID(0, 11), old.id, 1, CycleStatus.COMPLETE, historical = true,
            endedOn = DateValue.YearOnly(Year.of(today.year - 1)), rating = 9))
        val zero = book.copy(id = UUID(0, 12), title = "Без записей")
        journal.insertBook(zero, cycle.copy(id = UUID(0, 13), bookId = zero.id, initialAnchor = 200, reachedMax = 200))
        reopen()

        val data = catalog.load().toScreen(LibraryState(), clock)
        val id = BookId(book.id.toString())
        val edition = data.editions.getValue(id)
        val entries = data.analytics.index.byBook.getValue(id)
        val all = BookStatisticsUi(id, book.title, edition.cycles, null, entries)
        val archive = BookStatisticsUi(id, book.title, edition.cycles, edition.cycles.last().id, entries)
        assertEquals(30L, all.pages.value)
        assertEquals(2L, all.records.value)
        assertEquals(1, all.completedCycles)
        assertEquals(20L, archive.pages.value)
        assertEquals(listOf(121..140), archive.selected?.confirmedRanges)
        assertEquals(listOf(121..140), archive.days.getValue(today.minusDays(1)).single().owned)
        assertEquals(listOf(30L, 0L), data.analytics.comparison.map { it.pages })
        assertEquals(30L, data.analytics.recordResults.all?.bookPages)

        val books = data.library.books
        assertEquals(4.0, books.single { it.id == id }.rating)
        fun firstBy(key: LibrarySortKey) = sortBooks(books, LibrarySort(key)).first().id.value
        assertEquals(book.id.toString(), firstBy(LibrarySortKey.LAST_READ))
        assertEquals(zero.id.toString(), firstBy(LibrarySortKey.PROGRESS))
        assertEquals(old.id.toString(), firstBy(LibrarySortKey.RATING))
    }
    private suspend fun pages() = journal.pages(book.id, cycle.id)
    private suspend fun change(action: CycleTransition) {
        journal.change(CycleCommand(UUID.randomUUID(), book.id, cycle.id, revision(), action))
    }

    @Test fun calendarUsesPersistedOwnersAndReassignsWithoutRewritingTheNeighbour() = runBlocking {
        journal.insertBook(book, cycle)
        val first = command(PageChange.Range(121..150, today))
        val second = command(PageChange.Range(111..130, today.minusDays(2)))
        journal.applyPages(first)
        val neighbour = requireNotNull(journal.applyPages(second))
        val display = journal.settings().display.copy(period = JournalPeriod.TODAY)
        journal.updateDisplay(display)

        suspend fun snapshot(): ReadingActivity {
            val state = catalog.load()
            assertEquals(display, state.settings.display)
            val source = state.entries.single().cycles.single()
            assertEquals(neighbour, source.records.single { it.input.id == second.id }.record)
            return ReadingActivity(state.entries).also { activity ->
                assertEquals(source.pages.count.toLong(), activity.days.values.sumOf { it.pages })
            }
        }

        reopen()
        val initial = snapshot()
        assertEquals(30L, initial.period(JournalCalendar(clock, journal.settings().zone), display.period).pages)
        assertEquals(10L, initial.days.getValue(today.minusDays(2)).pages)
        journal.applyPages(command(PageChange.Edit(first.id, revision(), 125..150, today.minusDays(1))))
        val moved = snapshot()
        assertFalse(today in moved.days)
        assertEquals(26L, moved.days.getValue(today.minusDays(1)).pages)
        assertEquals(listOf(111..124), moved.days.getValue(today.minusDays(2)).entries.single().owned)
        assertEquals(Streaks(2, 2), moved.streaks(today))

        journal.applyPages(command(PageChange.Delete(first.id, revision())))
        reopen()
        val remaining = snapshot()
        assertEquals(20L, remaining.days.values.single().pages)
        assertEquals(Streaks(0, 1), remaining.streaks(today))
    }

    @Test fun positionBackdateLowerMapAndReplaySurviveReopen() = runBlocking {
        journal.insertBook(book, cycle)
        val first = command(PageChange.Position(150, today))
        val results = List(6) { async(Dispatchers.IO) { journal.applyPages(first) } }.awaitAll()
        val saved = requireNotNull(results.distinct().single())
        assertEquals(120, saved.anchorAtSave)
        assertEquals(121..150, saved.input.pages)
        assertEquals(30, pages().count)
        assertEquals(170, journal.cycles(book.id).single().reachedMax)
        assertNull(journal.applyPages(command(PageChange.Position(110, today))))
        val lower = command(PageChange.Range(50..60, today))
        assertEquals(150, journal.applyPages(lower)?.anchorAtSave)
        val back = command(PageChange.Position(200, today.minusDays(10)))
        val upper = requireNotNull(journal.applyPages(back))
        assertEquals(151..200, upper.input.pages)
        assertEquals(150, upper.anchorAtSave)
        reopen()
        assertEquals(91, pages().count)
        assertEquals(200, pages().anchor)
        assertEquals(saved, journal.applyPages(first))
        journal.applyPages(command(PageChange.Delete(first.id, revision())))
        assertEquals(upper, journal.records(cycle.id).last())
        assertEquals(listOf(50..60, 151..200), pages().confirmed)
        journal.applyPages(command(PageChange.Delete(back.id, revision())))
        assertEquals(120, pages().anchor)
        assertEquals(170, journal.cycles(book.id).single().reachedMax)
        assertNull(journal.applyPages(first))
        assertEquals(11, pages().count)
    }

    @Test fun firstOwnerMovesWithItsDateAndDeletionReleasesAllRemainingConfirmations() = runBlocking {
        journal.insertBook(book, cycle)
        val first = command(PageChange.Position(150, today))
        val second = command(PageChange.Range(111..130, today.minusDays(2)))
        journal.applyPages(first)
        val untouched = requireNotNull(journal.applyPages(second))
        val duplicate = command(PageChange.Range(111..150, today))
        assertNull(journal.applyPages(duplicate))
        assertEquals(mapOf(first.id to 30, second.id to 10), pages().contributions)
        assertEquals(40, pages().count)
        val move = command(PageChange.Edit(first.id, revision(), 121..150, today.minusDays(1)))
        journal.applyPages(move)
        assertEquals(2L, db.journal().settings()?.lastOrder)
        assertEquals(OwnedPages(121..150, first.id, today.minusDays(1)), pages().owners.last())
        val remove = command(PageChange.Delete(first.id, revision()))
        journal.applyPages(remove)
        reopen()
        assertNull(journal.applyPages(remove))
        assertNull(journal.applyPages(move))
        assertNull(journal.applyPages(duplicate))
        assertEquals(listOf(untouched), journal.records(cycle.id))
        assertEquals(listOf(OwnedPages(111..130, second.id, today.minusDays(2))), pages().owners)
        assertEquals(20, pages().count)
        journal.applyPages(command(PageChange.Delete(second.id, revision())))
        assertTrue(journal.settings().zoneLocked)
        assertEquals(0, pages().count)
        assertEquals(3L, journal.applyPages(command(PageChange.Position(150, today)))?.savedOrder)
    }

    @Test fun editingRangeRetainsPriorityOnlyOnItsIntersectionAndRejectsStaleEdits() = runBlocking {
        journal.insertBook(book, cycle)
        val first = command(PageChange.Range(21..30, today))
        val second = command(PageChange.Range(26..45, today.minusDays(1)))
        journal.applyPages(first)
        val neighbor = journal.applyPages(second)
        assertEquals(15, pages().contributions[second.id])
        val edit = command(PageChange.Edit(first.id, revision(), 1..40, today))
        val after = journal.applyPages(edit)
        reopen()
        assertEquals(after, journal.applyPages(edit))
        rejects<CycleConflict> { journal.applyPages(edit.copy(id = UUID.randomUUID())) }
        rejects<IllegalArgumentException> { journal.applyPages(first.copy(change = PageChange.Range(1..3, today))) }
        assertEquals(listOf(3L, 1L, 3L), db.journal().spans(first.id).map { it.confirmationOrder })
        assertEquals(45, pages().count)
        assertEquals(mapOf(first.id to 30, second.id to 15), pages().contributions)
        assertEquals(neighbor, journal.records(cycle.id).last())
        journal.applyPages(command(PageChange.Edit(first.id, revision(), 1..20, today)))
        journal.applyPages(command(PageChange.Edit(first.id, revision(), 1..40, today)))
        assertEquals(20, pages().contributions[second.id])
        assertEquals(neighbor, journal.records(cycle.id).last())
    }

    @Test fun initialAnchorIsNotCoverageAndRereadStartsAnIndependentUnion() = runBlocking {
        journal.insertBook(book, cycle.copy(initialAnchor = 180, reachedMax = 180))
        assertEquals(0, pages().count)
        journal.applyPages(command(PageChange.Position(200, today)))
        assertEquals(listOf(181..200), pages().confirmed)
        assertEquals(20, pages().count)
        journal.applyPages(command(PageChange.Range(500..500, today)))
        assertEquals(CycleStatus.READING, journal.cycles(book.id).single().status)
        change(CycleTransition.COMPLETE)
        change(CycleTransition.REREAD)
        val next = journal.cycles(book.id).last()
        rejects<IllegalArgumentException> { journal.applyPages(command(PageChange.Position(400, today))) }
        assertEquals(0, journal.pages(book.id, next.id).anchor)
        journal.applyPages(command(PageChange.Range(181..200, today), next))
        assertEquals(20, journal.pages(book.id, next.id).count)
        assertEquals(21, pages().count)
    }

    @Test fun futureAndLateSqlFailureLeaveNoProgressReceiptLockOrSequence() = runBlocking {
        journal.insertBook(book, cycle)
        val first = command(PageChange.Position(250, today))
        rejects<IllegalArgumentException> { journal.applyPages(command(PageChange.Range(1..5, today.plusDays(1)))) }
        rejects<IllegalArgumentException> { journal.applyPages(command(PageChange.Position(501, today))) }
        rejects<IllegalArgumentException> { journal.applyPages(first.copy(bookId = UUID.randomUUID())) }
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_receipt BEFORE INSERT ON page_commands BEGIN SELECT RAISE(ABORT, 'test'); END")
        rejects<SQLiteConstraintException> { journal.applyPages(first) }
        reopen()
        assertEquals(0L, revision())
        assertEquals(0L, db.journal().settings()?.lastOrder)
        assertFalse(journal.settings().zoneLocked)
        assertEquals(cycle, journal.cycles(book.id).single())
        assertNull(db.journal().receipt(first.id))
        assertEquals(0, pages().count)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_receipt")
        assertEquals(1L, journal.applyPages(first)?.savedOrder)
    }

    @Test fun formWritesUseTheJournalDayAndNeverUnlockTheZoneAfterTheLastDeletion() = runBlocking {
        journal.insertBook(book, cycle)
        journal.changeZone(ZoneId.of("UTC"))
        assertEquals(today.minusDays(1), journal.calendar().today)
        val source = requireNotNull(catalog.load().entries.single().current)
        val id = UUID.randomUUID()
        val first = requireNotNull(source.saveCommand(id, null, source.revision, false,
            ReadingRecordInput(today, 121..150)))
        rejects<IllegalArgumentException> { journal.applyPages(first) }
        assertNull(db.journal().receipt(id))
        assertFalse(journal.settings().zoneLocked)
        val selected = ZoneId.of("Asia/Yekaterinburg")
        journal.changeZone(selected)
        assertEquals(today, journal.calendar().today)
        val saved = requireNotNull(journal.applyPages(first))
        assertEquals(saved, journal.applyPages(first))
        assertTrue(journal.settings().zoneLocked)
        rejects<IllegalStateException> { journal.changeZone(ZoneId.of("UTC")) }

        val active = requireNotNull(catalog.load().entries.single().current)
        val remove = requireNotNull(active.deleteCommand(saved.savedOrder))
        journal.applyPages(remove)
        reopen()
        assertNull(journal.applyPages(first))
        assertNull(journal.applyPages(remove))
        assertEquals(emptyList<ReadingRecord>(), journal.records(cycle.id))
        assertEquals(selected, journal.settings().zone)
        assertTrue(journal.settings().zoneLocked)
        rejects<IllegalStateException> { journal.changeZone(ZoneId.of("UTC")) }
    }

    @Test fun rejectedEditsAndDeletesKeepOwnershipAndRevisionUntilTheSameCommandSucceeds() = runBlocking {
        journal.insertBook(book, cycle)
        val original = requireNotNull(journal.applyPages(command(PageChange.Position(150, today))))
        val neighbor = requireNotNull(journal.applyPages(command(PageChange.Range(111..130, today))))
        val source = requireNotNull(catalog.load().entries.single().current)
        val edit = requireNotNull(source.saveCommand(UUID.randomUUID(), original.savedOrder, source.revision, true,
            ReadingRecordInput(today.minusDays(1), 125..160)))
        val delete = requireNotNull(source.deleteCommand(original.savedOrder))
        rejects<IllegalArgumentException> {
            journal.applyPages(edit.copy(change = (edit.change as PageChange.Edit).copy(day = today.plusDays(1))))
        }
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_write BEFORE INSERT ON page_commands BEGIN SELECT RAISE(ABORT, 'test'); END")
        for (pending in listOf(edit, delete)) {
            rejects<SQLiteConstraintException> { journal.applyPages(pending) }
            reopen()
            assertEquals(source, catalog.load().entries.single().current)
            assertNull(db.journal().receipt(pending.id))
            assertEquals(2L, db.journal().settings()?.lastOrder)
        }
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_write")
        val edited = requireNotNull(journal.applyPages(edit))
        assertEquals(edited, journal.applyPages(edit))
        rejects<CycleConflict> { journal.applyPages(delete) }
        assertEquals(listOf(edited, neighbor), journal.records(cycle.id))
        assertEquals(mapOf(original.input.id to 36, neighbor.input.id to 14), pages().contributions)
        assertEquals(today.minusDays(1), pages().owners.last().day)
    }

    @Test fun shrinkingChecksArchiveAndCommitsOnlyTheReviewedSetAtomically() = runBlocking {
        journal.insertBook(book, cycle.copy(initialAnchor = 420, reachedMax = 470))
        val old = command(PageChange.Range(420..450, today))
        journal.applyPages(old)
        val neighbor = journal.applyPages(command(PageChange.Range(350..365, today)))
        change(CycleTransition.COMPLETE)
        change(CycleTransition.REREAD)
        val next = journal.cycles(book.id).last()
        val recent = command(PageChange.Range(390..410, today), next)
        journal.applyPages(recent)
        val note = NoteCommand(UUID.randomUUID(), book.id, NoteChange.Write(BookNoteKind.NOTE, "Текст", 500))
        val quote = NoteCommand(UUID.randomUUID(), book.id, NoteChange.Write(BookNoteKind.QUOTE, "Цитата", 410))
        catalog.applyNote(note)
        catalog.applyNote(quote)
        val original = catalog.load().entries.single()
        val edit = EditionInput(book.copy(pageCount = 400, title = "Правка"), emptySet(), 0, CycleStatus.READING)
        val reached = PageReference.Reached(cycle.id)
        val repairs: PageRepairs = mapOf(
            PageReference.Note(note.id) to 400..400,
            PageReference.Note(quote.id) to null,
            PageReference.Initial(cycle.id) to 320..320,
            reached to 380..380,
            PageReference.Range(cycle.id, old.id) to 360..380,
            PageReference.Reached(next.id) to 400..400,
            PageReference.Range(next.id, recent.id) to 390..400,
        )
        assertEquals(repairs.keys, PageCountPlan(original, 400, 0).conflicts.keys)
        rejects<DependentFacts> { catalog.save(edit, original) }
        rejects<DependentFacts> { catalog.save(edit, original, confirmedRepairs = repairs - reached) }
        rejects<DependentFacts> { catalog.save(edit, original, confirmedRepairs = repairs - PageReference.Note(quote.id)) }
        rejects<DependentFacts> { catalog.save(edit, original, confirmedRepairs = repairs + (reached to null)) }
        rejects<DependentFacts> { catalog.save(edit, original, confirmedRepairs = repairs + (reached to 370..370)) }
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_metadata BEFORE UPDATE ON books BEGIN SELECT RAISE(ABORT, 'test'); END")
        rejects<SQLiteConstraintException> { catalog.save(edit, original, confirmedRepairs = repairs) }
        reopen()
        assertEquals(original, catalog.load().entries.single())
        assertEquals(3L, db.journal().settings()?.lastOrder)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_metadata")
        catalog.save(edit, original, confirmedRepairs = repairs)
        reopen()
        assertEquals(400, journal.book(book.id)?.pageCount)
        val notes = catalog.load().entries.single().notes
        assertEquals(mapOf("Текст" to 400, "Цитата" to null), notes.associate { it.text to it.page })
        assertEquals(380, pages().anchor)
        assertEquals(31, pages().count)
        assertEquals(15, pages().contributions[old.id])
        assertEquals(neighbor, journal.records(cycle.id).last())
        assertEquals(11, journal.pages(book.id, next.id).count)
        assertEquals(CycleStatus.READING, journal.cycles(book.id).last().status)
        assertTrue(checkNotNull(journal.completion(cycle.id)).active)
    }

    @Test fun changingAnInitialAnchorDoesNotFreezeProgressFromALaterRecord() = runBlocking {
        journal.insertBook(book, cycle)
        val upper = command(PageChange.Position(250, today))
        journal.applyPages(upper)
        val original = catalog.load().entries.single()
        val edit = EditionInput(book, emptySet(), 100, CycleStatus.READING)
        val corrections = mapOf<PageReference, IntRange>(PageReference.Initial(cycle.id) to 100..100)
        rejects<DependentFacts> { catalog.save(edit, original) }
        catalog.save(edit, original, confirmedRepairs = corrections)
        assertEquals(250, pages().anchor)
        assertEquals(120, journal.records(cycle.id).single().anchorAtSave)
        journal.applyPages(command(PageChange.Delete(upper.id, revision())))
        assertEquals(100, pages().anchor)
        assertEquals(170, journal.cycles(book.id).single().reachedMax)
    }

    @Test fun aChangedArchiveInvalidatesAnAlreadyReviewedVolumePlan() = runBlocking {
        journal.insertBook(book, cycle)
        val upper = command(PageChange.Position(450, today))
        journal.applyPages(upper)
        change(CycleTransition.COMPLETE)
        change(CycleTransition.REREAD)
        val original = catalog.load().entries.single()
        val corrections = mapOf(
            PageReference.Range(cycle.id, upper.id) to 121..350,
            PageReference.Reached(cycle.id) to 380..380,
        )
        val edit = EditionInput(book.copy(pageCount = 400), emptySet(), 0, CycleStatus.READING)
        journal.applyPages(command(PageChange.Edit(upper.id, revision(), 121..460, today)))
        rejects<CycleConflict> { catalog.save(edit, original, confirmedRepairs = corrections) }
        assertEquals(500, journal.book(book.id)?.pageCount)
        assertEquals(listOf(121..460), pages().confirmed)
    }
}
