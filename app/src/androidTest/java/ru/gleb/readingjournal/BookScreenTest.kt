package ru.gleb.readingjournal

import android.content.res.Configuration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity

class BookScreenTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun readingOpensItsEditionWithExpandedCoverAndSeparateProgress() {
        rule.onNodeWithText("Закладка", substring = true).assertDoesNotExist()
        node("reached-atlas").performScrollTo()
        rule.onNodeWithText("Рубеж 200 / 300 стр.: 67%").assertIsDisplayed()
        open("atlas")
        node("book-details-atlas").assertIsDisplayed()
        tab("reading").assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(160.dp).assertHeightIsEqualTo(240.dp).assertHasNoClickAction()
        node("book-progress-label").assertTextEquals("200 из 300 стр. — 67%")
        node("book-progress-track").assertHasNoClickAction()
        assertEquals(2f / 3, node("book-progress-track").fetchSemanticsNode()
            .config[SemanticsProperties.ProgressBarRangeInfo].current, .00001f)
        rule.onNodeWithText("Закладка", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("chrome-tabs").assertDoesNotExist()
        node("book-back").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            .assertContentDescriptionEquals("Назад")
        node("book-information").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            .assertContentDescriptionEquals("Информация о книге")
        node("book-content-reading").performScrollToNode(hasTestTag("book-history-2026-11-18"))
        rule.onNode(hasContentDescription("Подтверждено 12 страниц") and
            hasAnyAncestor(hasTestTag("book-history-2026-11-18")), useUnmergedTree = true).assertIsDisplayed()
        LibraryTestTrace("ui04-history").use { it.capture("ui04-history-light") }
        tab("statistics").performClick().assertIsSelected()
        node("book-content-statistics").performScrollToNode(hasTestTag("book-statistics-pages"))
        node("book-statistics-pages").assertTextContains("Не менее 168 стр.", substring = true).assertIsDisplayed()
    }

    @Test fun libraryOpensTheDistinctEditionAndBackRestoresItsSource() {
        rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
        rule.onNodeWithText("Атлас тихих открытий").performClick()
        node("book-details-library-1").assertIsDisplayed()
        rule.onNodeWithText("Мира Севрина").assertIsDisplayed()
        node("book-progress-label").assertTextEquals("180 из 500 стр. — 36%")
        tab("reading").assertIsSelected()
        node("book-back").performClick()
        node("library-scroll").assertIsDisplayed()
        rule.onNodeWithText("Закладка", substring = true).assertDoesNotExist()
    }

    @Test fun libraryAndBookRoundTheSameFractionWhileTrackKeepsTheOriginalRatio() {
        val preferences = rule.activity.getSharedPreferences("library_demo", 0)
        val previousLayout = preferences.getString("layout", null)
        try {
            rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
            rule.onNode(hasContentDescription("Список") and hasClickAction()).performClick()
            val card = "library-book-library-4"
            node("library-scroll").performScrollToNode(hasTestTag(card))
            rule.onNode(hasText("50%") and hasAnyAncestor(hasTestTag(card)), useUnmergedTree = true)
                .assertIsDisplayed()
            node(card).performClick()
            node("book-progress-label").assertTextEquals("124 из 249 стр. — 50%")
            assertEquals(124f / 249, node("book-progress-track").fetchSemanticsNode()
                .config[SemanticsProperties.ProgressBarRangeInfo].current, .00001f)
        } finally {
            preferences.edit(commit = true) { putString("layout", previousLayout) }
        }
    }

    @Test fun informationKeepsTheVisitAndAReopeningStartsFromReading() {
        open("atlas")
        tab("notes").performClick().assertIsSelected()
        node("book-information").performClick()
        rule.onNodeWithText("Информация о книге").assertIsDisplayed()
        rule.onNodeWithText("Атлас тихих открытий").assertIsDisplayed()
        rule.onNodeWithContentDescription("Назад").performClick()
        tab("notes").assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(160.dp)
        node("book-back").performClick()
        open("atlas")
        tab("reading").assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(160.dp)
        node("book-content-reading").performScrollToNode(hasText("Демонстрационная история"))
        rule.onNodeWithText("Демонстрационная история").assertIsDisplayed()
    }

