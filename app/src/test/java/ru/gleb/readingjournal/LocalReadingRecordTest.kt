package ru.gleb.readingjournal

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.app.*
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.book.ReadingRecordDraft
import ru.gleb.readingjournal.ui.book.ReadingRecordInput
import ru.gleb.readingjournal.ui.book.recordDateInput
import ru.gleb.readingjournal.ui.library.LibraryState
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class LocalReadingRecordTest {
    private val book = Book(UUID(0, 10), "Остров", "Тест", 500)
    private val now = Instant.parse("2020-11-11T19:00:00Z")
    private val zone = ZoneId.of("Asia/Yekaterinburg")
    private val calendar = JournalCalendar(Clock.fixed(now, ZoneOffset.UTC), zone)
    private val today = LocalDate.of(2020, 11, 12)
    private val cycle = ReadingCycle(UUID(0, 20), book.id, 1, CycleStatus.READING,
        initialAnchor = 120, reachedMax = 200)
    private val commandId = UUID(0, 30)

    private fun fact(order: Long, range: IntRange, day: LocalDate): ConfirmedRecord {
        val input = RecordInput(UUID(1, order), book.id, cycle.id, day, range.first, range.last, RecordOrigin.RANGE)
        return ConfirmedRecord(ReadingRecord(input, 120, order, now, now), listOf(Confirmation(range, order)))
    }

    private fun edition(vararg cycles: CatalogCycle) = Catalog(
        listOf(CatalogEntry(book, now, cycles.toList(), emptySet())), emptyList(),
        JournalSettings(zone, true, DisplayPreferences()),
    ).toScreen(LibraryState()).editions.values.single()

    @Test fun sameDayKeysIdentifyOnlyTheIntendedFactAndPreserveItsOriginalRange() {
        val first = fact(4, 121..150, today)
        val second = fact(8, 111..130, today)
        val source = CatalogCycle(cycle, 7, listOf(first, second))
        val edition = edition(source)
        val shown = edition.cycles.single()
        assertEquals(shown.history, edition.details.history)
        assertEquals(listOf(4L, 8L), shown.history.map { it.id })
        assertEquals(listOf(30, 10), shown.history.map { it.pageCount })
        assertEquals(listOf(121..150, 111..130), shown.history.map { it.range })
        assertEquals(listOf(111..150), shown.confirmedRanges)
        assertEquals(40, shown.confirmed.value)
        val changed = ReadingRecordInput(today.minusDays(2), 109..130)
        val update = source.saveCommand(commandId, 8, 7, true, changed)
        assertEquals(PageChange.Edit(second.input.id, 7, changed.range, changed.date), update?.change)
        assertEquals(PageChange.Delete(first.input.id, 7), source.deleteCommand(4)?.change)
        assertNull(source.saveCommand(commandId, 5, 7, true, changed))
        assertNull(source.deleteCommand(5))
    }

    @Test fun positionUsesTheLiveAnchorEvenIfTheSnapshotPrecedesAnotherSave() {
        val source = CatalogCycle(cycle, 0, emptyList())
        val displayed = edition(source).cycles.single()
        assertEquals(today, calendar.today)
        val date = today.minusDays(2)
        val draft = ReadingRecordDraft(date.recordDateInput(), page = "180")
        val input = requireNotNull(draft.validate(today, displayed, false, null).input)
        val command = requireNotNull(source.saveCommand(commandId, null, 0, false, input))
        assertEquals(PageChange.Position(180, date), command.change)
        val current = cycle.projectPages(listOf(fact(1, 121..150, today)))
        assertEquals(151..180, current.newRecord(command, book.pageCount, calendar)?.pages)
        assertEquals(200, displayed.progress.reached)
        assertEquals(120, displayed.recordingAnchor)
    }

    @Test fun archivedHistoryCannotBecomeANewReadingInTheCurrentCycle() {
        val prior = CatalogCycle(cycle.copy(status = CycleStatus.COMPLETE), 3,
            listOf(fact(4, 121..150, today)), CompletionFact(cycle.id, now, today, true))
        val current = CatalogCycle(ReadingCycle(UUID(0, 21), book.id, 2, CycleStatus.READING), 0, emptyList())
        val edition = edition(current, prior)
        val active = edition.cycles.first()
        val archived = edition.cycles.last()
        assertTrue(ReadingTarget(edition.details, active).canAdd)
        assertFalse(ReadingTarget(edition.details, archived).canAdd)
        assertTrue(edition.details.history.isEmpty())
        assertNull(current.deleteCommand(4))
        val input = ReadingRecordInput(today, 122..150)
        assertEquals(prior.cycle.id, edition.sourceCycle(archived.id)?.saveCommand(commandId, 4, 3, true, input)?.cycleId)
        val map = current.saveCommand(commandId, null, 0, true, input)
        assertEquals(PageChange.Range(122..150, today), map?.change)
        assertEquals(current.cycle.id, map?.cycleId)
    }
}
