package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.ui.analytics.Grouping
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.BookStatisticsUi
import ru.gleb.readingjournal.ui.book.confirmedSpans
import ru.gleb.readingjournal.ui.book.statisticsPages
import ru.gleb.readingjournal.ui.book.statisticsProgress
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.QuantityUi

class BookStatisticsTest {
    private val day = LocalDate.of(2026, 11, 17)
    private val active = BookReadingCycle(CycleId("book-2"), 2, ReadingStatus.READING,
        ReachedProgress(200, 300), listOf(
            BookReadingSample(day, 181..200, 20), BookReadingSample(day.minusDays(1), 175..185, 6),
        ), QuantityUi(26))
    private val past = BookReadingCycle(CycleId("book-1"), 1, ReadingStatus.COMPLETE,
        ReachedProgress(190, 300), listOf(BookReadingSample(day, 181..190, 10)), QuantityUi(10))
    private val historical = past.copy(id = CycleId("book-historical"), number = 0, historical = true,
        progress = ReachedProgress(null, 300), history = emptyList(), confirmed = QuantityUi(null, "Нет сведений"))

    private fun stats(vararg cycles: BookReadingCycle, selected: CycleId? = null) =
        BookStatisticsUi(BookId("book"), "Книга", cycles.toList(), selected)

    @Test fun scopesCountRepeatPagesPerCycleAndKeepSingleCycleProgress() {
        val all = stats(active, past)
        assertEquals(36L, all.pages.value)
        assertEquals(3L, all.records.value)
        assertEquals(200, all.progressCycle?.statisticsProgress?.reached)
        assertEquals(1, all.completedCycles)
        assertEquals(30L, all.windows(Grouping.DAY).single().last().pages)
        assertEquals(2, all.days.getValue(day).size)

        val one = stats(active, past, selected = past.id)
        assertEquals(10L, one.pages.value)
        assertEquals(1L, one.records.value)
        assertEquals(190, one.progressCycle?.statisticsProgress?.reached)
        assertEquals(past.id, one.days.getValue(day).single().cycleId)
        assertEquals(listOf(175..200), confirmedSpans(active.history))
        assertEquals(listOf(181..190), confirmedSpans(past.history))
    }

    @Test fun partialAndUnknownTotalsDoNotBecomeZero() {
        val all = stats(active, historical)
        assertEquals("Не менее 26 стр.", all.pages.label(" стр."))
        assertEquals("Не менее 2", all.records.label())
        assertEquals(1, all.cyclesWithRecords)
        assertTrue(all.incomplete)

        val one = stats(active, historical, selected = historical.id)
        assertNull(one.pages.value)
        assertNull(one.records.value)
        assertNull(one.progressCycle?.statisticsProgress?.reached)
        assertTrue(one.days.isEmpty())
        assertTrue(one.windows(Grouping.DAY).isEmpty())
        assertEquals(1, one.completedCycles)
    }

    @Test fun zeroAndMissingCyclesHaveDifferentMeaning() {
        val zero = active.copy(history = emptyList(), confirmed = QuantityUi(0))
        assertEquals(0L, stats(zero).pages.value)
        assertEquals(0L, stats(zero).records.value)
        assertFalse(stats(zero).incomplete)
        assertNull(stats(zero, historical).pages.value)
        assertNull(stats().pages.value)
        assertNull(stats().progressCycle)
        assertNull(stats(zero, selected = past.id).selected)
        val enteredAsHistorical = historical.copy(confirmed = QuantityUi(0), progress = ReachedProgress(0, 300))
        assertNull(enteredAsHistorical.statisticsPages.value)
        assertNull(enteredAsHistorical.statisticsProgress.reached)
    }

    @Test fun chartRetainsUnknownContributionAndOnlyUsesExactRecordDays() {
        val uncertain = active.copy(confirmed = QuantityUi(null, "Пересчёт недоступен"),
            history = active.history + BookReadingSample(day, 50..55, null))
        val all = stats(uncertain, past)
        assertEquals("Не менее 10 стр.", all.pages.label(" стр."))
        assertEquals(4L, all.records.value)
        assertEquals(6L, all.windows(Grouping.DAY).single().first().pages)
        assertNull(all.windows(Grouping.DAY).single().last().pages)
    }
}
