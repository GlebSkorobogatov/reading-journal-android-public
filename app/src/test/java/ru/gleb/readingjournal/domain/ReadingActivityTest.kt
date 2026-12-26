package ru.gleb.readingjournal.domain

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.app.LocalActivityIndex
import ru.gleb.readingjournal.app.LocalAnalytics
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.analytics.Grouping
import ru.gleb.readingjournal.ui.analytics.totalPages
import ru.gleb.readingjournal.ui.library.LibraryState
import java.time.*
import java.util.UUID
import kotlin.random.Random

class ReadingActivityTest {
    private val today = LocalDate.of(2026, 3, 30)
    private val now = Instant.parse("2026-03-30T09:00:00Z")
    private val calendar = JournalCalendar(Clock.fixed(now, ZoneOffset.UTC), ZoneId.of("Europe/Berlin"))
    private val book = Book(UUID(0, 1), "Издание", "Автор", Int.MAX_VALUE)
    private val current = ReadingCycle(UUID(0, 2), book.id, 1, CycleStatus.READING)

    private fun fact(order: Long, range: IntRange, date: LocalDate, cycle: ReadingCycle = current): ConfirmedRecord {
        val input = RecordInput(UUID(1, order), cycle.bookId, cycle.id, date, range.first, range.last, RecordOrigin.RANGE)
        return ConfirmedRecord(ReadingRecord(input, 0, order, now, now), listOf(Confirmation(range, order)))
    }

    private fun books(records: List<ConfirmedRecord>, vararg archives: CatalogCycle) = listOf(
        CatalogEntry(book, now, listOf(CatalogCycle(current, 1, records)) + archives, emptySet())
    )

    @Test fun emptyAndOnePageYesterdayHaveDifferentStreaksAndNoFixtureData() {
        val empty = LocalAnalytics(LocalActivityIndex(emptyList()), calendar, JournalPeriod.ALL)
        assertEquals(0L, empty.statistics.snapshot.pages.value)
        assertEquals(0L, empty.statistics.snapshot.completedCycles.value)
        assertEquals(0, empty.statistics.streak)
        assertEquals(0L, empty.statistics.xp.total)
        assertSame(empty.achievements.xp, empty.statistics.xp)
        assertTrue(empty.days.isEmpty())
        assertTrue(empty.windows(Grouping.WEEK).isEmpty())
        assertEquals(today.year, empty.earliestYear)
        val history = ReadingActivity(books(listOf(fact(1, 10..10, today.minusDays(1)))))
        assertEquals(Streaks(1, 1), history.streaks(today))
        assertEquals(Streaks(0, 1), history.streaks(today.plusDays(1)))
        assertEquals(0L, history.period(calendar, JournalPeriod.TODAY).pages)
        assertEquals(1L, history.period(calendar, JournalPeriod.ALL).pages)
    }

    @Test fun onlyNewPagesBridgeTheGapAndHistoryEditsCanReduceBest() {
        val prior = listOf(1L, 2L, 3L).map { fact(it, it.toInt()..it.toInt(), today.minusDays(it + 1)) }
        val without = prior + fact(4, 4..4, today)
        val zero = fact(5, 1..3, today.minusDays(1))
        val activity = ReadingActivity(books(without + zero))
        assertEquals(0L, activity.days.getValue(today.minusDays(1)).pages)
        assertEquals(Streaks(1, 3), activity.streaks(today))
        val bridged = without + fact(6, 1..5, today.minusDays(1))
        assertEquals(Streaks(5, 5), ReadingActivity(books(bridged)).streaks(today))
        assertEquals(Streaks(3, 3), ReadingActivity(books(bridged.filterNot { it.record.savedOrder == 2L })).streaks(today))
    }

    @Test fun ownershipIsGlobalBeforeWindowSelectionAndReassignmentKeepsDisjointFragments() {
        val original = fact(1, 5..8, today.minusDays(40))
        val next = fact(2, 1..10, today)
        val activity = LocalActivityIndex(books(listOf(next, original)))
        val selected = LocalAnalytics(activity, calendar, JournalPeriod.TODAY)
        assertEquals(6L, selected.statistics.snapshot.pages.value)
        val entry = selected.windows(Grouping.WEEK).single().single().entries.single()
        assertEquals(1..10, entry.sample.range)
        assertEquals(listOf(1..4, 9..10), entry.owned)
        assertEquals(2L, entry.sample.id)
        assertEquals(current.id.toString(), entry.cycleId.value)
        assertEquals(book.id.toString(), entry.bookId.value)
        val backdated = fact(2, 1..10, today.minusDays(50))
        val first = ReadingActivity(books(listOf(backdated, original)))
        assertEquals(6L, first.days.getValue(today.minusDays(50)).pages)
        assertEquals(4L, first.days.getValue(today.minusDays(40)).pages)
        val revised = fact(1, 6..10, today.minusDays(2)).copy(parts = original.revisedParts(6..10) { 3 })
        val after = ReadingActivity(books(listOf(backdated, revised)))
        assertEquals(7L, after.days.getValue(today.minusDays(50)).pages)
        assertEquals(3L, after.days.getValue(today.minusDays(2)).pages)
        assertEquals(10L, ReadingActivity(books(listOf(backdated))).days.values.single().pages)
    }

