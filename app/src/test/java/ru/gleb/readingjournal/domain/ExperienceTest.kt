package ru.gleb.readingjournal.domain

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.app.LocalActivityIndex
import ru.gleb.readingjournal.app.LocalAnalytics
import ru.gleb.readingjournal.app.awardNotice
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.achievements.*
import java.time.*
import java.util.UUID
import kotlin.random.Random

class ExperienceTest {
    private val today = LocalDate.of(2026, 11, 12)
    private val now = Instant.parse("2026-11-11T20:00:00Z")
    private val calendar = JournalCalendar(Clock.fixed(now, ZoneOffset.UTC), ZoneId.of("Asia/Yekaterinburg"))
    private val book = Book(UUID(1, 1), "Издание", "Автор", Int.MAX_VALUE)
    private val cycle = ReadingCycle(UUID(2, 1), book.id, 1, CycleStatus.READING)
    private val bonuses = listOf(25, 50, 100, 150, 200)
    private val thresholds = mapOf(
        XpTrack.STREAK to listOf(3, 7, 14, 30, 100),
        XpTrack.PAGES to listOf(100, 1000, 3000, 10000, 30000),
        XpTrack.CYCLES to listOf(1, 5, 10, 25, 50),
    )

    private fun record(i: Int, range: IntRange, date: LocalDate = today, target: ReadingCycle = cycle): ConfirmedRecord {
        val order = i.toLong()
        val input = RecordInput(UUID(3, order), book.id, target.id, date, range.first, range.last, RecordOrigin.RANGE)
        return ConfirmedRecord(ReadingRecord(input, 0, order, now, now), listOf(Confirmation(range, order)))
    }

    private fun finish(index: Int, ago: Long = 0): CatalogCycle {
        val read = cycle.copy(id = UUID(2, index.toLong()), ordinal = index, status = CycleStatus.COMPLETE)
        return CatalogCycle(read, 1, emptyList(), CompletionFact(read.id, now.minusSeconds(ago * 86400), today.minusDays(ago), true))
    }

    private fun index(records: List<ConfirmedRecord>, completed: List<CatalogCycle> = emptyList()) =
        LocalActivityIndex(listOf(CatalogEntry(book, now, completed + CatalogCycle(cycle, 1, records), emptySet())))

    private fun view(index: LocalActivityIndex) = LocalAnalytics(index, calendar, JournalPeriod.ALL)

