package ru.gleb.readingjournal

import android.graphics.Rect as AndroidRect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel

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
        val diagnostics = F15UiDiagnostics(rule, { rule.activity }, "calendar-day-edit-open-ime-api34", "garden", 1)
        overview()
        enter("ActivityCalendar")
        node("heat-2026-11-17").performClick()
        node("details-heading").assertTextEquals("17 ноября 2026 г.")
        click("edit-garden-garden-1-0")
        node(formTag).assertIsDisplayed()
        val originalHistory = checkNotNull(diagnostics.cycle()).history
        val destination = LocalDate.of(2026, 11, 16)
        assertEquals(destination.plusDays(1), originalHistory.single { it.id == 0L }.date)
        assertEquals(destination, originalHistory.single { it.id == 1L }.date)
        node("reading-record-date").performScrollTo().performTouchInput { click() }
            .assertIsFocused().performTextReplacement("16.11.2026")
        node("reading-record-date").assertIsFocused().assertTextContains("16.11.2026")
        val callbacks = tapCalendarSaveWithOpenIme(diagnostics, formTag)
        assertEquals("The one touchscreen tap must reach and close the current editor", listOf(
            "reading form onSave; isCurrent=true date=16.11.2026",
            "saved=true destination after save=ActivityCalendar",
        ), callbacks.map { it.substringAfter(' ') })
        node(formTag).assertDoesNotExist()
        node("details-heading").assertTextEquals("17 ноября 2026 г.")
        node("details-pages").assertTextEquals("Новые подтверждённые страницы · 12 стр.")
        node("entry-atlas-atlas-2-1").assertExists()
        node("entry-garden-garden-1-0").assertDoesNotExist()
        val expectedHistory = originalHistory.map { if (it.id == 0L) it.copy(date = destination) else it }
        assertEquals("Only the chosen sample date may change",
            expectedHistory.sortedBy { it.id }, checkNotNull(diagnostics.cycle()).history.sortedBy { it.id })
        pressBack()
        node("heat-2026-11-16").performClick()
        check(diagnostics.snapshot("destination-day",
            "details-heading", "details-pages", "entry-garden-garden-1-0", "entry-garden-garden-1-1")) {
            "Missing state or screenshot for the destination day"
        }
        node("details-heading").assertTextEquals("16 ноября 2026 г.")
        node("entry-garden-garden-1-0").assertExists()
        node("entry-garden-garden-1-1").assertExists()
        node("details-pages").assertTextEquals("Новые подтверждённые страницы · 36 стр.")
    }

    private fun tapCalendarSaveWithOpenIme(diagnostics: F15UiDiagnostics, formTag: String): List<String> {
        val host = rule.activity
        val form = node(formTag)
        val save = node("save-reading-record")
        val tags = arrayOf(formTag, "save-reading-record", "reading-record-date", "details-heading",
            "details-pages", "entry-atlas-atlas-2-1", "entry-garden-garden-1-0", "entry-garden-garden-1-1")
        val ime = WindowInsetsCompat.Type.ime()

        fun readViewport(): CalendarSaveViewport? {
            val formNode = form.fetchSemanticsNode()
            val saveNode = save.fetchSemanticsNode()
            return rule.runOnUiThread {
                val decor = host.window.decorView
                val insets = ViewCompat.getRootWindowInsets(decor)
                val imeBottom = insets?.getInsets(ime)?.bottom ?: 0
                if (insets?.isVisible(ime) != true || imeBottom <= 0 ||
                    !decor.hasWindowFocus() || decor.isLayoutRequested) return@runOnUiThread null
                val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame)
                val aboveIme = minOf(frame.bottom, host.windowManager.currentWindowMetrics.bounds.bottom - imeBottom)
                val safeFrame = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), aboveIme.toFloat())
                val viewport = formNode.screenBounds().intersect(safeFrame)
                val button = Rect(saveNode.positionOnScreen, saveNode.size.toSize())
                val visibleButton = saveNode.screenBounds().intersect(viewport)
                val enabled = SemanticsActions.OnClick in saveNode.config && SemanticsProperties.Disabled !in saveNode.config
                CalendarSaveViewport(imeBottom, viewport, button, visibleButton, enabled)
            }
        }

        fun settledViewport(swipes: Int): CalendarSaveViewport {
            var last: CalendarSaveViewport? = null
            var stableSince = SystemClock.uptimeMillis()
            try {
                rule.waitUntil("Focused calendar editor with visible IME after $swipes swipes", 15_000) {
                    val current = readViewport()
                    val now = SystemClock.uptimeMillis()
                    if (current != last) {
                        last = current
                        stableSince = now
                    }
                    current != null && now - stableSince >= 350
                }
            } catch (timeout: ComposeTimeoutException) {
                diagnostics.snapshot("ime-not-stable", *tags, note = "swipes=$swipes lastViewport=$last")
                throw timeout
            }
            return checkNotNull(last)
        }

        var swipes = 0
        var viewport = settledViewport(swipes)
        if (viewport.tapPoint == null) {
            diagnostics.snapshot("before-scroll", *tags, note = "swipes=$swipes $viewport")
        }
        while (viewport.tapPoint == null && !viewport.form.isEmpty && swipes < 6) {
            val area = viewport.form
            val x = area.center.x.roundToInt()
            val from = (area.top + area.height * .85f).roundToInt()
            val to = (area.top + area.height * .2f).roundToInt()
            assertTrue("Both swipe points must be above the IME inside the visible form",
                area.contains(Offset(x.toFloat(), from.toFloat())) &&
                    area.contains(Offset(x.toFloat(), to.toFloat())))
            touchscreen("swipe $x $from $x $to 400")
            viewport = settledViewport(++swipes)
        }
        val tap = viewport.tapPoint
        if (tap == null) {
            diagnostics.snapshot("save-unreachable", *tags, note = "swipes=$swipes $viewport")
            throw AssertionError("Save not reachable above the visible IME after $swipes swipes. No tap sent. $viewport")
        }
        val gesture = "tap ${tap.x.roundToInt()} ${tap.y.roundToInt()}"
        return diagnostics.click("save", save, *tags, note = "swipes=$swipes $viewport touchscreen=$gesture",
            requireEvidence = true) {
            assertEquals("IME and Save geometry must hold after the screenshot and before the tap", viewport, readViewport())
            touchscreen(gesture)
        }
    }

    private fun touchscreen(gesture: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val output = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input touchscreen $gesture"),
        ).bufferedReader().use { it.readText().trim() }
        assertEquals("Android touchscreen input: $gesture", "", output)
    }

    private fun SemanticsNode.screenBounds(): Rect =
        boundsInWindow.translate(positionOnScreen - positionInWindow)

    private data class CalendarSaveViewport(
        val imeBottom: Int,
        val form: Rect,
        val save: Rect,
        val visibleSave: Rect,
        val enabled: Boolean,
    ) {
        val tapPoint: Offset? get() {
            if (!enabled || visibleSave.isEmpty) return null
            val center = visibleSave.center
            val rounded = Offset(center.x.roundToInt().toFloat(), center.y.roundToInt().toFloat())
            return rounded.takeIf(visibleSave::contains)
        }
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