    @Test fun verticalGestureOnCoverIsContinuousAndSettlesAtTheNearerEdge() {
        open("atlas")
        val full = bounds("book-cover")
        node("book-cover").performTouchInput {
            down(center)
            moveBy(Offset(0f, -72.dp.toPx()), delayMillis = 200)
        }
        val inFlight = bounds("book-cover")
        assertTrue("The cover must have an intermediate width", inFlight.width in (full.width * .25f)..(full.width - 1f))
        assertTrue(inFlight.left < full.left)
        node("book-header").performTouchInput { moveBy(Offset(0f, -1f), delayMillis = 400); up() }
        node("book-cover").assertWidthIsEqualTo(160.dp)
        dragUp("book-header", 215)
        node("book-cover").assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(60.dp)
        tab("reading").assertIsDisplayed()
        rule.onNodeWithText("Анна Северная").assertDoesNotExist()
    }

    @Test fun emptyTabInheritsCompactHeaderAndCanHideAndRestoreIslands() {
        open("coast")
        dragUp("book-header", 215)
        node("book-cover").assertWidthIsEqualTo(40.dp)
        tab("notes").performClick().assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(40.dp)
        rule.onNodeWithText("Записей пока нет").assertIsDisplayed()
        dragUp("book-content-notes", 160)
        node("book-information").assertHasNoClickAction()
        node("book-cover").assertWidthIsEqualTo(40.dp)
        node("book-content-notes").performTouchInput { swipeDown(durationMillis = 650) }
        node("book-information").assertHasClickAction().assertIsDisplayed()
        node("book-cover").assertWidthIsEqualTo(160.dp)
        tab("reading").performClick().assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(40.dp)
        node("book-content-reading").performScrollToNode(hasText("Записей чтения пока нет"))
        rule.onNodeWithText("Записей чтения пока нет").assertIsDisplayed()
    }

    @Test fun longReadingListKeepsItsOwnScrollAndNeverExpandsInTheMiddle() {
        open("atlas")
        val reading = node("book-content-reading")
        dragUp("book-header", 400, start = .95f)
        assertTrue("The same gesture must continue into the history after hiding the header",
            reading.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f)
        node("book-header").performTouchInput {
            down(center)
            moveBy(Offset(0f, 400.dp.toPx()), delayMillis = 300)
            moveBy(Offset(0f, 1f), delayMillis = 400)
            up()
        }
        assertEquals(0f, reading.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value(), .01f)
        node("book-cover").assertWidthIsEqualTo(160.dp)
        dragUp("book-header", 300)
        val anchor = "book-history-2026-11-10"
        reading.performScrollToNode(hasTestTag(anchor))
        node(anchor).assertIsDisplayed()
        val top = bounds(anchor).top
        tab("statistics").performClick().assertIsSelected()
        tab("reading").performClick().assertIsSelected()
        assertEquals(top, bounds(anchor).top, 2f)
        reading.performTouchInput {
            swipe(center, center + Offset(0f, 64.dp.toPx()), durationMillis = 500)
        }
        node("book-information").assertIsDisplayed()
        node("book-cover").assertWidthIsEqualTo(40.dp)
        reading.performScrollToIndex(0)
        reading.performTouchInput { swipeDown(durationMillis = 650) }
        node("book-cover").assertWidthIsEqualTo(160.dp)
    }

