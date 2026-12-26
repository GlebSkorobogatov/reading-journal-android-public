package ru.gleb.readingjournal

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.demo.AnalyticsDemo
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import ru.gleb.readingjournal.ui.overview.BookId

@RunWith(AndroidJUnit4::class)
class AnalyticsFlowTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()
    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun click(tag: String) = node(tag).performScrollTo().performClick()
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun overview() = rule.onNodeWithContentDescription("Статистика").performClick()
    private fun demo(scenario: DemoScenario) = rule.runOnIdle {
        ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java].onAction(DemoAction.SelectScenario(scenario))
    }
    private fun enter(route: String) {
        click("overview-$route")
        node("page-$route").assertIsDisplayed()
        node("chrome-tabs").assertDoesNotExist()
        node("placeholder-content").assertDoesNotExist()
    }
    private fun vertical(tag: String) =
        node(tag).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun horizontal(tag: String) =
        node(tag).fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()

    @Test fun overviewKeepsPeriodAndScrollWithoutEmbeddingAnalytics() {
        overview()
        click("period-NEXT")
        for (route in listOf("ReadingDynamics", "ActivityCalendar", "ReadingRecords")) {
            node("overview-$route").performScrollTo()
            val offset = vertical("statistics-feed")
            enter(route)
            back()
            node("selected-period").assertTextEquals("30 дней")
            node("overview-$route").assertIsDisplayed()
            assertEquals(offset, vertical("statistics-feed"), 1f)
            node("chrome-tabs").assertIsDisplayed()
            node("reading-chart").assertDoesNotExist()
            node("heatmap-scroll").assertDoesNotExist()
            node("record-0").assertDoesNotExist()
        }
    }

    @Test fun intervalsGroupingAndComparisonReturnToTheSameBookAndOffset() {
        demo(DemoScenario.MANY)
        overview()
        click("period-NEXT")
        enter("ReadingDynamics")
        node("analytics-period").assertTextEquals("Период обзора: 30 дней")
        click("group-MONTH")
        node("chart-previous").assertIsNotEnabled()
        node("chart-bar-0").assertContentDescriptionContains("15 стр.", substring = true)
        click("group-WEEK")
        click("chart-previous")
        node("chart-previous").assertIsNotEnabled()
        node("chart-next").assertIsEnabled()
        rule.activityRule.scenario.recreate()
        node("group-WEEK").assertIsSelected()
        node("chart-next").assertIsEnabled()
        click("chart-next")
        node("chart-next").assertIsNotEnabled()
        click("group-DAY")
        click("chart-previous")
        node("comparison-later").assertDoesNotExist()
        node("comparison-storm").assertDoesNotExist()
        node("comparison-atlas").assertTextContains("168 стр.", substring = true)
        node("comparison-garden").assertTextContains("84 стр.", substring = true)
        node("comparison-coast").assertTextContains("0 стр.", substring = true)
        node("comparison-extra-1").performScrollTo()
        // Show-on-screen may already be satisfied. Establish a nonzero offset with a real gesture.
        node("page-ReadingDynamics").performTouchInput {
            swipeUp(startY = height * .72f, endY = height * .52f, durationMillis = 400)
        }
        node("comparison-extra-1").performScrollTo().assertIsDisplayed()
        val offset = vertical("page-ReadingDynamics")
        assertTrue(offset > 0)
        node("comparison-extra-1").performClick()
        node("details-pages").assertTextContains("0 стр.", substring = true)
        rule.onNodeWithText("Нет записей чтения за этот период").assertExists()
        click("statistics-extra-1")
        node("book-details-extra-1").assertIsDisplayed()
        node("book-tab-statistics").assertIsSelected()
        back()
        node("comparison-extra-1").assertIsDisplayed()
        assertEquals(offset, vertical("page-ReadingDynamics"), 1f)
        node("chart-next").assertIsEnabled()
        node("group-DAY").assertIsSelected()
        node("completions").performScrollTo().assertIsDisplayed()
        back()
        node("selected-period").assertTextEquals("30 дней")
    }

    @Test fun columnAndComparisonOpenActualEntriesAndTypedStatistics() {
        overview()
        enter("ReadingDynamics")
        click("chart-bar-0")
        node("details-pages").assertTextContains("24 стр.", substring = true)
        node("entry-atlas-atlas-2-1").assertExists()
        node("entry-garden-garden-1-0").assertExists()
        click("statistics-garden")
        node("book-details-garden").assertIsDisplayed()
        node("book-tab-statistics").assertIsSelected()
        back()
        node("chart-previous").assertIsNotEnabled()
        node("details-heading").assertDoesNotExist()
        click("comparison-atlas")
        node("details-pages").assertTextContains("24 стр.", substring = true)
        rule.onNodeWithText("200 из 300 стр. — 67%").assertExists()
        node("entry-atlas-atlas-2-0").assertExists()
        pressBack()
        node("details-heading").assertDoesNotExist()
        node("comparison-atlas").assertIsDisplayed()
        back()
        rule.onNodeWithContentDescription("Библиотека").performClick()
        node("library-search").assertIsDisplayed()
    }

    @Test fun fullYearIncludesEdgesLeapDayBoundariesAndHorizontalRestoration() {
        overview()
        click("period-PREVIOUS")
        enter("ActivityCalendar")
        node("year-next").assertIsNotEnabled()
        val grid = node("heatmap-scroll")
        grid.performScrollToIndex(0)
        node("heat-2026-01-01").assertExists()
        grid.performScrollToIndex(52)
        node("heat-2026-12-31").assertExists()
        click("year-previous")
        click("year-previous")
        node("year-previous").assertIsNotEnabled()
        grid.performScrollToIndex(8)
        node("heat-2024-02-29").assertExists()
        grid.performScrollToIndex(52)
        node("heat-2024-12-31").assertExists()
        rule.activityRule.scenario.recreate()
        node("year-interval").assertTextEquals("2024")
        node("heat-2024-12-31").assertExists()
        repeat(2) { click("year-next") }
        grid.performScrollToIndex(4)
        node("heat-2026-02-01").assertContentDescriptionContains("50 стр., уровень 4", substring = true)
        grid.performScrollToIndex(34)
        for ((index, pages) in listOf(0, 1, 9, 10, 24, 25, 49).withIndex()) {
            val day = 25 + index
            val level = listOf(0, 1, 1, 2, 2, 3, 3)[index]
            node("heat-2026-08-$day").assertHasClickAction()
                .assertContentDescriptionContains("$pages стр., уровень $level", substring = true)
        }
        val offset = horizontal("heatmap-scroll")
        node("heat-2026-08-25").performClick()
        node("details-pages").assertTextContains("0 стр.", substring = true)
        pressBack()
        assertEquals(offset, horizontal("heatmap-scroll"), 1f)
        back()
        node("selected-period").assertTextEquals("Сегодня")
    }

    @Test fun selectedDayKeepsOriginalRangeNewContributionAndEditableCycle() {
        overview()
        enter("ActivityCalendar")
        val date = "heat-2026-11-17"
        node(date).performClick()
        node("details-pages").assertTextContains("24 стр.", substring = true)
        rule.onNodeWithText("Страницы 177–192").assertExists()
        rule.onNode(hasText("Новых · 12 стр.") and hasAnyAncestor(hasTestTag("entry-atlas-atlas-2-1"))).assertExists()
        node("entry-garden-garden-1-0").assertExists()
        click("edit-atlas-atlas-2-1")
        node("record-destination-atlas-atlas-2").assertIsDisplayed()
        node("reading-record-first").assertTextContains("177")
        node("reading-record-last").assertTextContains("192")
        node("reading-record-date").assertTextContains("17.11.2026")
        back()
        node("details-pages").assertTextContains("24 стр.", substring = true)
        click("statistics-atlas")
        node("book-details-atlas").assertIsDisplayed()
        node("book-tab-statistics").assertIsSelected()
        back()
        node(date).assertIsDisplayed()
    }

    @Test fun dayEditUpdatesOnlyTheChosenSampleAndKeepsTheDayOpen() {
        val formTag = "record-destination-garden-garden-1"
        val destination = LocalDate.of(2026, 11, 16)
        val host = rule.activity

        fun history() = rule.runOnIdle {
            val provider = ViewModelProvider(host)
            val demo = provider[ReadingDemoViewModel::class.java].state.value
            val library = provider[LibraryViewModel::class.java].state.value
            val edition = checkNotNull(AnalyticsDemo.edition(demo, library, BookId("garden")))
            edition.readingCycles().single { it.number == 1 }.history.sortedBy { it.id }
        }

        overview()
        enter("ActivityCalendar")
        node("heat-2026-11-17").performClick()
        node("details-heading").assertTextEquals("17 ноября 2026 г.")
        click("edit-garden-garden-1-0")
        node(formTag).assertIsDisplayed()
        val originalHistory = history()
        val chosen = originalHistory.single { it.id == 0L }
        val neighbor = originalHistory.single { it.id == 1L }
        assertEquals(destination.plusDays(1) to (109..120), chosen.date to chosen.range)
        assertEquals(destination to (97..108), neighbor.date to neighbor.range)
        val date = node("reading-record-date")
        date.performScrollTo().performTouchInput { click() }
        date.assertIsFocused().performTextReplacement("16.11.2026")
        date.assertIsFocused().assertTextContains("16.11.2026")

        rule.tapSaveWithOpenKeyboard(formTag)
        rule.waitUntil("Save closes the reading record form", 5_000) {
            rule.onAllNodesWithTag(formTag).fetchSemanticsNodes().isEmpty()
        }
        node(formTag).assertDoesNotExist()
        node("details-heading").assertTextEquals("17 ноября 2026 г.")
        node("details-pages").assertTextEquals("Новые подтверждённые страницы · 12 стр.")
        node("entry-atlas-atlas-2-1").assertExists()
        node("entry-garden-garden-1-0").assertDoesNotExist()
        val expectedHistory = originalHistory.map { if (it.id == chosen.id) it.copy(date = destination) else it }
        assertEquals("Only the chosen sample date may change", expectedHistory, history())

        pressBack()
        node("heat-2026-11-16").performClick()
        node("details-heading").assertTextEquals("16 ноября 2026 г.")
        node("entry-garden-garden-1-0").assertExists()
        node("entry-garden-garden-1-1").assertExists()
        node("details-pages").assertTextEquals("Новые подтверждённые страницы · 36 стр.")
    }

    @Test fun chartScrollAndModalSelectionSurviveRecreation() {
        overview()
        enter("ReadingDynamics")
        node("reading-chart").performTouchInput { swipeLeft() }
        val offset = horizontal("reading-chart")
        assertTrue(offset > 0)
        node("chart-bar-6").performScrollTo().performClick()
        node("details-pages").assertTextContains("21 стр.", substring = true)
        rule.activityRule.scenario.recreate()
        node("details-pages").assertTextContains("21 стр.", substring = true)
        click("statistics-night")
        node("book-details-night").assertIsDisplayed()
        node("book-tab-statistics").assertIsSelected()
        back()
        node("chart-bar-6").assertIsDisplayed()
        assertEquals(offset, horizontal("reading-chart"), 1f)
    }

    @Test fun exactlyFourRecordsThroughPeriodChangesAndHistoricalUncertainty() {
        overview()
        enter("ReadingRecords")
        repeat(4) { node("record-$it").performScrollTo().assertIsDisplayed() }
        node("record-4").assertDoesNotExist()
        rule.onNodeWithText("За всё время · 15 марта 2026 · 95 стр.").assertExists()
        rule.onNodeWithText("7 дней · 17 ноября · 24 стр.").assertExists()
        rule.onNodeWithText("7 дней · 3 дня").assertExists()
        rule.onNodeWithText("7 дней · Мастерская ветра · 32 стр.").assertExists()
        node("records-coverage").assertTextContains("5 из 7", substring = true)
        back()
        click("period-NEXT")
        enter("ReadingRecords")
        rule.onNodeWithText("30 дней · Ноябрь · 305 стр. за часть месяца").assertExists()
        back()
        demo(DemoScenario.HISTORICAL)
        repeat(3) { click("period-NEXT") }
        enter("ReadingRecords")
        rule.onAllNodesWithText("За всё время · —").assertCountEquals(4)
        node("records-coverage").assertTextContains("0 из 2", substring = true)
        back()
        enter("ReadingDynamics")
        node("chart-empty").assertTextContains("нет сведений", substring = true)
        rule.onAllNodesWithText("страницы —", substring = true).assertCountEquals(2)
        node("comparison-atlas").assertDoesNotExist()
    }
}
