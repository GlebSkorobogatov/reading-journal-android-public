package ru.gleb.readingjournal

import android.content.res.Configuration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.MainActivity

class BookScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun readingOpensItsEditionWithExpandedCoverAndSeparateProgress() {
        rule.onNodeWithText("Закладка", substring = true).assertDoesNotExist()
        open("atlas")
        node("book-details-atlas").assertIsDisplayed()
        tab("reading").assertIsSelected()
        node("book-cover").assertWidthIsEqualTo(160.dp).assertHeightIsEqualTo(240.dp).assertHasNoClickAction()
        node("book-progress-label").assertTextEquals("200 из 300 стр. — 67%")
        node("book-progress-track").assertHasNoClickAction()
        rule.onNodeWithText("Закладка", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("chrome-tabs").assertDoesNotExist()
        node("book-back").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            .assertContentDescriptionEquals("Назад")
        node("book-information").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            .assertContentDescriptionEquals("Информация о книге")
        tab("statistics").performClick().assertIsSelected()
        node("book-content-statistics").performScrollToNode(hasText("168 стр."))
        rule.onNodeWithText("168 стр.").assertIsDisplayed()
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
        reading.performScrollToIndex(9)
        val anchor = "book-history-2026-11-10"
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
            for (scale in listOf(1.5f, 2f)) {
                trace.shell("settings put system font_scale $scale")
                waitForLayout(Configuration.ORIENTATION_LANDSCAPE, scale)
                tab("notes").assertIsSelected()
                assertLabels()
                assertTrue("Expanded landscape progress stays beside the cover",
                    bounds("book-progress-track").left > bounds("book-cover").right)
            }
            trace.shell("settings put system user_rotation 0")
            waitForLayout(Configuration.ORIENTATION_PORTRAIT, 2f)
            for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
                trace.shell("settings put system font_scale $scale")
                waitForLayout(Configuration.ORIENTATION_PORTRAIT, scale)
                assertLabels()
                tab("notes").assertIsSelected()
                node("book-content-notes").assertIsDisplayed()
            }
            trace.capture("book-font-2")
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
                val activity = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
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
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun aFreshActivityStartsAtReadingAfterThePreviousTaskFinishes() {
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
            rule.onNodeWithTag("open-atlas").performClick()
            rule.onNodeWithTag("book-tab-notes").performClick().assertIsSelected()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithTag("reading-feed").assertIsDisplayed()
            rule.onNodeWithTag("book-details-atlas").assertDoesNotExist()
        }
    }
}
