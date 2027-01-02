package ru.gleb.readingjournal

import androidx.lifecycle.SavedStateHandle
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.demo.*
import ru.gleb.readingjournal.ui.achievements.*
import ru.gleb.readingjournal.ui.analytics.contribution
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.*

class AchievementsTest {
    private val model = ReadingDemoViewModel(SavedStateHandle())
    private val state get() = model.state.value.achievements
    private fun scenario(value: DemoScenario) = model.onAction(DemoAction.SelectScenario(value))
    private fun change(action: PersonalAction) = model.onAction(ChangePersonal(action))

    @Test fun allFifteenInclusiveThresholdsAndBonuses() {
        val catalog = mapOf(
            Track.STREAK to listOf(3, 7, 14, 30, 100),
            Track.PAGES to listOf(100, 1000, 3000, 10000, 30000),
            Track.CYCLES to listOf(1, 5, 10, 25, 50),
        )
        assertEquals(catalog.keys.toList(), Track.entries)
        assertEquals(listOf("streak", "reading_pages", "completed_cycles"), Track.entries.map { it.id })
        assertEquals(listOf(25, 50, 100, 150, 200), Tier.entries.map { it.bonus })
        val dates = List(5) { AnalyticsDemo.today }
        var maximum = 0
        for ((track, limits) in catalog) {
            assertEquals(limits, track.thresholds)
            for ((index, limit) in limits.withIndex()) {
                for (delta in -1..1) {
                    val card = trackCard(track, limit + delta, dates)
                    val reached = index + if (delta < 0) 0 else 1
                    assertEquals(Tier.entries.getOrNull(reached - 1), card.current?.tier)
                    assertEquals(limits.getOrNull(reached), card.next?.threshold)
                    assertEquals(reached == 5, card.complete)
                    assertEquals(reached, card.stages.count { it.date != null })
                    assertTrue(card.stages.drop(reached).all { it.status == AwardStatus.PENDING })
                    assertTrue(checkNotNull(card.fraction) in 0f..1f)
                }
            }
            val all = trackCard(track, limits.last(), dates)
            assertEquals(1f, all.fraction)
            assertEquals(525, all.stages.sumOf { it.tier.bonus })
            maximum += all.stages.sumOf { it.tier.bonus }
        }
        assertEquals(1575, maximum)
    }

    @Test fun firstCalendarCrossingsMatchPreparedContributionsAndBestStreak() {
        for (sample in listOf(DemoScenario.MULTIPLE, DemoScenario.MANY, DemoScenario.LONG_TEXT)) {
            scenario(sample)
            val snapshot = AnalyticsDemo.snapshot(model.state.value, FixtureLibrary())
            val days = snapshot.days.toSortedMap()
            val cards = state.cards.filterIsInstance<TrackCard>().associateBy { it.track }
            var sum = 0
            var last: LocalDate? = null
            var streak = 0
            val progress = days.map { (day, rows) ->
                sum += checkNotNull(rows.contribution())
                streak = if (last?.plusDays(1) == day) streak + 1 else 1
                last = day
                Triple(day, sum, streak)
            }
            assertEquals(sum.toLong(), cards.getValue(Track.PAGES).progress)
            assertEquals(progress.maxOf { it.third }.toLong(), cards.getValue(Track.STREAK).progress)
            for (stage in cards.getValue(Track.PAGES).stages) {
                assertEquals(progress.firstOrNull { it.second >= stage.threshold }?.first, stage.date)
            }
            for (stage in cards.getValue(Track.STREAK).stages) {
                assertEquals(progress.firstOrNull { it.third >= stage.threshold }?.first, stage.date)
            }
            val cycles = cards.getValue(Track.CYCLES)
            assertEquals(5L, cycles.progress)
            assertEquals(listOf(LocalDate.parse("2025-12-19"), LocalDate.parse("2026-11-22")),
                cycles.stages.mapNotNull { it.date })
        }
    }

    @Test fun aJumpHasOneRowPerTierAndNoTitleBonus() {
        scenario(DemoScenario.LONG_TEXT)
        val rows = state.history.filter { it.source == Source.STAGES && it.title.startsWith("Страница за страницей") }
        assertEquals(5, rows.map { it.title }.distinct().size)
        assertEquals(525, rows.sumOf { it.amount })
        assertTrue(rows.all { it.date == LocalDate.of(2025, 1, 1) })
        assertEquals(130165, state.xp.total)
        assertEquals(state.cards.sortedBy { it.complete }, state.cards)
        val old = state.history
        model.onAction(DemoAction.StepPeriod(Direction.NEXT))
        assertEquals(old, state.history)
    }

    @Test fun historicalAndUnknownExamplesDifferentiateZeroNoDateAndUnknown() {
        scenario(DemoScenario.HISTORICAL)
        val cards = state.cards.filterIsInstance<TrackCard>().associateBy { it.track }
        val pages = cards.getValue(Track.PAGES)
        assertNull(pages.progress)
        assertNull(pages.fraction)
        assertTrue(pages.stages.all { it.status == AwardStatus.UNKNOWN && it.date == null })
        assertEquals(0L, cards.getValue(Track.CYCLES).progress)
        assertTrue(state.history.isEmpty())
        assertEquals(0, state.xp.total)
        scenario(DemoScenario.EMPTY)
        state.cards.filterIsInstance<TrackCard>().forEach {
            assertEquals(0f, it.fraction)
            assertTrue(it.stages.all { stage -> stage.status == AwardStatus.PENDING && stage.date == null })
        }
    }

