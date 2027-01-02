package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.book.*
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId

class ReadingRecordTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val fixtures = ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books

    @Test fun exactDayAndPageBoundariesAreValidated() {
        val cycle = edition("coast").readingCycles().single()
        fun errors(date: String, page: String) =
            ReadingRecordDraft(date, page).validate(today, cycle, rangeInput = false, original = null).errors

        assertTrue(errors("16.12.2026", "180").isEmpty())
        assertTrue(errors("29.02.2024", "19").isEmpty())
        for (date in listOf("", "2026", "02.2026", "29.02.2025", "17.12.2026", "01.01.0000")) {
            assertTrue(date, RecordField.DATE in errors(date, "19"))
        }
        for (page in listOf("", "0", "-1", "18", "181", "2147483648", "1.5")) {
            assertTrue(page, RecordField.PAGE in errors("16.12.2026", page))
        }
    }

    @Test fun initialAnchorDoesNotFillTheMapAndBackdateDoesNotSelectAnEarlierAnchor() {
        val coast = edition("coast")
        val cycle = coast.readingCycles().single()
        assertEquals(listOf(ReadingMapSpan(1..180, false)), readingMapSpans(confirmedSpans(cycle.history), 180))
        val lower = save(coast, ReadingRecordDraft("15.12.2026", first = "2", last = "5"), range = true)
        assertEquals(18, lower.details.progress.reached)
        val added = save(lower, ReadingRecordDraft("14.12.2026", page = "22"))
        assertEquals(listOf(2..5, 19..22), added.details.history.map { it.range })
        assertEquals(8, added.details.confirmed.value)
        assertEquals(22, added.details.progress.reached)
        assertEquals(ReadingStatus.READING, added.details.status)
    }

    @Test fun reachedPositionDoesNotBecomeTheRecordingAnchorAndLastPageDoesNotCompleteTheCycle() {
        val coast = edition("coast")
        val source = coast.copy(details = coast.details.copy(progress = coast.details.progress.copy(reached = 50)))
        val first = save(source, ReadingRecordDraft("16.12.2026", page = "25"))
        assertEquals(19..25, first.details.history.single().range)
        assertEquals(50, first.details.progress.reached)
        val last = save(first, ReadingRecordDraft("16.12.2026", page = "180"))
        assertEquals(26..180, last.details.history.last().range)
        assertEquals(ReadingStatus.READING, last.details.status)
    }

    @Test fun mapChecksBothBoundsAndKeepsTheWholePartiallyOverlappingRange() {
        val atlas = edition("atlas")
        val cycle = atlas.readingCycles().first()
        fun range(first: String, last: String) = ReadingRecordDraft("01.01.2020", first = first, last = last)
        for ((first, last) in listOf("0" to "1", "4" to "3", "300" to "301", "190" to "196")) {
            assertNull(atlas.saveReadingRecord(cycle.id, null, range(first, last), true, today))
        }
        val saved = save(atlas, range("30", "35"), range = true)
        val added = saved.details.history.last()
        assertEquals(30..35, added.range)
        assertNull(added.pageCount)
        assertEquals(atlas.details.history, saved.details.history.dropLast(1))
        assertEquals(listOf(30..200), confirmedSpans(saved.details.history))
        assertEquals(171, saved.details.confirmed.value)
        assertEquals(200, saved.details.progress.reached)
    }

    @Test fun editingAndDeletingByIdKeepOtherFactsEvenWithEqualDatesAndOverlaps() {
        val atlas = edition("atlas")
        val cycle = atlas.readingCycles().first()
        val first = cycle.history[0]
        val second = cycle.history[1]
        val changedDay = ReadingRecordDraft(second.date.recordDateInput(), first = "189", last = "200")
        val edited = checkNotNull(atlas.saveReadingRecord(cycle.id, first.id, changedDay, true, today))
        assertEquals(first.copy(date = second.date), edited.details.history[0])
        assertEquals(second, edited.details.history[1])
        val deleted = checkNotNull(edited.deleteReadingRecord(cycle.id, first.id))
        val remaining = deleted.details.history.first()
        assertEquals(second.copy(pageCount = null), remaining)
        assertEquals(177..192, remaining.range)
        assertEquals(listOf(33..192), confirmedSpans(deleted.details.history))
        assertNull(deleted.deleteReadingRecord(cycle.id, first.id))
        assertNull(deleted.saveReadingRecord(cycle.id, first.id, changedDay, true, today))
        assertNull(deleted.saveReadingRecord(CycleId("unknown"), null, changedDay, true, today))
    }

    @Test fun archivedCycleDoesNotAcceptNewRecordsAndEditingDoesNotTouchCurrentCycle() {
        val atlas = edition("atlas")
        val done = checkNotNull(atlas.applyCycleAction(atlas.details.cycleId, ReadingCycleAction.COMPLETE, today))
        val current = checkNotNull(done.applyCycleAction(done.details.cycleId, ReadingCycleAction.REREAD, today))
        val archive = current.readingCycles().single { it.id == done.details.cycleId }
        val record = archive.history.first()
        val draft = ReadingRecordDraft("15.12.2026", first = "189", last = "200")
        assertNull(current.saveReadingRecord(archive.id, null, draft, true, today))
        val changed = checkNotNull(current.saveReadingRecord(archive.id, record.id, draft, true, today))
        assertEquals(current.details, changed.details)
        assertEquals(today.minusDays(1), changed.readingCycles().find { it.id == archive.id }?.history?.first()?.date)
    }

    @Test fun mapNeverAllocatesOneCellPerPageOrGuessesAnUnknownEnd() {
        val snapshots = listOf(
            BookReadingSample(today, 3..5, 3),
            BookReadingSample(today, Int.MAX_VALUE..Int.MAX_VALUE, 1),
        )
        assertEquals(listOf(
            ReadingMapSpan(1..2, false),
            ReadingMapSpan(3..5, true),
            ReadingMapSpan(6 until Int.MAX_VALUE, false),
            ReadingMapSpan(Int.MAX_VALUE..Int.MAX_VALUE, true),
        ), readingMapSpans(confirmedSpans(snapshots), Int.MAX_VALUE))
        assertTrue(readingMapSpans(emptyList(), null).isEmpty())
        assertEquals(ReadingMapSpan(3..5, true), readingMapSpans(confirmedSpans(snapshots.take(1)), null).last())
    }

    private fun edition(id: String) = checkNotNull(findEdition(BookId(id), FixtureLibrary(), fixtures))
    private fun save(edition: DemoEdition, draft: ReadingRecordDraft, range: Boolean = false) =
        checkNotNull(edition.saveReadingRecord(edition.details.cycleId, null, draft, range, today))
}