    @Test fun aNewTouchFreezesTheSettleUntilTheFingerLetsGo() {
        open("atlas")
        rule.mainClock.autoAdvance = false
        try {
            dragUp("book-header", 160)
            rule.mainClock.advanceTimeBy(32)
            val before = bounds("book-cover").width
            val compactWidth = with(rule.density) { 40.dp.toPx() }
            val expandedWidth = with(rule.density) { 160.dp.toPx() }
            assertTrue(before > compactWidth && before < expandedWidth)
            node("book-cover").performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(400)
            assertEquals(before, bounds("book-cover").width, 1f)
            node("book-cover").performTouchInput { up() }
            rule.mainClock.advanceTimeBy(400)
            node("book-cover").assertWidthIsEqualTo(40.dp)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun swipesOnHeaderAndContentKeepHeaderHorizontalPositionAndStopAtEnds() {
        open("coast")
        val left = bounds("book-cover").left
        val firstIndicator = bounds("book-tab-indicator")
        node("book-header").performTouchInput {
            down(Offset(width * .86f, height * .35f))
            moveBy(Offset(-width * .49f, 0f), delayMillis = 200)
        }
        val midway = bounds("book-tab-indicator")
        assertTrue(midway.left > firstIndicator.left)
        assertEquals(left, bounds("book-cover").left, 1f)
        node("book-header").performTouchInput { moveBy(Offset(-width * .28f, 0f)); up() }
        tab("statistics").assertIsSelected()
        assertTrue(bounds("book-tab-indicator").width > firstIndicator.width)
        node("book-pager").performTouchInput { swipeLeft() }
        tab("notes").assertIsSelected()
        node("book-header").performTouchInput { swipeLeft() }
        tab("notes").assertIsSelected()
        node("book-pager").performTouchInput { swipeRight() }
        tab("statistics").assertIsSelected()
    }

    @Test fun physicalTabTapsDuringPagerSettleAndAfterCancelledDragSelectTheLastTab() {
        open("coast")
        val firstIndicator = bounds("book-tab-indicator").left
        rule.mainClock.autoAdvance = false
        try {
            node("book-header").performTouchInput {
                down(Offset(width * .86f, height * .35f))
                moveBy(Offset(-width * .67f, -height * .08f), delayMillis = 200)
                moveBy(Offset(-1f, 0f), delayMillis = 170)
                up()
            }
            rule.mainClock.advanceTimeBy(48)
            assertTrue(bounds("book-tab-indicator").left > firstIndicator)
            tab("notes").performTouchInput { click(center) }
            rule.mainClock.advanceTimeBy(900)
            assertPagerPage("notes")
            showEmptyPage("notes", "Записей пока нет")

            node("book-header").performTouchInput {
                down(Offset(width * .35f, height * .6f))
                moveBy(Offset(width * .28f, -height * .12f), delayMillis = 180)
                cancel()
            }
            rule.mainClock.advanceTimeByFrame()
            tab("statistics").performTouchInput { click(center) }
            tab("notes").performTouchInput { click(center) }
            tab("reading").performTouchInput { click(center) }
            rule.mainClock.advanceTimeBy(900)
            assertPagerPage("reading")
            showEmptyPage("reading", "Записей чтения пока нет")
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun assertPagerPage(page: String) {
        node("book-details-coast").assertIsDisplayed()
        tab(page).assertIsSelected()
        node("book-content-$page").assertIsDisplayed()
        val pager = bounds("book-pager")
        val content = bounds("book-content-$page")
        assertEquals("$page page left edge", pager.left, content.left, 1f)
        assertEquals("$page page right edge", pager.right, content.right, 1f)
        val scroll = node("book-content-$page").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals("$page starts at the top after horizontal gestures", 0f, scroll.value(), 1f)
    }

    private fun showEmptyPage(page: String, message: String) {
        val content = "book-content-$page"
        val empty = hasText(message)
        // Lazy items below the viewport need scrolling after verifying the pager's placement.
        rule.mainClock.autoAdvance = true
        try {
            node(content).performScrollToNode(empty)
            rule.onNode(empty and hasAnyAncestor(hasTestTag(content))).assertIsDisplayed()
        } finally {
            rule.mainClock.autoAdvance = false
        }
    }

    @Test fun aVerticalHeaderDragCanStartDuringHorizontalDovetail() {
        open("coast")
        rule.mainClock.autoAdvance = false
        try {
            node("book-header").performTouchInput {
                down(Offset(width * .85f, height * .68f))
                moveBy(Offset(-width * .67f, 0f), delayMillis = 200)
                up()
            }
            rule.mainClock.advanceTimeBy(48)
            val expanded = bounds("book-cover").width
            node("book-header").performTouchInput {
                down(Offset(width * .55f, height * .68f))
                moveBy(Offset(20.dp.toPx(), -76.dp.toPx()), delayMillis = 200)
            }
            rule.mainClock.advanceTimeByFrame()
            assertTrue("A new vertical drag must shrink the cover while the finger is still down",
                bounds("book-cover").width < expanded - 1f)
            node("book-header").performTouchInput { cancel() }
            rule.mainClock.advanceTimeBy(900)
            tab("reading").performTouchInput { click(center) }
            rule.mainClock.advanceTimeBy(900)
            tab("reading").assertIsSelected()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun diagonalDragsOnEmptyContentKeepTheirFirstAxisThroughAChangeOfDirection() {
        open("coast")
        tab("notes").performClick().assertIsSelected()
        val full = bounds("book-cover").width
        val indicatorX = bounds("book-tab-indicator").left
        val empty = node("book-content-notes")
        empty.performTouchInput {
            down(Offset(width * .86f, height * .78f))
            moveBy(Offset(-24.dp.toPx(), -164.dp.toPx()), delayMillis = 200)
        }
        assertTrue(bounds("book-cover").width < full)
        empty.performTouchInput { moveBy(Offset(-width * .53f, 18.dp.toPx()), delayMillis = 160) }
        assertEquals(indicatorX, bounds("book-tab-indicator").left, 1f)
        empty.performTouchInput { moveBy(Offset(-1f, 0f), delayMillis = 400); up() }
        tab("notes").assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(40.dp)

        val chromeTop = bounds("book-header").top
        empty.performTouchInput {
            down(Offset(width * .12f, height * .67f))
            moveBy(Offset(width * .28f, -23.dp.toPx()), delayMillis = 180)
            moveBy(Offset(width * .40f, -114.dp.toPx()), delayMillis = 160)
        }
        assertTrue(bounds("book-tab-indicator").left < indicatorX)
        assertEquals(chromeTop, bounds("book-header").top, 1f)
        node("book-cover").assertWidthIsEqualTo(40.dp)
        node("book-pager").performTouchInput { moveBy(Offset(1f, 0f), delayMillis = 400); up() }
        tab("statistics").assertIsSelected()
        tab("reading").performTouchInput { click(center) }
        tab("reading").assertIsSelected()
    }

    @Test fun recentTabChoiceAndContextSurviveActivityRecreation() {
        open("atlas")
        dragUp("book-header", 215)
        tab("statistics").performClick()
        tab("notes").performClick().assertIsSelected()
        val cover = bounds("book-cover").width
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.activityRule.scenario.recreate()
        node("book-details-atlas").assertIsDisplayed()
        tab("notes").assertIsSelected()
        assertEquals(cover, bounds("book-cover").width, 1f)
        node("book-information").performClick()
        rule.onNodeWithContentDescription("Назад").performClick()
        tab("notes").assertIsSelected()
        assertEquals(cover, bounds("book-cover").width, 1f)
    }

    @Test fun rotationAndFontScalesKeepTheBookAndTheFullTabLabels() = LibraryTestTrace("book-environment").use { trace ->
        val originalFont = trace.shell("settings get system font_scale").trim()
        val originalAutoRotate = trace.shell("settings get system accelerometer_rotation").trim()
        val originalRotation = trace.shell("settings get system user_rotation").trim()
        val original = Configuration(rule.activity.resources.configuration)
        try {
            open("atlas")
            tab("notes").performClick().assertIsSelected()
            trace.shell("settings put system accelerometer_rotation 0")
            trace.shell("settings put system user_rotation 1")
            waitForLayout(Configuration.ORIENTATION_LANDSCAPE, original.fontScale)
            assertLabels()
            assertTrue(bounds("book-cover").left < bounds("book-title").left)
            trace.step("wait for Android display idle") {
                InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(300, 10_000)
            }
            trace.capture("book-landscape")
            for (scale in listOf(1.3f, 1.5f)) {
                trace.shell("settings put system font_scale $scale")
                waitForLayout(Configuration.ORIENTATION_LANDSCAPE, scale)
                tab("notes").assertIsSelected()
                assertLabels()
                assertTrue("Expanded landscape progress stays beside the cover",
                    bounds("book-progress-track").left > bounds("book-cover").right)
            }
            trace.shell("settings put system user_rotation 0")
            waitForLayout(Configuration.ORIENTATION_PORTRAIT, 1.5f)
            for (scale in listOf(1f, 1.3f, 1.5f)) {
                trace.shell("settings put system font_scale $scale")
                waitForLayout(Configuration.ORIENTATION_PORTRAIT, scale)
                assertLabels()
                tab("notes").assertIsSelected()
                node("book-content-notes").assertIsDisplayed()
            }
            trace.capture("book-font-1.5")
        } finally {
            for ((setting, value) in listOf("font_scale" to originalFont,
                "user_rotation" to originalRotation, "accelerometer_rotation" to originalAutoRotate)) {
                if (value == "null") trace.shell("settings delete system $setting")
                else trace.shell("settings put system $setting $value")
            }
            waitForLayout(original.orientation, original.fontScale)
        }
    }

    private fun waitForLayout(orientation: Int, font: Float) {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        rule.waitUntil(30_000) {
            rule.runOnUiThread {
                val activity = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<FixtureActivity>().singleOrNull()
                val configuration = activity?.resources?.configuration
                configuration != null && configuration.orientation == orientation && abs(configuration.fontScale - font) < .01f
            }
        }
        rule.waitForIdle()
    }

    private fun assertLabels() {
        for ((key, text) in listOf("reading" to "Чтение", "statistics" to "Статистика", "notes" to "Записи")) {
            tab(key).assertTextEquals(text).assertIsDisplayed()
        }
        node("book-cover").assertIsDisplayed()
        node("book-progress-label").assertIsDisplayed()
        node("book-progress-track").assertIsDisplayed()
    }

    private fun open(id: String) {
        node("reading-feed").performScrollToNode(hasTestTag("open-$id"))
        node("open-$id").performClick()
        node("book-details-$id").assertIsDisplayed()
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun tab(key: String) = node("book-tab-$key")
    private fun bounds(tag: String): Rect = node(tag).fetchSemanticsNode().boundsInWindow
    private fun dragUp(tag: String, distanceDp: Int, start: Float = .75f) = node(tag).performTouchInput {
        down(Offset(centerX, height * start))
        moveBy(Offset(0f, -distanceDp.dp.toPx()), delayMillis = 300)
        moveBy(Offset(0f, -1f), delayMillis = 400)
        up()
    }
}

class ColdBookLaunchTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun aFreshActivityStartsAtReadingAfterThePreviousTaskFinishes() {
        ActivityScenario.launch(FixtureActivity::class.java).use {
            rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
            rule.onNodeWithTag("open-atlas").performClick()
            rule.onNodeWithTag("book-tab-notes").performClick().assertIsSelected()
        }
        ActivityScenario.launch(FixtureActivity::class.java).use {
            rule.onNodeWithTag("reading-feed").assertIsDisplayed()
            rule.onNodeWithTag("book-details-atlas").assertDoesNotExist()
        }
    }
}