    @Test fun levelsCostsRanksAndMasteryAreExactAtBothSides() {
        val levels = listOf(1, 2, 3, 5, 10, 20, 30, 40, 50, 60, 110)
        val titles = listOf("Искатель", "Искатель", "Искатель", "Ученик", "Исследователь",
            "Хранитель знаний", "Мудрец I", "Мудрец II", "Мудрец III", "Мудрец IV", "Мудрец IX")
        for ((i, level) in levels.withIndex()) {
            val threshold = (1 until level).sumOf { 200 + 50 * (it - 1) }
            val xp = demoLevel(threshold)
            assertEquals(XpUi(level, titles[i], threshold.toLong(), 0, 200L + 50 * (level - 1)), xp)
            if (level > 1) assertEquals(level - 1, demoLevel(threshold - 1).level)
            assertEquals(1, demoLevel(threshold + 1).inLevel)
        }
        assertEquals(listOf(0L, 1100L, 3600L, 12350L, 26100L), state.ranks.take(5).map { it.threshold })
        assertEquals(5, Rank.entries.map { it.symbol.path }.toSet().size)
        val large = demoLevel(Int.MAX_VALUE)
        assertTrue(large.inLevel in 0 until large.nextCost)
    }

    @Test fun everyPeriodUsesOneGlobalLevelAndFourSources() {
        model.onAction(DemoAction.StepPeriod(Direction.PREVIOUS))
        for (period in Period.entries) {
            assertEquals(period, state.period)
            assertSame(model.state.value.statistics.xp, state.xp)
            assertEquals(listOf(1795L, 500, 325, 0), state.sources.map { it.total })
            assertEquals(XpUi(8, "Ученик", 2620, 170, 550), state.xp)
            assertEquals(state.sources.sumOf { it.total }, state.xp.total)
            assertEquals(model.state.value.statistics.snapshot.pages.value, state.sources.first().selected)
            if (period == Period.WEEK) assertEquals(listOf(89L, 100, 150, 0), state.sources.map { it.selected })
            if (period == Period.ALL) assertTrue(state.sources.all { it.total == it.selected })
            model.onAction(DemoAction.StepPeriod(Direction.NEXT))
        }
    }

    @Test fun formsAcceptOnlyWholeNominalAndRequiredText() {
        val valid = PersonalDraft("Текст", "Условие", "0")
        assertTrue(valid.valid)
        assertFalse(valid.copy(title = " ").valid)
        assertFalse(valid.copy(condition = "\t").valid)
        assertTrue(valid.copy(points = "600").valid)
        for (input in listOf("-1", "601", "1.5", "+1", "10 ", "1,5", "а", "", "4294967296")) {
            val invalid = valid.copy(points = input)
            assertFalse(invalid.valid)
            assertTrue(PersonalExamples().apply(PersonalAction.Save(null, invalid)).cards.isEmpty())
        }
    }

    @Test fun receiptIsOnceOnlyAndIndependentFromNominalUntilExplicitRevoke() {
        val draft = PersonalDraft("Моя цель", "Вслух", "150")
        change(PersonalAction.Save("mine-1", draft))
        assertEquals(2620, state.xp.total)
        repeat(2) { change(PersonalAction.Receive("mine-1")) }
        change(PersonalAction.Save("mine-1", draft.copy(title = "Другая цель", points = "200")))
        assertEquals(2770, state.xp.total)
        val card = state.cards.filterIsInstance<PersonalCard>().first { it.key == "mine-1" }
        assertEquals(PersonalAward(AnalyticsDemo.today, 150), card.award)
        assertEquals(200, card.draft.nominal)
        repeat(2) { change(PersonalAction.Revoke("mine-1")) }
        assertEquals(2620, state.xp.total)
        change(PersonalAction.Receive("mine-1"))
        change(PersonalAction.Delete("mine-1"))
        change(PersonalAction.Receive("mine-1"))
        assertTrue(state.cards.none { it.key == "mine-1" })
        assertEquals(2820, state.xp.total)
        assertEquals(200, state.history.single { it.deletedKey == "mine-1" }.amount)
        change(PersonalAction.Revoke("mine-1"))
        assertEquals(2620, state.xp.total)
    }

    @Test fun equalDeletedAwardsCanBeRevokedIndividually() {
        scenario(DemoScenario.EMPTY)
        for (key in listOf("mine-1", "mine-2")) {
            change(PersonalAction.Save(null, PersonalDraft("Цель", "Условие", "150")))
            change(PersonalAction.Receive(key))
            change(PersonalAction.Delete(key))
        }
        assertEquals(300, state.xp.total)
        assertEquals(listOf("mine-1", "mine-2"), state.history.map { it.deletedKey })
        change(PersonalAction.Revoke("mine-2"))
        assertEquals(150, state.xp.total)
        assertEquals("mine-1", state.history.single().deletedKey)
        assertEquals(AnalyticsDemo.today, state.history.single().date)
    }

    @Test fun zeroReceiptStillCompletesAndReorderingFollowsStatus() {
        scenario(DemoScenario.EMPTY)
        for (xp in listOf("0", "600")) change(PersonalAction.Save(null, PersonalDraft("Цель", "Текст", xp)))
        change(PersonalAction.Receive("mine-1"))
        assertEquals("mine-1", state.cards.last().key)
        assertTrue(state.cards.last().complete)
        assertEquals(0, state.history.single().amount)
        change(PersonalAction.Receive("mine-2"))
        assertEquals(3, state.xp.level)
        change(PersonalAction.Revoke("mine-2"))
        assertEquals(1, state.xp.level)
        assertEquals("mine-1", state.cards.last().key)
    }
}