    @Test fun precisionNeverCreatesActivityAndCompletionsCountRereadsOnlyOnceEach() {
        val dates = listOf(DateValue.Day(today), DateValue.Day(today.minusDays(7)), DateValue.Month(YearMonth.of(2026, 2)),
            DateValue.YearOnly(Year.of(2026)), DateValue.Unknown, DateValue.Month(YearMonth.of(2025, 12)))
        val cycles = dates.mapIndexed { i, date ->
            val cycle = ReadingCycle(UUID(2, i.toLong()), book.id, i + 2, CycleStatus.COMPLETE,
                historical = i != 0, endedOn = date, initialAnchor = 300, reachedMax = 300)
            CatalogCycle(cycle, 1, emptyList(), CompletionFact(cycle.id, now, today, true).takeIf { i == 0 })
        }
        val index = LocalActivityIndex(books(emptyList(), *cycles.toTypedArray()))
        assertEquals(listOf(1, 1, 2, 2, 4, 6), JournalPeriod.entries.map { period ->
            val view = LocalAnalytics(index, calendar, period)
            assertTrue(view.days.isEmpty())
            assertEquals(0, view.statistics.streak)
            assertTrue(view.windows(Grouping.MONTH).isEmpty())
            if (period == JournalPeriod.ALL) {
                assertNull(view.statistics.snapshot.pages.value)
                assertNotNull(view.statistics.snapshot.pages.explanation)
            } else assertEquals(0L, view.statistics.snapshot.pages.value)
            checkNotNull(view.statistics.snapshot.completedCycles.value).toInt()
        })
    }

    @Test fun samePagesInAnotherCycleCountAgainAndSumsAreLong() {
        val reread = current.copy(id = UUID(0, 3), ordinal = 2, status = CycleStatus.COMPLETE, endedOn = DateValue.Day(today))
        val range = 1..Int.MAX_VALUE
        val index = LocalActivityIndex(books(listOf(fact(2, range, today)),
            CatalogCycle(reread, 1, listOf(fact(1, range, today, reread)), CompletionFact(reread.id, now, today, true))))
        val view = LocalAnalytics(index, calendar, JournalPeriod.ALL)
        assertEquals(4294967294L, view.statistics.snapshot.pages.value)
        assertEquals(4294967944L, view.statistics.xp.total)
        assertEquals(4294967294L, view.days.getValue(today).totalPages())
        assertEquals(4294967294L, view.windows(Grouping.MONTH).single().single().pages)
        assertEquals(4294967294L, view.recordResults.all?.bookPages)
        assertEquals(4294967294L, view.recordResults.all?.monthPages)
        assertEquals(1, view.statistics.streak)
        assertEquals(4, heatmapLevel(4294967294L))
    }