    @Test fun personalAmountsAndRequiredFieldsHaveTheSameBoundsOutsideTheForm() {
        val goal = GoalDetails("Цель", "Условие", 0)
        val grant = PersonalGrant(1, UUID(2, 1), today, 0)
        assertEquals(600, goal.copy(nominal = 600).nominal)
        assertEquals(600, grant.copy(actualXp = 600).actualXp)
        for (invalid in listOf(Int.MIN_VALUE, -1, 601, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { goal.copy(nominal = invalid) }
            assertThrows(IllegalArgumentException::class.java) { grant.copy(actualXp = invalid) }
        }
        assertThrows(IllegalArgumentException::class.java) { goal.copy(title = " ") }
        assertThrows(IllegalArgumentException::class.java) { goal.copy(condition = "\n") }
    }

    @Test fun personalHistoryIncludesDeletedAndZeroGrantsWhileAllSixWindowsShareOneLevel() {
        val entry = CatalogEntry(book, now, listOf(finish(2),
            CatalogCycle(cycle, 0, listOf(record(1, 1..100, today.minusDays(15))))), emptySet())
        fun grant(id: Long, days: Long, xp: Int) = PersonalGrant(id, UUID(6, id), today.minusDays(days), xp)
        val grants = listOf(grant(1, 0, 0), grant(2, 6, 150), grant(3, 7, 200), grant(4, 30, 301),
            grant(5, 366, 600), grant(6, 0, 50).copy(active = false))
        val goals = listOf(1L, 2L, 6L).map { PersonalGoal(GoalRef(it, UUID(9, it)), GoalDetails("Цель $it", "Условие", 500)) }
        val sample = LocalActivityIndex(listOf(entry), personal = PersonalCollection(goals, grants))
        val all = view(sample).achievements
        assertEquals(1501L, all.xp.total)
        assertEquals(listOf(100L, 100L, 50L, 1251L), all.sources.map { it.total })
        assertEquals(listOf("mine-6", "mine-1", "mine-2"), all.cards.filterIsInstance<PersonalCard>().map { it.key })
        assertEquals(listOf(false, false, false, false, true, true), all.cards.map { it.complete })
        val personal = all.history.filter { it.source == Source.PERSONAL }
        assertEquals(listOf(0, 150, 200, 301, 600), personal.map { it.amount })
        assertEquals(listOf("mine-3", "mine-4", "mine-5"), personal.mapNotNull { it.deletedKey })
        val expected = mapOf(
            JournalPeriod.TODAY to listOf(0L, 100, 25, 0),
            JournalPeriod.DAYS_7 to listOf(0L, 100, 25, 150),
            JournalPeriod.DAYS_30 to listOf(100L, 100, 50, 350),
            JournalPeriod.DAYS_90 to listOf(100L, 100, 50, 651),
            JournalPeriod.YEAR to listOf(100L, 100, 50, 651),
            JournalPeriod.ALL to listOf(100L, 100, 50, 1251),
        )
        for (period in JournalPeriod.entries) {
            val analytics = LocalAnalytics(sample, calendar, period)
            val state = analytics.achievements
            assertSame(all.xp, state.xp)
            assertSame(state.xp, analytics.statistics.xp)
            assertEquals(all.history, state.history)
            assertEquals(all.cards, state.cards)
            assertEquals(Source.entries, state.sources.map { it.source })
            assertEquals(expected.getValue(period), state.sources.map { it.selected })
            assertEquals(state.xp.total, state.sources.sumOf { it.total })
        }
    }

    @Test fun pendingPersonalGoalsPrecedeCompletedTracksAndZeroIsComplete() {
        val entry = CatalogEntry(book, now, listOf(CatalogCycle(cycle, 0, listOf(record(1, 1..30000)))), emptySet())
        val goals = listOf(1L, 2L).map { PersonalGoal(GoalRef(it, UUID(9, it)), GoalDetails("Цель", "Условие", 0)) }
        val grant = PersonalGrant(1, UUID(6, 1), today, 0)
        val sample = LocalActivityIndex(listOf(entry), personal = PersonalCollection(goals, listOf(grant)))
        assertEquals(listOf("streak", "completed_cycles", "mine-2", "reading_pages", "mine-1"),
            view(sample).achievements.cards.map { it.key })
    }

    @Test fun allFifteenInclusiveBoundariesInProjectionCardsAndFirstCrossings() {
        assertEquals(thresholds.keys.toList(), XpTrack.entries)
        assertEquals(bonuses, XpTier.entries.map { it.bonus })
        for ((track, limits) in thresholds) {
            assertEquals(limits, track.thresholds)
            for ((i, threshold) in limits.withIndex()) for (delta in -1..1) {
                val count = threshold + delta
                val sample = when (track) {
                    XpTrack.PAGES -> index(listOf(record(1, 1..count)))
                    XpTrack.STREAK -> index(List(count) { record(it + 1, it + 1..it + 1, today.minusDays(it.toLong())) })
                    XpTrack.CYCLES -> index(emptyList(), List(count) { finish(it + 2, it.toLong()) })
                }
                val result = view(sample)
                val card = result.achievements.cards.filterIsInstance<TrackCard>().single { it.track == track }
                val earned = i + if (delta < 0) 0 else 1
                assertEquals(count.toLong(), card.progress)
                assertEquals(earned, card.stages.count { it.status == AwardStatus.EARNED })
                assertEquals(bonuses.take(earned).sum(), card.stages.filter { it.date != null }.sumOf { it.tier.bonus })
                assertEquals(limits.getOrNull(earned), card.next?.threshold)
                assertEquals(earned == 5, card.complete)
                for ((n, stage) in card.stages.withIndex()) {
                    val expected = when {
                        n >= earned -> null
                        track == XpTrack.PAGES -> today
                        else -> today.minusDays((count - limits[n]).toLong())
                    }
                    assertEquals(expected, stage.date)
                }
                assertSame(result.statistics.xp, result.achievements.xp)
            }
        }
    }

    @Test fun maximumJumpAndGlobalProgressStayFixedAcrossEveryPeriod() {
        val records = List(100) { record(it + 1, it * 300 + 1..it * 300 + 300, today.minusDays(it.toLong())) }
        val sample = index(records, List(50) { finish(it + 2) })
        val result = sample.activity.experience
        assertEquals(15, result.earned.size)
        assertEquals(ExperienceAmounts(30000, 5000, 1575), result.amounts)
        assertEquals(36575L, result.level.total)
        val global = view(sample).achievements
        for (period in JournalPeriod.entries) {
            val analytics = LocalAnalytics(sample, calendar, period)
            val state = analytics.achievements
            assertSame(global.xp, analytics.statistics.xp)
            assertSame(state.xp, analytics.statistics.xp)
            assertEquals(global.history, state.history)
            assertEquals(global.cards, state.cards)
            assertTrue(state.cards.all { it.complete })
            assertEquals(state.xp.total, state.sources.sumOf { it.total })
            assertEquals(analytics.statistics.snapshot.pages.value, state.sources.first().selected)
            assertEquals(65, state.history.size)
            val window = calendar.window(period)
            assertEquals(state.history.filter { it.date in window }.sumOf { it.amount.toLong() },
                state.sources.drop(1).sumOf { it.selected })
            assertEquals(SourceUi(Source.PERSONAL, 0L, 0L), state.sources.last())
        }
        val extra = view(index(records + record(101, 30001..30501), List(51) { finish(it + 2) }))
        assertEquals(37176L, extra.achievements.xp.total)
        assertEquals(1575L, extra.achievements.sources.single { it.source == Source.STAGES }.total)
    }

    @Test fun oneJumpAwardsEachStageOnceAndOnlyNewConfirmationsNotify() {
        val all = record(1, 1..3000)
        val add = PageCommand(all.input.id, book.id, cycle.id, PageChange.Range(1..3000, today))
        val before = view(index(emptyList()))
        val after = view(index(listOf(all)))
        assertEquals(3175L, after.achievements.xp.total)
        assertEquals("Страница за страницей · I, II, III · +175 XP", after.awardNotice(before, add))
        assertNull(after.awardNotice(after, add))
        val corrected = view(index(listOf(record(1, 1..999, today.minusDays(1)))))
        assertEquals(1024L, corrected.achievements.xp.total)
        assertEquals(today.minusDays(1), corrected.achievements.history.single().date)
        assertTrue(corrected.achievements.xp.level < after.achievements.xp.level)
        assertEquals("Искатель", corrected.achievements.xp.title)
        assertNull(corrected.awardNotice(before, add.copy(change = PageChange.Range(1..999, today.minusDays(1)))))
        assertNull(after.awardNotice(corrected, add.copy(change = PageChange.Edit(add.id, 1, 1..3000, today))))
        assertNull(before.awardNotice(after, add.copy(change = PageChange.Delete(add.id, 1))))
        assertTrue(before.achievements.history.isEmpty())
    }

    @Test fun firstDayOfBestRunSurvivesGapsButMovesOrDisappearsWhenEvidenceIsLost() {
        val rows = listOf(12, 11, 10, 6, 5, 4).map { record(it, it..it, today.minusDays(it.toLong())) }
        val key = StageKey(XpTrack.STREAK, XpTier.I)
        val sample = index(rows)
        assertEquals(0, view(sample).statistics.streak)
        assertEquals(today.minusDays(10), sample.activity.experience.earned[key])
        val moved = rows.filterNot { it.record.savedOrder == 11L }
        assertEquals(today.minusDays(4), index(moved).activity.experience.earned[key])
        val lost = moved.filterNot { it.record.savedOrder == 5L } + record(13, 12..12, today.minusDays(5))
        assertNull(index(lost).activity.experience.earned[key])
        assertEquals(4L, view(index(lost)).achievements.xp.total)
    }

    @Test fun historicalLegacyInactiveAndForeignFactsNeverCreateBonuses() {
        val valid = List(5) { finish(it + 2, it.toLong()) }
        val historical = List(10) {
            val row = finish(7 + it)
            row.copy(cycle = row.cycle.copy(historical = true))
        }
        val legacy = finish(17).copy(completion = null)
        val inactive = finish(18).copy(completion = finish(18).completion?.copy(active = false))
        val foreign = finish(19).copy(completion = finish(20).completion)
        val sample = index(emptyList(), historical + legacy + inactive + foreign + valid)
        assertEquals(ExperienceAmounts(0, 500, 75), sample.activity.experience.amounts)
        assertEquals(listOf(today.minusDays(4), today), sample.activity.experience.earned.values.toList())
        val state = view(sample).achievements
        val pages = state.cards.filterIsInstance<TrackCard>().single { it.track == Track.PAGES }
        assertNull(pages.progress)
        assertTrue(pages.stages.all { it.status == AwardStatus.UNKNOWN && it.date == null })
        val exact = historical.first().cycle.copy(endedOn = DateValue.Day(today))
        val later = CatalogCycle(exact, 1, listOf(record(1, 1..100, target = exact)))
        assertEquals(ExperienceAmounts(100, 0, 25), index(emptyList(), listOf(later)).activity.experience.amounts)
    }

    @Test fun exactIntegerLevelBoundariesRankStepsAndOverflowProtection() {
        val names = mapOf(1 to "Искатель", 5 to "Ученик", 10 to "Исследователь", 20 to "Хранитель знаний",
            30 to "Мудрец I", 40 to "Мудрец II", 50 to "Мудрец III", 60 to "Мудрец IV")
        var threshold = 0L
        for (n in 1..1000) {
            val price = 200L + 50L * (n - 1)
            assertEquals(threshold, levelThreshold(n))
            if (n > 1) assertEquals(n - 1, ExperienceLevel(threshold - 1).level)
            val level = ExperienceLevel(threshold)
            assertEquals(n, level.level)
            assertEquals(price, level.nextCost)
            assertEquals(0L, level.inLevel)
            assertEquals(1L, ExperienceLevel(threshold + 1).inLevel)
            if (n < 70) assertEquals(names.entries.last { n >= it.key }.value, level.toUi().title)
            if (n >= 30) assertEquals(1 + (n - 30) / 10, level.rank.degree)
            threshold += price
        }
        val high = ExperienceLevel(Long.MAX_VALUE)
        assertTrue(high.inLevel in 0L until high.nextCost)
        assertEquals(Long.MAX_VALUE, levelThreshold(high.level) + high.inLevel)
        assertTrue(high.toUi().title.length < 100)
        assertThrows(ArithmeticException::class.java) { levelThreshold(high.level + 1) }
        assertThrows(IllegalArgumentException::class.java) { ExperienceLevel(-1) }
    }

    @Test fun randomOverlapsAndDeletionsMatchIndependentPerPageOwnershipAndCalendarOracle() {
        val rng = Random(1103)
        repeat(120) {
            val rows = List(28) {
                val start = rng.nextInt(1, 161)
                record(it + 1, start..start + rng.nextInt(30), today.minusDays(rng.nextLong(20)))
            }.shuffled(rng)
            for (survivors in listOf(rows, rows.drop(rng.nextInt(1, rows.size)))) {
                val owners = mutableMapOf<Int, LocalDate>()
                for (row in survivors.sortedBy { it.record.savedOrder }) {
                    for (page in row.input.pages) owners.putIfAbsent(page, row.input.readingDate)
                }
                val days = owners.values.groupingBy { it }.eachCount().toSortedMap()
                val xp = index(survivors).activity.experience
                assertEquals(owners.size.toLong(), xp.amounts.pages)
                val sorted = owners.values.sorted()
                val hundredth = sorted.getOrNull(99)
                assertEquals(hundredth, xp.earned[StageKey(XpTrack.PAGES, XpTier.I)])
                for ((i, length) in thresholds.getValue(XpTrack.STREAK).withIndex()) {
                    val day = days.keys.firstOrNull { end -> (0 until length).all { end.minusDays(it.toLong()) in days } }
                    assertEquals(day, xp.earned[StageKey(XpTrack.STREAK, XpTier.entries[i])])
                }
                val replay = index(survivors.reversed()).activity.experience
                assertEquals(xp.earned, replay.earned)
                assertEquals(xp.amounts, replay.amounts)
            }
        }
    }
}
