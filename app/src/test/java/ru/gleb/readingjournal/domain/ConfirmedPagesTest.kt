package ru.gleb.readingjournal.domain

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.domain.model.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random

class ConfirmedPagesTest {
    private val now = Instant.parse("2026-11-12T00:00:00Z")
    private val calendar = JournalCalendar(Clock.fixed(now, ZoneOffset.UTC), ZoneId.of("UTC"))
    private val today = calendar.today
    private val cycle = ReadingCycle(UUID(0, 1), UUID(0, 2), 1, CycleStatus.READING,
        initialAnchor = 120, reachedMax = 470)

    private fun fact(order: Long, pages: IntRange, day: LocalDate = today): ConfirmedRecord {
        val input = RecordInput(UUID(1, order), cycle.bookId, cycle.id, day, pages.first, pages.last, RecordOrigin.RANGE)
        return ConfirmedRecord(ReadingRecord(input, 120, order, now, now), listOf(Confirmation(pages, order)))
    }

    private fun CyclePages.create(change: PageChange) =
        newRecord(PageCommand(UUID(1, 1), cycle.bookId, cycle.id, change), 500, calendar)

    @Test fun anchorDoesNotComeFromTheReachedMarkOrTheCalendar() {
        val empty = cycle.projectPages(emptyList())
        assertEquals(120, empty.anchor)
        assertEquals(0, empty.count)
        assertEquals(121..150, empty.create(PageChange.Position(150, today))?.pages)
        val initial = cycle.copy(initialAnchor = 180).projectPages(emptyList())
        val position = requireNotNull(initial.create(PageChange.Position(200, today.minusDays(2))))
        assertEquals(181..200, position.pages)
        val first = cycle.copy(initialAnchor = 180).projectPages(listOf(fact(1, position.pages)))
        assertEquals(20, first.count)
        assertEquals(listOf(181..200), first.confirmed)
        val withLower = cycle.projectPages(listOf(fact(1, 121..150), fact(2, 50..60)))
        assertEquals(150, withLower.anchor)
        assertNull(withLower.create(PageChange.Position(110, today)))
        assertNull(withLower.create(PageChange.Position(150, today)))
        assertEquals(151..160, withLower.create(PageChange.Position(160, today.minusYears(1)))?.pages)
    }

    @Test fun overlapIsCountedOnceIncludingWhenTheSecondRangeBridgesTwoRuns() {
        val first = fact(1, 1..10)
        val second = fact(2, 6..15)
        val pages = cycle.projectPages(listOf(second, first))
        assertEquals(15, pages.count)
        assertEquals(5, pages.contributions[second.input.id])
        assertEquals(listOf(1..15), pages.confirmed)
        assertNull(pages.create(PageChange.Range(3..15, today)))
        val third = fact(3, 11..30)
        assertEquals(15, cycle.projectPages(listOf(first, second, third)).contributions[third.input.id])
        val gap = cycle.projectPages(listOf(first, fact(4, 15..30)))
        assertEquals(listOf(1..10, 15..30), gap.confirmed)
        assertEquals(4..25, gap.create(PageChange.Range(4..25, today))?.pages)
    }

    @Test fun firstSavedSurvivingConfirmationOwnsItsDayRegardlessOfInputOrder() {
        val first = fact(1, 121..150)
        val earlier = today.minusDays(2)
        val second = fact(2, 111..130, earlier)
        val pages = cycle.projectPages(listOf(second, first))
        assertEquals(40, pages.count)
        assertEquals(listOf(OwnedPages(111..120, second.input.id, earlier),
            OwnedPages(121..150, first.input.id, today)), pages.owners)
        assertEquals(listOf(OwnedPages(111..130, second.input.id, earlier)), cycle.projectPages(listOf(second)).owners)
        assertEquals(111..130, second.input.pages)
    }

    @Test fun editKeepsOnlyRetainedPriorityEvenWhenExpandedAtBothEnds() {
        val old = fact(1, 10..20)
        var order = 2L
        val parts = old.revisedParts(1..30) { ++order }
        assertEquals(listOf(Confirmation(1..9, 3), Confirmation(10..20, 1), Confirmation(21..30, 3)), parts)
        val revised = ConfirmedRecord(old.record.copy(input = old.input.copy(rangeStart = 1, rangeEnd = 30)), parts)
        val second = fact(2, 5..25)
        val after = cycle.projectPages(listOf(revised, second))
        assertEquals(10, after.contributions[second.input.id])
        assertEquals(20, after.contributions[old.input.id])
        assertEquals(listOf(Confirmation(4..9, 3), Confirmation(10..11, 1)),
            revised.revisedParts(4..11) { error("Nothing new") })
        assertEquals(listOf(Confirmation(40..50, 4)), revised.revisedParts(40..50) { ++order })
    }

    @Test fun invalidDataCannotCreateOrContaminateAnotherCycle() {
        val empty = cycle.projectPages(emptyList())
        listOf(PageChange.Position(0, today), PageChange.Position(501, today),
            PageChange.Range(90..80, today), PageChange.Range(1..501, today),
            PageChange.Range(0..1, today), PageChange.Position(121, today.plusDays(1))).forEach { op ->
            assertThrows(IllegalArgumentException::class.java) { empty.create(op) }
        }
        val one = fact(1, 1..10)
        assertThrows(IllegalArgumentException::class.java) { one.copy(parts = listOf(Confirmation(2..10, 1))) }
        assertThrows(IllegalArgumentException::class.java) {
            cycle.copy(id = UUID(9, 9)).projectPages(listOf(one))
        }
    }

    @Test fun extremeSparseAndContiguousVolumesDoNotOverflow() {
        val end = Int.MAX_VALUE
        val sparse = cycle.projectPages(listOf(fact(1, 1..1), fact(2, end..end)))
        assertEquals(2, sparse.count)
        assertEquals(end, sparse.anchor)
        val full = cycle.projectPages(listOf(fact(1, 1..end - 1), fact(2, end..end)))
        assertEquals(end, full.count)
        assertEquals(listOf(1..end), full.confirmed)
    }

    @Test fun sweepMatchesAnIndependentPerPageOracleAcrossEditsAndDeletions() {
        val random = Random(42)
        val facts = mutableListOf<ConfirmedRecord>()
        val expected = mutableMapOf<UUID, MutableMap<Int, Long>>()
        for (order in 1L..300L) {
            val start = random.nextInt(1, 65)
            val range = start..random.nextInt(start, 65)
            if (facts.isEmpty() || random.nextInt(4) == 0) {
                val new = fact(order, range)
                facts.add(new)
                expected[new.input.id] = range.associateWith { order }.toMutableMap()
            } else {
                val index = random.nextInt(facts.size)
                val old = facts.removeAt(index)
                val previous = expected.remove(old.input.id).orEmpty()
                if (random.nextInt(4) != 0) {
                    val input = old.input.copy(rangeStart = range.first, rangeEnd = range.last)
                    facts.add(ConfirmedRecord(old.record.copy(input = input), old.revisedParts(range) { order }))
                    expected[input.id] = range.associateWith { previous[it] ?: order }.toMutableMap()
                }
            }
            val actual = cycle.projectPages(facts.shuffled(random))
            val owners = (1..64).mapNotNull { page ->
                expected.filterValues { page in it }.minByOrNull { it.value.getValue(page) }?.key
            }
            assertEquals(owners.size, actual.count)
            expected.keys.forEach { id -> assertEquals(owners.count { it == id }, actual.contributions[id]) }
        }
    }
}