    @Test fun scopedRecordsAndActiveComparisonUseSharedOwnershipAndStableTies() {
        val other = book.copy(id = UUID(0, 7), author = "Второй автор")
        val otherCycle = current.copy(bookId = other.id, id = UUID(0, 8))
        val zero = book.copy(id = UUID(0, 9))
        val inactive = book.copy(id = UUID(0, 11))
        val finished = current.copy(bookId = inactive.id, id = UUID(0, 12), status = CycleStatus.COMPLETE,
            historical = true, endedOn = DateValue.Month(YearMonth.of(2025, 10)), reachedMax = 200)
        val source = books(listOf(
            fact(1, 16..35, today.withDayOfMonth(1)), fact(2, 36..55, today.minusDays(89)),
            fact(3, 11..15, today.minusDays(1)), fact(4, 1..10, today), fact(5, 10..12, today.minusDays(2)),
        )) + listOf(
            CatalogEntry(other, now, listOf(CatalogCycle(otherCycle, 1,
                listOf(fact(6, 1..10, today, otherCycle)))), emptySet()),
            CatalogEntry(zero, now, listOf(CatalogCycle(current.copy(bookId = zero.id, id = UUID(0, 10)),
                1, emptyList())), emptySet()),
            CatalogEntry(inactive, now, listOf(CatalogCycle(finished, 1, emptyList())), emptySet()),
        )
        val estimates = listOf(20L, 25, 45, 65, 45, 65)
        val recordBookPages = listOf(10L, 15, 35, 55, 35, 55)
        val monthPages = listOf(20L, 25, 45, 45, 45, 45)
        JournalPeriod.entries.forEachIndexed { i, period ->
            val settings = JournalSettings(calendar.zone, false, DisplayPreferences(period = period))
            // Deliberately reverse source order. Ties use edition ID and earlier calendar date.
            val screen = Catalog(source.reversed(), emptyList(), settings).toScreen(LibraryState(),
                Clock.fixed(now, ZoneOffset.UTC))
            val analytics = screen.analytics
            assertEquals(estimates[i], analytics.statistics.snapshot.pages.value)
            assertEquals(listOf(book.id, other.id, zero.id).map(UUID::toString),
                analytics.comparison.map { it.book.id.value })
            assertEquals(listOf(recordBookPages[i], 10L, 0L), analytics.comparison.map { it.pages })
            val records = analytics.recordResults
            val result = checkNotNull(records.selected)
            assertEquals(20L, result.dayPages)
            assertEquals(recordBookPages[i], result.bookPages)
            assertEquals(monthPages[i], result.monthPages)
            assertEquals(if (i == 0) 1 else 2, result.streak)
            assertEquals("${book.title} · ${book.author}", result.book)
            assertEquals("31 декабря 2025 г.", checkNotNull(records.all).day)
            assertEquals(55L, records.all.bookPages)
            assertTrue(records.coverage.contains("0 из 1"))
            assertTrue(analytics.completions.single().contains("Октябрь 2025 г. · страницы —"))
        }
    }

    @Test fun historicalCompletionAndZeroContributionDoNotSupplyRecordWinners() {
        val archived = current.copy(id = UUID(0, 3), ordinal = 2, status = CycleStatus.COMPLETE,
            historical = true, reachedMax = 120)
        val index = LocalActivityIndex(books(listOf(fact(1, 1..10, today.minusDays(8)), fact(2, 1..10, today)),
            CatalogCycle(archived, 1, emptyList())))
        assertNull(index.activity.best(calendar.window(JournalPeriod.DAYS_7)))
        val historyOnly = LocalActivityIndex(books(emptyList(), CatalogCycle(archived, 1, emptyList())))
        val data = LocalAnalytics(historyOnly, calendar, JournalPeriod.ALL)
        assertNull(data.recordResults.all)
        assertNull(data.recordResults.selected)
        assertTrue(data.recordResults.coverage.contains("Число страниц исторических прочтений неизвестно"))
        assertTrue(data.days.isEmpty())
    }

    @Test fun fiveHeatmapLevelsIncludeEveryEdge() {
        val pages = listOf(0L, 1, 2, 8, 9, 10, 11, 23, 24, 25, 26, 48, 49, 50, 51)
        assertEquals(listOf(0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4), pages.map(::heatmapLevel))
        assertThrows(IllegalArgumentException::class.java) { heatmapLevel(-1) }
    }

    @Test fun eachGroupingClipsTheSelectedPeriodAndConservesTheUnionAcrossBoundaries() {
        // March 30 is a Monday. The 90-day window starts on December 31, before January 1.
        val offsets = listOf(0L, 1, 2, 6, 7, 29, 30, 88, 89, 90, 760)
        val facts = offsets.mapIndexed { i, ago -> fact(i + 1L, i + 1..i + 1, today.minusDays(ago)) }
        val index = LocalActivityIndex(books(facts))
        val expected = listOf(1L, 4, 6, 9, 8, 11)
        for ((i, selection) in JournalPeriod.entries.withIndex()) {
            val view = LocalAnalytics(index, calendar, selection)
            assertEquals(expected[i], view.statistics.snapshot.pages.value)
            assertEquals(3, view.statistics.streak)
            for (group in Grouping.entries) {
                val bars = view.windows(group).asReversed().flatten()
                assertEquals(expected[i], bars.sumOf { checkNotNull(it.pages) })
                assertEquals(today, bars.last().last)
                assertTrue(bars.zipWithNext().all { (left, right) -> left.last.plusDays(1) == right.first })
                assertTrue(bars.all { item -> item.entries.all { it.sample.date in item.first..item.last } })
                assertTrue(bars.drop(1).all {
                    when (group) {
                        Grouping.DAY -> it.first == it.last
                        Grouping.WEEK -> it.first.dayOfWeek == DayOfWeek.MONDAY
                        Grouping.MONTH -> it.first.dayOfMonth == 1
                    }
                })
                if (selection == JournalPeriod.DAYS_90) assertEquals(LocalDate.of(2025, 12, 31), bars.first().first)
            }
        }
        val all = LocalAnalytics(index, calendar, JournalPeriod.ALL)
        val months = all.windows(Grouping.MONTH).flatten()
        assertTrue(months.any { it.last == LocalDate.of(2024, 2, 29) })
        val weeks = all.windows(Grouping.WEEK).flatten()
        assertTrue(weeks.any { it.first == LocalDate.of(2025, 12, 29) && it.last == LocalDate.of(2026, 1, 4) })
        assertEquals(11L, all.days.values.sumOf { checkNotNull(it.totalPages()) })
    }

