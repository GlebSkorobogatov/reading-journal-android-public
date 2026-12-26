package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.book.ReadingCycleAction
import ru.gleb.readingjournal.ui.book.toHistoricalDate
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryScenario
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId

class ReadingCyclesTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val library = FixtureLibrary(books = LibraryFixtures.books(LibraryScenario.MANY))
    private val reading = ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books
    private fun edition(id: String) = checkNotNull(findEdition(BookId(id), library, reading))
    private fun DemoEdition.use(action: ReadingCycleAction) =
        checkNotNull(applyCycleAction(details.cycleId, action, today))

    @Test fun postponingAndResumingKeepTheSameCycleAndHistory() {
        val atlas = edition("atlas")
        val deferred = atlas.use(ReadingCycleAction.POSTPONE)
        assertEquals(ReadingStatus.DEFERRED, deferred.details.status)
        assertEquals(atlas.details.cycleId, deferred.details.cycleId)
        assertEquals(atlas.details.progress, deferred.details.progress)
        assertEquals(atlas.details.history, deferred.details.history)
        assertEquals(atlas.earlierCycles, deferred.earlierCycles)
        assertNull(deferred.applyCycleAction(atlas.details.cycleId, ReadingCycleAction.REREAD, today))
        val resumed = deferred.use(ReadingCycleAction.CONTINUE)
        assertEquals(atlas.details, resumed.details)
        assertEquals(atlas.readingCycles(), resumed.readingCycles())
    }

    @Test fun completingAtAPartialMilestoneUsesExplicitActionAndDoesNotSynthesizePages() {
        val book = edition("coast")
        assertNull(book.applyCycleAction(CycleId("other-1"), ReadingCycleAction.COMPLETE, today))
        val completed = book.use(ReadingCycleAction.COMPLETE)
        assertEquals(ReadingStatus.COMPLETE, completed.details.status)
        assertEquals(today.toHistoricalDate(), completed.readingCycles().first().end)
        assertEquals(book.details.history, completed.details.history)
        assertEquals(book.details.progress, completed.details.progress)
        assertEquals(0, completed.details.confirmed.value)
        assertNull(completed.applyCycleAction(book.details.cycleId, ReadingCycleAction.COMPLETE, today))
    }

    @Test fun rereadingStartsAtZeroAndPreservesTheCompletedCycleAndReview() {
        val finished = edition("library-3")
        val before = finished.readingCycles().first()
        val new = finished.use(ReadingCycleAction.REREAD)
        assertNotNull(before.review)
        assertEquals(before, new.readingCycles()[1])
        assertEquals(ReadingStatus.READING, new.details.status)
        assertEquals(0, new.details.progress.reached)
        assertEquals(0, new.details.confirmed.value)
        assertTrue(new.details.history.isEmpty())
        assertNull(new.readingCycles().first().review)
        assertEquals(today.toHistoricalDate(), new.readingCycles().first().start)
        assertEquals(CycleId("library-3-2"), new.readingEntry().cycleId)
        assertNull(new.applyCycleAction(before.id, ReadingCycleAction.REREAD, today))
        assertTrue("Отзывы — 1" in new.deletionSummary())
        assertEquals(listOf(3, 2, 1), new.use(ReadingCycleAction.COMPLETE)
            .use(ReadingCycleAction.REREAD).readingCycles().map { it.number })
    }

    @Test fun datedHistoryKeepsTheOriginalOverlapAndItsActualContribution() {
        val atlas = edition("atlas")
        val entries = atlas.readingCycles().first().history
        assertEquals(189..200, entries[0].range)
        assertEquals(177..192, entries[1].range)
        assertEquals(12, entries[1].pageCount)
        assertEquals(168, entries.flatMap { it.range }.toSet().size)
        assertEquals(168, entries.sumOf { checkNotNull(it.pageCount) })
        assertTrue(entries[1].date < entries[0].date)
        assertEquals(DatePrecision.YEAR, atlas.earlierCycles.single().end.precision)
        assertNull(atlas.earlierCycles.single().confirmed.value)
    }

    @Test fun editsArchivedDatesAtTheirOwnPrecisionAndKeepsDatedEntries() {
        val atlas = edition("library-1")
        val current = atlas.readingCycles().first()
        val old = atlas.earlierCycles.first()
        val end = HistoricalDate(DatePrecision.YEAR, "2025")
        val changed = checkNotNull(atlas.correctCycleDates(old.id, old.start, end, today))
        assertEquals(end, changed.earlierCycles.first().end)
        assertEquals(old.history, changed.earlierCycles.first().history)
        assertEquals(current, changed.readingCycles().first())
        assertNull(atlas.correctCycleDates(old.id, old.start, HistoricalDate(DatePrecision.YEAR, "2024"), today))
        assertNull(atlas.correctCycleDates(old.id, today.plusDays(1).toHistoricalDate(), old.end, today))
        assertNull(atlas.correctCycleDates(current.id, current.start, today.toHistoricalDate(), today))
    }

    @Test fun shrinkingEditionStillRequiresExplicitCorrectionsForAnArchivedCycle() {
        val book = edition("atlas").use(ReadingCycleAction.COMPLETE).use(ReadingCycleAction.REREAD)
        val draft = book.draft.copy(pages = "195")
        val plan = checkNotNull(conflictPlan(book.details, book.draft, draft, book.corrections, book.earlierCycles))
        val reached = "atlas-2-reached"
        val range = "atlas-2-range-0"
        assertEquals(setOf(reached, range), plan.items.map { it.id }.toSet())
        val answers = mapOf(reached to ConflictAnswer("195"), range to ConflictAnswer("189", "195"))
        assertFalse(plan.valid(answers + (reached to ConflictAnswer("194"))))
        val edited = book.edit(draft, plan.resolve(answers))
        assertEquals(189..195, edited.earlierCycles.first().history.first().range)
        assertEquals(book.earlierCycles.first().history.first().date, edited.earlierCycles.first().history.first().date)
        assertNull(edited.earlierCycles.first().confirmed.value)
        assertEquals(0, edited.details.progress.reached)
    }

    @Test fun overviewEditionRemainsReachableFromLibraryAfterPostponement() {
        val atlas = edition("atlas")
        val deferred = atlas.use(ReadingCycleAction.POSTPONE)
        val updated = library.withEdition(deferred)
        assertEquals(ReadingStatus.DEFERRED, updated.books.single { it.id == atlas.id }.status)
        assertEquals(ReadingStatus.READING, updated.books.single { it.id == BookId("library-1") }.status)
        assertEquals(deferred, findEdition(atlas.id, updated, emptyList()))
        assertEquals(1, updated.withEdition(deferred).books.count { it.id == atlas.id })
        assertNull(updated.rangeOffer)
    }

    @Test fun unknownMilestoneRemainsUnknownWhenAnOverviewBookMovesToTheLibrary() {
        val unknown = ReadingDemoFixtures.create(DemoScenario.UNKNOWN_PROGRESS).books.single()
        val book = checkNotNull(findEdition(unknown.id, library, listOf(unknown)))
        val deferred = library.withEdition(book.use(ReadingCycleAction.POSTPONE))
        val row = deferred.books.single { it.id == book.id }
        assertNull(row.pages)
        assertNull(row.reached)
        assertNull(row.percent)
    }

    @Test fun rootCatalogUsesTheSameNewCycleIdWithoutLeakingOverviewFixturesAcrossScenarios() {
        val atlas = edition("atlas").use(ReadingCycleAction.COMPLETE)
        val reopened = atlas.use(ReadingCycleAction.REREAD)
        val libraryBook = edition("library-4").use(ReadingCycleAction.CONTINUE)
        val changes = mapOf(reopened.id to reopened, libraryBook.id to libraryBook)
        assertEquals(reopened.details.cycleId, changes.readingEntries(reading).single { it.id == reopened.id }.cycleId)
        assertEquals(listOf(libraryBook.id), changes.readingEntries(emptyList()).map { it.id })
    }
}
