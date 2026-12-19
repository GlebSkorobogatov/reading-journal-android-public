package ru.gleb.readingjournal

import android.graphics.Rect as AndroidRect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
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
        val trace = FixtureCalendarTrace()
        trace.observe {
            overview()
            enter("ActivityCalendar")
            node("heat-2026-11-17").performClick()
            trace.enqueue("source-day-open")
            click("edit-garden-garden-1-0")
            node("record-destination-garden-garden-1").assertIsDisplayed()
            trace.enqueue("editor-open")
            val date = node("reading-record-date").performScrollTo()
            date.performTouchInput { click() }
            date.performTextReplacement("16.11.2026")
            val activity = rule.activity
            try {
                rule.waitUntil("Visible IME in the fixture editor", 10_000) {
                    rule.runOnUiThread { trace.isImeVisible(activity.window.decorView) }
                }
            } catch (_: ComposeTimeoutException) {
                trace.requireImeBeforeSave(timedOut = true)
            }
            val save = node("save-reading-record").performScrollTo()
            trace.requireImeBeforeSave()
            save.performClick()
            trace.enqueue("save-returned")
            node("details-pages").assertTextContains("12 стр.", substring = true)
            node("entry-atlas-atlas-2-1").assertExists()
            node("entry-garden-garden-1-0").assertDoesNotExist()
            trace.enqueue("source-day-asserted")
            pressBack()
            node("heat-2026-11-16").performClick()
            node("entry-garden-garden-1-0").assertExists()
            node("entry-garden-garden-1-1").assertExists()
            node("details-pages").assertTextContains("36 стр.", substring = true)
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

@OptIn(ExperimentalComposeUiApi::class)
private class FixtureCalendarTrace {
    private val main = Handler(Looper.getMainLooper())
    private val lines = mutableListOf<String>()
    private val formTag = "record-destination-garden-garden-1"
    private val tags = setOf(
        "page-ActivityCalendar", "details-heading", "details-pages",
        "heat-2026-11-17", "heat-2026-11-16", "entry-atlas-atlas-2-1",
        "entry-garden-garden-1-0", "entry-garden-garden-1-1", formTag,
        "reading-record-first", "reading-record-last", "reading-record-date", "save-reading-record",
    )

    fun observe(test: () -> Unit) {
        try {
            test()
        } catch (failure: Throwable) {
            finish("FAIL", failure.javaClass.simpleName)
            throw failure
        }
        finish("PASS", "original assertions passed")
    }

    fun enqueue(phase: String) {
        val requestedAt = SystemClock.uptimeMillis()
        main.post { capture(phase, requestedAt) }
    }

    fun isImeVisible(window: View): Boolean {
        val ime = WindowInsetsCompat.Type.ime()
        val insets = ViewCompat.getRootWindowInsets(window)
        return window.hasWindowFocus() && insets?.isVisible(ime) == true && insets.getInsets(ime).bottom > 0
    }

    fun requireImeBeforeSave(timedOut: Boolean = false) {
        val requestedAt = SystemClock.uptimeMillis()
        var ready = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val focusedEditorWithIme = capture("before-save", requestedAt)
            ready = !timedOut && focusedEditorWithIme
            val outcome = if (ready) "READY route=performClick" else "BLOCKED timedOut=$timedOut"
            Log.i("FixtureCalendarSave", "phase=ime-gate outcome=$outcome")
        }
        if (!ready) throw AssertionError("BLOCKED: focused fixture date field with visible IME was not confirmed before Save")
    }

    private fun finish(phase: String, outcome: String) {
        val requestedAt = SystemClock.uptimeMillis()
        runCatching {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                capture(phase, requestedAt)
                lines.forEach { Log.i("FixtureCalendarSave", it) }
                Log.i("FixtureCalendarSave", "phase=$phase outcome=$outcome")
            }
        }.onFailure { Log.w("FixtureCalendarSave", "phase=$phase collection=${it.javaClass.simpleName}") }
    }

    private fun capture(phase: String, requestedAt: Long): Boolean {
        val capturedAt = SystemClock.uptimeMillis()
        fun record(message: String) {
            lines += "phase=$phase requestedAt=$requestedAt capturedAt=$capturedAt $message"
        }
        var activity: FixtureActivity? = null
        runCatching {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<FixtureActivity>().singleOrNull()
            val fixture = checkNotNull(activity)
            val models = ViewModelProvider(fixture)
            val library = models[LibraryViewModel::class.java].state.value
            val demo = models[ReadingDemoViewModel::class.java].state.value
            val garden = BookId("garden")
            val history = AnalyticsDemo.edition(demo, library, garden)?.readingCycles()
                ?.singleOrNull { it.id.value == "garden-1" }?.history.orEmpty()
            val samples = history.filter { it.id == 0L || it.id == 1L }
                .joinToString { "${it.id}:${it.date}:${it.range}" }
            record("fixture scenario=${demo.scenario} gardenEditionOverride=${garden in library.editions} " +
                "analyticsEdited=${library.analyticsEdited} gardenSamples=[$samples]")
        }.onFailure { record("fixtureUnavailable=${it.javaClass.simpleName}") }
        return runCatching { captureWindows(activity, ::record) }
            .onFailure { record("windowsUnavailable=${it.javaClass.simpleName}") }
            .getOrDefault(false)
    }

    private fun captureWindows(activity: FixtureActivity?, record: (String) -> Unit): Boolean {
        val windows = WindowInspector.getGlobalWindowViews()
        record("windowCount=${windows.size}")
        var focusedEditorWithIme = false
        windows.forEachIndexed { index, window ->
            val ime = WindowInsetsCompat.Type.ime()
            val insets = ViewCompat.getRootWindowInsets(window)
            val imeVisible = insets?.isVisible(ime)
            val imeBottom = insets?.getInsets(ime)?.bottom
            val frame = AndroidRect().also(window::getWindowVisibleDisplayFrame)
            val windowBottom = activity?.takeIf { it.window.decorView === window }
                ?.windowManager?.currentWindowMetrics?.bounds?.bottom
            val bottom = if (imeVisible == true && windowBottom != null && imeBottom != null) {
                minOf(frame.bottom, windowBottom - imeBottom)
            } else frame.bottom
            val viewport = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), bottom.toFloat())
            record("window=$index windowFocused=${window.hasWindowFocus()} " +
                "androidFocus=${window.findFocus()?.javaClass?.simpleName} imeVisible=$imeVisible " +
                "imeBottom=$imeBottom frame=$frame viewport=$viewport")
            for (root in window.composeRoots()) {
                val nodes = root.semanticsOwner.unmergedRootSemanticsNode.descendants().toList()
                val form = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == formTag }
                val formViewport = form?.clippedScreenBounds()?.intersect(viewport)
                if (form != null && window.hasWindowFocus() && root.view.isShown &&
                    imeVisible == true && (imeBottom ?: 0) > 0 && form.descendants().any { node ->
                        node.config.getOrNull(SemanticsProperties.TestTag) == "reading-record-date" &&
                            node.config.getOrNull(SemanticsProperties.Focused) == true
                    }
                ) {
                    focusedEditorWithIme = true
                }
                for (node in nodes) {
                    val semantics = node.config
                    val tag = semantics.getOrNull(SemanticsProperties.TestTag)
                    val text = semantics.getOrNull(SemanticsProperties.Text)
                    val error = semantics.getOrNull(SemanticsProperties.Error)
                    val dialog = SemanticsProperties.IsDialog in semantics
                    val rejected = text.orEmpty().any { it.text == "Запись недоступна. Вернитесь к циклу чтения." }
                    if (tag !in tags && error == null && !dialog && !rejected) continue
                    val screen = node.clippedScreenBounds()
                    val visible = root.view.isShown && !screen.intersect(viewport).isEmpty
                    record("window=$index tag=$tag onScreen=$visible bounds=$screen dialog=$dialog " +
                        "focused=${semantics.getOrNull(SemanticsProperties.Focused)} error=$error " +
                        "text=$text field=${semantics.getOrNull(SemanticsProperties.EditableText)} " +
                        "description=${semantics.getOrNull(SemanticsProperties.ContentDescription)}")
                    if (tag == "save-reading-record") {
                        val button = Rect(node.positionOnScreen, node.size.toSize())
                        val visibleButton = screen.intersect(formViewport ?: viewport)
                        record("window=$index saveBounds=$button clipped=$visibleButton formViewport=$formViewport " +
                            "centerVisible=${visible && visibleButton.contains(button.center)} " +
                            "enabled=${SemanticsProperties.Disabled !in semantics} hasClick=${SemanticsActions.OnClick in semantics}")
                    }
                }
            }
        }
        return focusedEditorWithIme
    }

    private fun SemanticsNode.clippedScreenBounds(): Rect =
        boundsInWindow.translate(positionOnScreen - positionInWindow)

    private fun View.composeRoots(): Sequence<ViewRootForTest> = sequence {
        if (this@composeRoots is ViewRootForTest) {
            yield(this@composeRoots)
        } else if (this@composeRoots is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).composeRoots())
        }
    }

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequence {
        yield(this@descendants)
        for (child in children) yieldAll(child.descendants())
    }
}
