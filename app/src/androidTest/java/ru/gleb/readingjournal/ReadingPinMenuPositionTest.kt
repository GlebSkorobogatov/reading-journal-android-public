package ru.gleb.readingjournal

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect as AndroidRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.app.FixtureShellViewModel
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.ui.designsystem.Metric
import ru.gleb.readingjournal.ui.designsystem.Space
import kotlin.math.abs
import kotlin.math.roundToInt

class ReadingPinMenuPositionTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun portraitMenuFollowsEachButtonAndOpensAboveAtTheWindowEdge() =
        LibraryTestTrace("ui04-pin-menu-geometry-portrait").use { trace ->
            withDisplaySettings(trace) {
                setDisplay(trace, Configuration.ORIENTATION_PORTRAIT, 1f)
                selectTheme(ThemeMode.LIGHT)
                selectDemo(DemoScenario.MANY)
                feed().performScrollToIndex(0)
                rule.onNodeWithTag("reading-subtitle").assertIsDisplayed()
                checkPopup(trace, "garden", pinned = true, Side.BELOW)
                trace.capture("ui04-fix08-pinned-garden")
                dismissWithBack(trace, "garden")

                val scrolledBook = "extra-3"
                scrollToBook(scrolledBook)
                rule.onNodeWithTag("reading-subtitle").assertDoesNotExist()
                val unpinnedPopup = checkPopup(trace, scrolledBook, pinned = false, Side.BELOW)
                trace.capture("ui04-fix08-unpinned-extra-3")
                val outsideX = ((windowFrame().left + unpinnedPopup.left) / 2f).roundToInt()
                assertTrue("Outside tap must be clear of the popup", outsideX < unpinnedPopup.left - 2)
                trace.shell("input tap $outsideX ${unpinnedPopup.center.y.roundToInt()}")
                awaitDismissal(scrolledBook)

                val anchor = button(scrolledBook).screenBounds()
                val targetTop = windowFrame().bottom - anchor.height - Space.sm.value * density()
                feed().performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
                    assertTrue("Scroll the button toward the bottom edge", scrollBy(0f, anchor.top - targetTop))
                }
                rule.waitUntil(5_000) { abs(button(scrolledBook).screenBounds().top - targetTop) <= 2f }
                val nearBottom = button(scrolledBook).screenBounds()
                assertTrue("The button must have moved down", nearBottom.top > anchor.top)
                val above = checkPopup(trace, scrolledBook, pinned = false, Side.ABOVE)
                assertTrue("There must be too little space for this popup below the button",
                    windowFrame().bottom - nearBottom.bottom < above.height)
                trace.capture("ui04-fix08-unpinned-extra-3-above")
                dismissWithBack(trace, scrolledBook)
            }
        }

    @Test fun longTitleKeepsItsAnchorInBothThemesAndOrientationsAtLargeSystemFont() =
        LibraryTestTrace("ui04-pin-menu-geometry-large-font").use { trace ->
            withDisplaySettings(trace) {
                selectDemo(DemoScenario.LONG_TEXT)
                for (orientation in listOf(Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE)) {
                    setDisplay(trace, orientation, 2f)
                    for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                        selectTheme(mode)
                        scrollToBook("atlas")
                        rule.onNodeWithText("Долгое путешествие исследователя", substring = true).assertIsDisplayed()
                        checkPopup(trace, "atlas", pinned = true, Side.EITHER)
                        val layout = if (orientation == Configuration.ORIENTATION_PORTRAIT) "portrait" else "landscape"
                        trace.capture("ui04-fix08-long-title-${mode.name.lowercase()}-$layout-font2")
                        dismissWithBack(trace, "atlas")
                    }
                }
            }
        }

    private fun checkPopup(trace: LibraryTestTrace, id: String, pinned: Boolean, side: Side): Rect =
        trace.step("measure $id popup against the button in screen coordinates") {
            val anchor = button(id).assertIsDisplayed().screenBounds()
            assertEquals("Button width", Metric.touch.value * density(), anchor.width, 1f)
            assertEquals("Button height", Metric.touch.value * density(), anchor.height, 1f)
            button(id).performTouchInput { click(center) }
            rule.onNodeWithText(if (pinned) "Открепить книгу" else "Закрепить книгу").assertIsDisplayed()
            val popup = rule.onNode(isPopup()).assertIsDisplayed().screenBounds()
            val window = windowFrame()
            val belowGap = popup.top - anchor.bottom
            val aboveGap = anchor.top - popup.bottom
            val tolerance = 2f
            val gap = Space.xs.value * density()
            val diagnostic = "$id button=$anchor popup=$popup frame=$window density=${density()} side=$side"
            trace.note(diagnostic)
            assertEquals("Right edges should align. $diagnostic", anchor.right, popup.right, tolerance)
            assertTrue("Popup must fit the available window. $diagnostic",
                popup.left >= window.left - tolerance && popup.right <= window.right + tolerance &&
                    popup.top >= window.top - tolerance && popup.bottom <= window.bottom + tolerance)
            val isBelow = abs(belowGap - gap) <= tolerance
            // Material can move the popup upward to respect its vertical window margin near the bottom edge.
            val isAbove = aboveGap >= -tolerance && aboveGap <= Space.xl.value * density() + tolerance
            assertTrue("Popup should open next to its button. $diagnostic", when (side) {
                Side.BELOW -> isBelow
                Side.ABOVE -> isAbove
                Side.EITHER -> isBelow || isAbove
            })
            popup
        }

    private fun dismissWithBack(trace: LibraryTestTrace, id: String) {
        trace.shell("input keyevent KEYCODE_BACK")
        awaitDismissal(id)
    }

    private fun awaitDismissal(id: String) {
        rule.waitUntilDoesNotExist(isPopup(), timeoutMillis = 5_000)
        button(id).assertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.screenBounds(): Rect {
        val node = fetchSemanticsNode()
        // The popup has a separate Compose root and Android window.
        return rule.runOnUiThread { Rect(node.positionOnScreen, node.size.toSize()) }
    }

    private fun windowFrame(): AndroidRect = rule.runOnUiThread {
        AndroidRect().also { rule.activity.window.decorView.getWindowVisibleDisplayFrame(it) }
    }

    private fun withDisplaySettings(trace: LibraryTestTrace, block: () -> Unit) {
        val originalFont = trace.shell("settings get system font_scale").trim()
        val originalOrientation = rule.activity.requestedOrientation
        val original = Configuration(rule.activity.resources.configuration)
        try {
            block()
        } finally {
            if (originalFont == "null") trace.shell("settings delete system font_scale")
            else trace.shell("settings put system font_scale $originalFont")
            rule.runOnUiThread { rule.activity.requestedOrientation = originalOrientation }
            waitForDisplay(original.orientation, original.fontScale)
        }
    }

    private fun setDisplay(trace: LibraryTestTrace, orientation: Int, font: Float) {
        trace.shell("settings put system font_scale $font")
        rule.runOnUiThread {
            rule.activity.requestedOrientation = if (orientation == Configuration.ORIENTATION_PORTRAIT)
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        waitForDisplay(orientation, font)
    }

    private fun waitForDisplay(orientation: Int, font: Float) {
        rule.waitUntil(30_000) {
            val config = rule.activity.resources.configuration
            config.orientation == orientation && abs(config.fontScale - font) < .01f
        }
        rule.waitForIdle()
    }

    private fun selectTheme(theme: ThemeMode) = rule.runOnIdle {
        ViewModelProvider(rule.activity)[FixtureShellViewModel::class.java].selectTheme(theme)
    }

    private fun selectDemo(scenario: DemoScenario) = rule.runOnIdle {
        model().onAction(DemoAction.SelectScenario(scenario))
    }

    private fun scrollToBook(id: String) {
        val index = model().state.value.reading.books.indexOfFirst { it.id.value == id }
        assertTrue("Book $id is present in the fixture", index >= 0)
        feed().performScrollToIndex(index + 1)
    }

    private fun model() = ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java]
    private fun density() = rule.activity.resources.displayMetrics.density
    private fun feed() = rule.onNodeWithTag("reading-feed")
    private fun button(id: String) = rule.onNodeWithTag("pin-menu-$id")

    private enum class Side { ABOVE, BELOW, EITHER }
}
