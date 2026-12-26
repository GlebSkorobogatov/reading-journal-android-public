package ru.gleb.readingjournal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import java.io.File

class ShellPolishTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun libraryBookAndAchievementsRespectChromeInBothThemes() {
        for (theme in listOf("Светлая", "Тёмная")) {
            rule.onNodeWithContentDescription("Настройки").performClick()
            rule.onNodeWithText(theme).performClick()
            rule.onNodeWithContentDescription("Назад").performClick()
            rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
            rule.onNodeWithTag("library-search").assertIsDisplayed()
            val search = rule.onNodeWithTag("library-search").fetchSemanticsNode().boundsInRoot
            val settings = rule.onNodeWithContentDescription("Настройки").fetchSemanticsNode().boundsInRoot
            assertTrue("The library starts below the top island in $theme", search.top >= settings.bottom)
            rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
            rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).assertIsSelected()
            screenshot("polish-$theme-library")

            rule.onNode(hasContentDescription("Читаю сейчас") and hasClickAction()).performClick()
            rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
            rule.onNodeWithTag("open-atlas").performClick()
            rule.onNodeWithTag("book-details-atlas").assertIsDisplayed()
            rule.onNodeWithTag("book-information").performClick()
            rule.onNodeWithText("Информация о книге").assertIsDisplayed()
            val info = rule.onNodeWithTag("book-info").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val back = rule.onNodeWithContentDescription("Назад").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val edit = rule.onNodeWithContentDescription("Редактировать").assertIsDisplayed()
                .assertHasClickAction().fetchSemanticsNode().boundsInRoot
            assertEquals("Book actions are vertically aligned in $theme", back.center.y, edit.center.y, 1f)
            assertTrue("Information starts below the two actions in $theme", info.top >= maxOf(back.bottom, edit.bottom))
            assertTrue("Back is on the left, edit on the right", back.right < info.center.x && edit.left > info.center.x)
            rule.onNodeWithTag("info-title").assertTextEquals("Атлас тихих открытий").assertIsDisplayed()
            rule.onNodeWithTag("info-author").assertTextEquals("Анна Северная").assertIsDisplayed()
            rule.onNodeWithContentDescription("Назад").performClick()
            rule.onNodeWithTag("book-details-atlas").assertIsDisplayed()
            rule.onNodeWithContentDescription("Назад").performClick()
            rule.onNode(hasContentDescription("Статистика") and hasClickAction()).performClick()
            rule.onNodeWithTag("xp-card").performClick()
            val level = rule.onNodeWithTag("achievement-level").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val top = rule.onNodeWithContentDescription("Назад").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val viewport = rule.onNodeWithTag("page-Achievements").fetchSemanticsNode().boundsInRoot
            assertTrue("The level starts below the top island in $theme", level.top >= top.bottom)
            assertEquals("Centered level card in $theme", viewport.center.x, level.center.x, 1f)
            rule.onNodeWithTag("placeholder-content").assertDoesNotExist()
            rule.onNodeWithTag("chrome-tabs").assertDoesNotExist()
            rule.onNodeWithContentDescription("Назад").performClick()
        }
        // Android resource render with the emulator's adaptive mask, not a Samsung screenshot.
        val icon = rule.activity.packageManager.getApplicationIcon(rule.activity.applicationInfo)
        val bitmap = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(Canvas(bitmap))
        save(bitmap, "polish-launcher-android-mask")
    }

    @Test fun settingsSlidesRightOnToolbarAndSystemBackFromEveryTab() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for ((index, title) in rootTabs.withIndex()) {
            val tab = rule.onNode(hasContentDescription(title) and hasClickAction())
            tab.performClick().assertIsSelected()
            val pager = rule.onNodeWithTag("root-pager").fetchSemanticsNode().layoutInfo
            for (systemBack in listOf(false, true)) {
                val path = if (systemBack) "system" else "toolbar"
                rule.onNodeWithContentDescription("Настройки").performClick()
                rule.onNodeWithText("Тема").assertIsDisplayed()
                rule.onAllNodesWithTag("chrome-tabs").assertCountEquals(0)
                val initial = settingsBounds()
                rule.mainClock.autoAdvance = false
                try {
                    if (systemBack) {
                        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    } else {
                        rule.onNodeWithContentDescription("Назад").performSemanticsAction(SemanticsActions.OnClick)
                    }
                    rule.mainClock.advanceTimeBy(80)
                    val first = settingsBounds()
                    assertSlideFrame(initial, first, initial.left, BackEventCompat.EDGE_LEFT, "$title/$path first")
                    if (index == 1) captureSettingsFrame("settings-$path-1")
                    rule.mainClock.advanceTimeBy(64)
                    val second = settingsBounds()
                    assertSlideFrame(initial, second, first.left, BackEventCompat.EDGE_LEFT, "$title/$path second")
                    if (index == 1) captureSettingsFrame("settings-$path-2")
                } finally {
                    rule.mainClock.autoAdvance = true
                }
                tab.assertIsSelected()
                rule.onAllNodesWithTag("chrome-tabs").assertCountEquals(1)
                rule.onNodeWithTag("settings-content").assertDoesNotExist()
                assertSame("The return must reveal the already laid out root pager", pager,
                    rule.onNodeWithTag("root-pager").fetchSemanticsNode().layoutInfo)
            }
        }
    }

    @Test fun predictiveSettingsBackDoesNotScaleAndSupportsCancelAndCommit() {
        for ((index, title) in rootTabs.withIndex()) {
            val tab = rule.onNode(hasContentDescription(title) and hasClickAction())
            tab.performClick().assertIsSelected()
            for (edge in listOf(BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
                rule.onNodeWithContentDescription("Настройки").performClick()
                rule.onNodeWithText("Тема").assertIsDisplayed()
                val initial = settingsBounds()
                rule.onAllNodesWithTag("chrome-tabs").assertCountEquals(0)
                startBack(0.25f, edge)
                val first = settingsBounds()
                assertSlideFrame(initial, first, initial.left, edge, "$title/$edge quarter")
                progressBack(0.6f, edge)
                val during = settingsBounds()
                assertSlideFrame(initial, during, first.left, edge, "$title/$edge past half")
                rule.onNodeWithTag("root-pager", useUnmergedTree = true).assertExists()
                // The covered root does not become a second TalkBack navigation target mid-gesture.
                rule.onAllNodesWithTag("chrome-tabs").assertCountEquals(0)
                if (index == 2) screenshot("polish-settings-back-progress-$edge")
                rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
                rule.onNodeWithText("Тема").assertIsDisplayed()
                val restored = settingsBounds()
                assertEquals("Cancelled Back restores position", initial.left, restored.left, 1f)
                assertEquals("Cancelled Back restores width", initial.width, restored.width, 1f)
                rule.onAllNodesWithTag("chrome-tabs").assertCountEquals(0)
                if (index == 2) screenshot("polish-settings-back-cancelled-$edge")
                startBack(0.75f, edge)
                rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
                tab.assertIsSelected()
                rule.onAllNodesWithTag("chrome-tabs").assertCountEquals(1)
                rule.onNodeWithTag("settings-content").assertDoesNotExist()
                if (index == 2) screenshot("polish-settings-back-complete-$edge")
            }
        }
    }

    private fun assertSlideFrame(initial: Rect, frame: Rect, previousX: Float, edge: Int, case: String) {
        val direction = if (edge == BackEventCompat.EDGE_LEFT) 1 else -1
        val distance = (frame.left - initial.left) * direction
        assertEquals("Back must not shrink Settings width: $case", initial.width, frame.width, 1f)
        assertEquals("Back must not shrink Settings height: $case", initial.height, frame.height, 1f)
        assertEquals("Back must not move Settings vertically: $case", initial.top, frame.top, 1f)
        assertTrue("Settings must move along the swipe direction: $case, x=${frame.left}, previous=$previousX",
            (frame.left - previousX) * direction > 1f)
        assertTrue("Settings must still cross the viewport in an intermediate frame: $case, distance=$distance",
            distance < initial.width - 1f)
    }

    private fun settingsBounds(): Rect {
        val coordinates = rule.onNodeWithTag("settings-content").fetchSemanticsNode().layoutInfo.coordinates
        var root = coordinates
        while (root.parentLayoutCoordinates != null) root = requireNotNull(root.parentLayoutCoordinates)
        // Include transforms, but not viewport clipping: sliding is not scaling.
        return root.localBoundingBoxOf(coordinates, clipBounds = false)
    }

    private fun startBack(progress: Float, edge: Int) {
        rule.runOnUiThread {
            val dispatcher = rule.activity.onBackPressedDispatcher
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, edge))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 100f, progress, edge))
        }
    }

    private fun progressBack(progress: Float, edge: Int) {
        rule.runOnUiThread {
            rule.activity.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 100f, progress, edge))
        }
    }

    private val rootTabs = listOf("Читаю сейчас", "Статистика", "Библиотека")

    private fun captureSettingsFrame(name: String) {
        // Compose draws and copies the window at the current test time. A display screenshot
        // can still contain the preceding frame if the system compositor has not presented it.
        save(rule.onRoot().captureToImage().asAndroidBitmap(), name)
    }

    private fun screenshot(name: String) {
        rule.waitForIdle()
        save(requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()), name)
    }

    private fun save(bitmap: Bitmap, name: String) {
        val file = File(rule.activity.filesDir, "screenshots/$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
