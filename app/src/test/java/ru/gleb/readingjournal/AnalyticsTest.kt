package ru.gleb.readingjournal

import androidx.lifecycle.SavedStateHandle
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.demo.*
import ru.gleb.readingjournal.ui.analytics.*
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.*

class AnalyticsTest {
    private val model = ReadingDemoViewModel(SavedStateHandle())
    private val library = FixtureLibrary()
    private fun snapshot() = AnalyticsDemo.snapshot(model.state.value, library)
    private fun allPeriods(scenario: DemoScenario, verify: (AnalyticsSnapshot) -> Unit) {
        model.onAction(DemoAction.SelectScenario(scenario))
        repeat(5) { model.onAction(DemoAction.StepPeriod(Direction.PREVIOUS)) }
        for (period in Period.entries) {
            val data = snapshot()
            assertEquals(period, data.period)
            verify(data)
            model.onAction(DemoAction.StepPeriod(Direction.NEXT))
        }
    }

    @Test fun everyChartWindowIsClippedAndConservesOverviewCounts() {
        listOf(DemoScenario.MULTIPLE, DemoScenario.MANY, DemoScenario.LONG_TEXT).forEach { scenario ->
            allPeriods(scenario) { data ->
                for (group in Grouping.entries) {
                    val bars = data.windows(group).asReversed().flatten()
                    assertEquals(data.statistics.snapshot.pages.value, bars.sumOf { checkNotNull(it.pages) })
                    assertEquals(data.today, bars.last().last)
                    assertTrue(bars.zipWithNext().all { (a, b) -> a.last.plusDays(1) == b.first })
                    assertTrue(bars.all { bar -> bar.entries.all { it.sample.date in bar.first..bar.last } })
                    assertTrue(bars.all { bar -> when (group) {
                        Grouping.DAY -> bar.first == bar.last
                        Grouping.WEEK -> bar.first.dayOfWeek <= bar.last.dayOfWeek
                        Grouping.MONTH -> bar.first.month == bar.last.month
                    } })
                }
            }
        }
    }

    @Test fun fixedRecordsAgreeWithPreparedRowsForEveryPeriod() {
        for (scenario in listOf(DemoScenario.MULTIPLE, DemoScenario.LONG_TEXT)) {
            allPeriods(scenario) { data ->
                val bars = data.windows(Grouping.DAY).asReversed().flatten()
                val entries = bars.flatMap { it.entries }
                val result = data.records.getValue(data.period)
                assertEquals(result.dayPages, bars.maxOf { checkNotNull(it.pages) })
                assertEquals(result.monthPages, entries.groupBy { YearMonth.from(it.sample.date) }.values
                    .maxOf { checkNotNull(it.totalPages()) })
                assertEquals(result.bookPages, entries.groupBy { it.bookId }.values.maxOf { checkNotNull(it.totalPages()) })
                assertEquals(result.bookPages, entries.filter { it.title == result.book }.totalPages())
                assertEquals(result.streak, bars.runningFold(0) { count, bar ->
                    if (bar.pages == 0L) 0 else count + 1
                }.max())
            }
        }
    }

    @Test fun exactDaysKeepIdsAndOverlapWithoutCountingTheOriginalRangeTwice() {
        val data = snapshot()
        val date = LocalDate.of(2026, 11, 17)
        val entries = data.days.getValue(date)
        assertEquals(24, entries.contribution())
        assertEquals(2, entries.size)
        val atlas = entries.single { it.bookId == BookId("atlas") }
        assertEquals(177..192, atlas.sample.range)
        assertEquals(12, atlas.sample.pageCount)
        assertEquals(CycleId("atlas-2"), atlas.cycleId)
        assertEquals(1L, atlas.sample.id)
        for (entry in data.days.values.flatten()) {
            val book = checkNotNull(AnalyticsDemo.edition(model.state.value, library, entry.bookId))
            assertEquals(entry.cycleId, book.details.cycleId)
            assertEquals(entry.sample, book.details.history.single { it.id == entry.sample.id })
        }
    }

    @Test fun comparisonIncludesZerosAndIgnoresPinsInactiveAndDuplicateTitles() {
        model.onAction(DemoAction.SelectScenario(DemoScenario.MANY))
        val week = snapshot().comparison
        assertEquals(15, week.size)
        assertEquals(listOf(24L, 12L) + List(13) { 0L }, week.map { it.pages })
        assertEquals(listOf("atlas", "garden"), week.take(2).map { it.book.id.value })
        assertEquals(2, week.count { it.book.title == week.first().book.title })
        assertEquals(week.map { it.book.id }.toSet(), model.state.value.reading.books.map { it.id }.toSet())
        model.onAction(DemoAction.StepPeriod(Direction.NEXT))
        assertEquals(listOf(168L, 84L), snapshot().comparison.take(2).map { it.pages })
        assertEquals(7, snapshot().completions.size)
    }

    @Test fun thresholdsHaveFiveLevelsAndMissingContributionIsNeverZero() {
        assertEquals(listOf(0, 1, 1, 2, 2, 3, 3, 4, 4), listOf(0, 1, 9, 10, 24, 25, 49, 50, 51).map(::heatLevel))
        val row = snapshot().days.values.first().first()
        assertNull(listOf(row.copy(sample = row.sample.copy(pageCount = null))).contribution())
        assertEquals(0, emptyList<EntryUi>().contribution())
    }

    @Test fun historicalCyclesHaveNeitherInventedDaysNorZeroPageResults() {
        allPeriods(DemoScenario.HISTORICAL) { data ->
            assertTrue(data.days.isEmpty())
            assertTrue(data.records.isEmpty())
            assertTrue(data.windows(Grouping.MONTH).isEmpty())
            assertEquals(2, data.completions.size)
            assertTrue(data.completions.all { it.contains("страницы —") })
            if (data.period == Period.ALL) assertNull(data.statistics.snapshot.pages.value)
        }
    }
}
