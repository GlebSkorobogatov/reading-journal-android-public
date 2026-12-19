package ru.gleb.readingjournal

import android.graphics.Rect as AndroidRect
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.demo.AnalyticsDemo
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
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
        overview()
        enter("ActivityCalendar")
        node("heat-2026-11-17").performClick()
        logCalendarProbe("day-open-before-edit")
        click("edit-garden-garden-1-0")
        node("record-destination-garden-garden-1").assertIsDisplayed()
        node("reading-record-date").performScrollTo().performTextReplacement("16.11.2026")
        val save = node("save-reading-record").performScrollTo()
        logCalendarProbe("before-save")
        try {
            if (InstrumentationRegistry.getArguments().getString("calendarSaveTap") == "screen") {
                tapCalendarSaveOnScreen(save)
            } else {
                Log.i("CalendarEditProbe", "save-input=compose")
                save.performClick()
            }
            node("details-pages").assertTextContains("12 стр.", substring = true)
            node("entry-atlas-atlas-2-1").assertExists()
            node("entry-garden-garden-1-0").assertDoesNotExist()
        } finally {
            // Capture the outcome even when the original assertion breaks, before any navigation.
            logCalendarProbe("after-save-before-back")
        }
        pressBack()
        node("heat-2026-11-16").performClick()
        logCalendarProbe("destination-day-open")
        node("entry-garden-garden-1-0").assertExists()
        node("entry-garden-garden-1-1").assertExists()
        node("details-pages").assertTextContains("36 стр.", substring = true)
    }

    private fun logCalendarProbe(stage: String) {
        runCatching {
            val modelAndWindow = rule.runOnUiThread {
                val activity = rule.activity
                val models = ViewModelProvider(activity)
                val library = models[LibraryViewModel::class.java].state.value
                val demo = models[ReadingDemoViewModel::class.java].state.value
                val garden = BookId("garden")
                val history = AnalyticsDemo.edition(demo, library, garden)?.readingCycles()
                    ?.singleOrNull { it.id.value == "garden-1" }?.history.orEmpty()
                val decor = activity.window.decorView
                val ime = WindowInsetsCompat.Type.ime()
                val insets = ViewCompat.getRootWindowInsets(decor)
                "fixtureEdited=${garden in library.editions} " +
                    "sample0=${history.singleOrNull { it.id == 0L }?.date} " +
                    "sample1=${history.singleOrNull { it.id == 1L }?.date} " +
                    "windowFocused=${decor.hasWindowFocus()} imeVisible=${insets?.isVisible(ime)} " +
                    "imeBottom=${insets?.getInsets(ime)?.bottom}"
            }
            Log.i("CalendarEditProbe", "$stage $modelAndWindow")
            val tags = setOf("page-ActivityCalendar", "details-heading", "details-pages",
                "heat-2026-11-17", "heat-2026-11-16", "entry-atlas-atlas-2-1",
                "entry-garden-garden-1-0", "entry-garden-garden-1-1", "record-destination-garden-garden-1",
                "reading-record-date", "reading-record-first", "reading-record-last", "save-reading-record")
            val nodes = rule.onAllNodes(SemanticsMatcher("calendar probe nodes") { semantics ->
                val tag = semantics.config.getOrNull(SemanticsProperties.TestTag)
                (tag != null && tag in tags) ||
                    semantics.config.getOrNull(SemanticsProperties.IsDialog) != null
            }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            for (item in nodes) {
                val properties = item.config
                Log.i("CalendarEditProbe", "$stage tag=${properties.getOrNull(SemanticsProperties.TestTag)} " +
                    "dialog=${properties.getOrNull(SemanticsProperties.IsDialog) != null} " +
                    "bounds=${item.boundsInWindow} text=${properties.getOrNull(SemanticsProperties.Text)} " +
                    "description=${properties.getOrNull(SemanticsProperties.ContentDescription)} " +
                    "value=${properties.getOrNull(SemanticsProperties.EditableText)} " +
                    "fieldFocused=${properties.getOrNull(SemanticsProperties.Focused)} " +
                    "error=${properties.getOrNull(SemanticsProperties.Error)}")
            }
            Log.i("CalendarEditProbe", "$stage nodes=${nodes.size}")
        }.onFailure { error -> Log.w("CalendarEditProbe", "Could not collect $stage", error) }
    }

    private fun tapCalendarSaveOnScreen(save: SemanticsNodeInteraction) {
        val button = save.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
        val (x, y) = rule.runOnUiThread {
            val bounds = button.boundsInWindow.translate(button.positionOnScreen - button.positionInWindow)
            val activity = rule.activity
            val decor = activity.window.decorView
            val frame = AndroidRect().also { decor.getWindowVisibleDisplayFrame(it) }
            val ime = WindowInsetsCompat.Type.ime()
            val imeBottom = ViewCompat.getRootWindowInsets(decor)?.getInsets(ime)?.bottom ?: 0
            val keyboardTop = activity.windowManager.currentWindowMetrics.bounds.bottom - imeBottom
            val tapX = bounds.center.x.roundToInt()
            val tapY = bounds.center.y.roundToInt()
            assertTrue("Save tap must hit the focused window above the keyboard: $bounds / $frame",
                !bounds.isEmpty && decor.hasWindowFocus() && frame.contains(tapX, tapY) && tapY < keyboardTop)
            tapX to tapY
        }
        Log.i("CalendarEditProbe", "save-input=screen x=$x y=$y")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val output = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input touchscreen tap $x $y"),
        ).bufferedReader().use { it.readText().trim() }
        assertEquals("Android touchscreen save", "", output)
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