    @Test fun localMidnightAndBothDstTransitionsUseCivilDays() {
        for ((date, hours) in listOf("2026-03-29" to 23L, "2026-10-25" to 25L)) {
            val day = LocalDate.parse(date)
            val start = day.atStartOfDay(calendar.zone).toInstant()
            val end = start.plusSeconds(hours * 3600)
            val index = LocalActivityIndex(books(listOf(fact(1, 1..1, day.minusDays(1)), fact(2, 2..3, day))))
            fun at(instant: Instant, zone: ZoneId = calendar.zone) = LocalAnalytics(index,
                JournalCalendar(Clock.fixed(instant, ZoneOffset.UTC), zone), JournalPeriod.TODAY)
            assertEquals(1L, at(start.minusNanos(1)).statistics.snapshot.pages.value)
            assertEquals(2L, at(start).statistics.snapshot.pages.value)
            assertEquals(2, at(end.minusNanos(1)).statistics.streak)
            assertEquals(2L, at(end.minusNanos(1)).statistics.snapshot.pages.value)
            assertEquals(0L, at(end).statistics.snapshot.pages.value)
            assertEquals(2, at(end).statistics.streak)
            assertEquals(0, at(end.plusSeconds(86400)).statistics.streak)
            assertEquals(1L, at(start, ZoneId.of("UTC")).statistics.snapshot.pages.value)
        }
        val midnight = Instant.parse("2026-12-31T19:00:00Z")
        val zone = ZoneId.of("Asia/Yekaterinburg")
        val next = JournalCalendar(Clock.fixed(midnight, ZoneOffset.UTC), zone)
        assertEquals(LocalDate.of(2027, 1, 1), next.today)
        val yearEnd = ReadingActivity(books(listOf(fact(1, 1..1, next.today.minusDays(1)))))
        assertEquals(0L, yearEnd.period(next, JournalPeriod.YEAR).pages)
        assertEquals(1L, yearEnd.period(next, JournalPeriod.DAYS_7).pages)
    }

    @Test fun randomChangesMatchIndependentPerPagePriorityAndDailyUnion() {
        val random = Random(805)
        val live = mutableMapOf<Long, ConfirmedRecord>()
        // The oracle materializes individual pages and their save priorities, without interval operations.
        val priorities = mutableMapOf<Long, Map<Int, Long>>()
        repeat(500) { index ->
            val order = index + 1L
            val target = live.keys.randomOrNull(random)
            val first = random.nextInt(1, 101)
            val range = first..random.nextInt(first, 101)
            val date = today.minusDays(random.nextLong(45))
            when {
                target == null || random.nextInt(4) == 0 -> {
                    live[order] = fact(order, range, date)
                    priorities[order] = range.associateWith { order }
                }
                random.nextInt(3) == 0 -> {
                    live.remove(target)
                    priorities.remove(target)
                }
                else -> {
                    val old = live.getValue(target)
                    live[target] = fact(target, range, date).copy(parts = old.revisedParts(range) { order })
                    val prior = priorities.getValue(target)
                    priorities[target] = range.associateWith { prior[it] ?: order }
                }
            }
            val union = priorities.values.flatMap { it.keys }.toSet()
            val expected = union.groupBy { page ->
                priorities.filterValues { page in it }.minBy { it.value.getValue(page) }.key
            }
            val daily = expected.entries.groupBy({ live.getValue(it.key).input.readingDate }, { it.value.size })
                .mapValues { it.value.sum().toLong() }
            val activity = ReadingActivity(books(live.values.shuffled(random)))
            assertEquals(union.size.toLong(), activity.days.values.sumOf { it.pages })
            assertEquals(daily, activity.days.filterValues { it.pages > 0 }.mapValues { it.value.pages })
            for (day in activity.days.values) for (entry in day.entries) {
                assertEquals(expected[entry.record.savedOrder].orEmpty().sorted(), entry.owned.flatMap { it.toList() })
            }
        }
    }
}
