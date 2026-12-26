package ru.gleb.readingjournal

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.app.FixtureShellViewModel
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.ui.designsystem.DarkColors
import ru.gleb.readingjournal.ui.designsystem.LightColors
import kotlin.math.roundToInt

class FloatingChromeShellTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()
    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @Test fun navigationIconsAreCenteredAt28DpAndTintEverySelectionInBothThemes() {
        val labels = listOf("Читаю сейчас", "Статистика", "Библиотека")
        val tabs = labels.map { rule.onNode(tab and hasContentDescription(it)) }
        for ((mode, palette) in listOf(ThemeMode.LIGHT to LightColors, ThemeMode.DARK to DarkColors)) {
            rule.runOnIdle { ViewModelProvider(rule.activity)[FixtureShellViewModel::class.java].selectTheme(mode) }
            for ((selected, target) in tabs.withIndex()) {
                // Measure the resting tint. Touch input starts a native ripple whose fade can
                // still be drawn over the icon after Compose has finished the tab transition.
                target.performSemanticsAction(SemanticsActions.OnClick).assertIsSelected()
                rule.onAllNodes(tab).assertCountEquals(3)
                val island = rule.onNodeWithTag("chrome-tabs").fetchSemanticsNode().boundsInRoot
                val indicator = rule.onNodeWithTag("tab-indicator").fetchSemanticsNode().boundsInRoot
                val sectors = tabs.map { it.fetchSemanticsNode().boundsInRoot }
                val icons = labels.map { label ->
                    rule.onNodeWithTag("nav-icon-$label", useUnmergedTree = true).assertIsDisplayed()
                        .fetchSemanticsNode()
                }
                with(rule.density) {
                    assertEquals(3f * 72.dp.roundToPx() + 2f * 12.dp.roundToPx(), island.width, 1f)
                    assertEquals(52.dp.roundToPx().toFloat(), island.height, 1f)
                    assertEquals(24.dp.roundToPx().toFloat(), indicator.width, 1f)
                    assertEquals(2.dp.roundToPx().toFloat(), indicator.height, 1f)
                    assertEquals(sectors[selected].center.x, indicator.center.x, 1f)
                    icons.zip(sectors).forEach { (node, sector) ->
                        val icon = node.boundsInRoot
                        assertEquals(72.dp.roundToPx().toFloat(), sector.width, 1f)
                        assertEquals(52.dp.roundToPx().toFloat(), sector.height, 1f)
                        assertEquals(28.dp.roundToPx().toFloat(), icon.width, 1f)
                        assertEquals(28.dp.roundToPx().toFloat(), icon.height, 1f)
                        assertEquals(sector.center.x, icon.center.x, 1f)
                        assertEquals(sector.center.y, icon.center.y, 1f)
                    }
                }
                val root = rule.onRoot()
                val rootNode = root.fetchSemanticsNode()
                val origin = rootNode.boundsInRoot
                val image = root.captureToImage()
                val bitmap = image.asAndroidBitmap()
                val pixels = image.toPixelMap()
                val surface = palette.surface.toArgb()
                icons.forEachIndexed { index, node ->
                    val icon = node.boundsInRoot
                    // captureToImage crops to the captured node's rounded bounds.
                    val region = android.graphics.Rect(
                        icon.left.roundToInt() - origin.left.roundToInt(),
                        icon.top.roundToInt() - origin.top.roundToInt(),
                        icon.right.roundToInt() - origin.left.roundToInt(),
                        icon.bottom.roundToInt() - origin.top.roundToInt(),
                    )
                    val expected = if (index == selected) palette.accent.toArgb() else palette.textSecondary.toArgb()
                    val diagnostic = "${mode.name}/${labels[index]} (selected=${labels[selected]}) " +
                        "expected=${expected.argbHex()}, sample=$region, icon(root=$icon, window=${node.boundsInWindow}), " +
                        "root(local=$origin, window=${rootNode.boundsInWindow}), " +
                        "bitmap=${image.width}x${image.height} ${bitmap.config} ${bitmap.colorSpace?.name}"
                    assertTrue("Icon sample outside the capture. $diagnostic",
                        !region.isEmpty && region.left >= 0 && region.top >= 0 &&
                            region.right <= pixels.width && region.bottom <= pixels.height)
                    val colors = mutableMapOf<Int, Int>()
                    for (y in region.top until region.bottom) {
                        for (x in region.left until region.right) {
                            val color = pixels[x, y].toArgb()
                            colors[color] = (colors[color] ?: 0) + 1
                        }
                    }
                    val ink = colors[expected] ?: 0
                    // A handful of antialiased edge pixels must not pass for the stroke tint.
                    val dominantInk = colors.entries.filter { it.key != surface }.maxByOrNull { it.value }
                    if (ink <= 8 || dominantInk?.key != expected) {
                        val frequent = colors.entries.sortedByDescending { it.value }.take(8)
                            .joinToString { "${it.key.argbHex()}×${it.value}" }
                        fail("Icon tint must be the most frequent non-surface color with more than 8 " +
                            "exact sRGB pixels, found $ink. Dominant ink=${dominantInk?.key?.argbHex()}. $diagnostic. " +
                            "Most frequent ARGB pixels: $frequent")
                    }
                }
                saveShot(bitmap, "nav-icons-${BuildConfig.SOURCE_SHA.take(8)}-${mode.name}-$selected")
            }
        }
    }

    private fun Int.argbHex(): String = "#${toUInt().toString(16).padStart(8, '0')}"

    @Test fun realListsHideOnlyForAUserScrollAndTheNextTabRestoresThem() {
        rule.runOnIdle {
            ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java]
                .onAction(DemoAction.SelectScenario(DemoScenario.MANY))
        }
        rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("record-extra-12"))
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        // ScrollToIndex(0) on API 26 left this list at the end. A swipe there is overscroll and
        // must not hide the islands, so the return to the top is the same scroll used to reach the end.
        rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("reading-subtitle"))
        rule.waitForIdle()
        rule.onNodeWithTag("reading-subtitle").assertIsDisplayed()
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        rule.onNodeWithTag("reading-feed").performTouchInput {
            down(center)
            moveBy(Offset(0f, -520f))
            up()
        }
        rule.waitForIdle()
        val reading = runCatching {
            rule.onNodeWithText("Не количество страниц, а глубина понимания.").assertExists()
        }.isSuccess
        org.junit.Assert.assertEquals("reading=$reading progress=${chromeProgress()}", 1f, chromeProgress(), 0.02f)
        rule.onNodeWithContentDescription("Настройки").assertDoesNotExist()
        rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
        rule.onNodeWithTag("open-atlas").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithContentDescription("Назад").assertIsDisplayed()
        assertBookNavigation()
        rule.onNodeWithContentDescription("Назад").performClick()
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        rule.onNode(tab and hasContentDescription("Статистика")).performClick()
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        rule.onNode(tab and hasContentDescription("Статистика")).assertIsSelected()
        rule.onAllNodes(tab).assertCountEquals(3)
    }

    @Test fun contentPassesBehindTheIslandsInBothThemes() {
        rule.runOnIdle {
            ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java]
                .onAction(DemoAction.SelectScenario(DemoScenario.MANY))
        }
        for ((mode, name) in listOf(ThemeMode.LIGHT to "light", ThemeMode.DARK to "dark")) {
            rule.runOnIdle {
                ViewModelProvider(rule.activity)[FixtureShellViewModel::class.java].selectTheme(mode)
            }
            rule.onNodeWithTag("reading-subtitle").assertIsDisplayed()
            shot("overlay-$name-visible")
            rule.onNodeWithTag("reading-feed").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 360f) }
            rule.waitForIdle()
            assertEquals(0f, chromeProgress(), 0.001f)
            shot("overlay-$name-behind")
            rule.onNodeWithTag("reading-feed").performTouchInput { swipeUp() }
            rule.waitForIdle()
            assertEquals(1f, chromeProgress(), 0.02f)
            shot("overlay-$name-hidden")
            rule.onNodeWithTag("reading-feed").performTouchInput { swipeDown() }
            rule.waitForIdle()
            assertEquals(0f, chromeProgress(), 0.02f)
            shot("overlay-$name-restored")
            rule.onNodeWithTag("reading-feed").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
            rule.waitForIdle()
        }
    }

    @Test fun realFeedExtendsUnderTheIslandsAndTheLastBookClearsThem() {
        rule.runOnIdle {
            ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java]
                .onAction(DemoAction.SelectScenario(DemoScenario.MANY))
        }
        val root = rule.onNodeWithTag("chrome-root").fetchSemanticsNode().boundsInRoot
        val feed = rule.onNodeWithTag("reading-feed").fetchSemanticsNode().boundsInRoot
        val tabs = rule.onNode(tab and hasContentDescription("Библиотека")).fetchSemanticsNode().boundsInRoot
        assertEquals(root.top, feed.top, 1f)
        assertEquals(root.bottom, feed.bottom, 1f)
        assertTrue(feed.bottom > tabs.top + 1f)
        rule.onNodeWithTag("reading-feed").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        val book = rule.onNodeWithTag("book-extra-12").fetchSemanticsNode().boundsInRoot
        assertTrue("last book ${book.bottom} tabs ${tabs.top}", book.bottom <= tabs.top + 1f)
        val progress = rule.onNodeWithTag("chrome-progress", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription].toFloat()
        assertEquals(0f, progress, 0.001f)
    }

    @Test fun emptyReadingAndHorizontalMotionKeepTheIslands() {
        rule.runOnIdle {
            ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java]
                .onAction(DemoAction.SelectScenario(DemoScenario.EMPTY))
        }
        rule.onNodeWithTag("reading-empty").assertIsDisplayed()
        rule.onNodeWithTag("reading-feed").performTouchInput { swipeUp() }
        rule.onNodeWithTag("reading-feed").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        rule.onAllNodes(tab).assertCountEquals(3)
    }

    @Test fun childScreensUseBackAndReturnWithTheIslandsVisible() {
        rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
        rule.onNodeWithTag("open-atlas").performClick()
        rule.onNodeWithContentDescription("Назад").assertIsDisplayed()
        assertBookNavigation()
        rule.onNodeWithText("Атлас тихих открытий").assertIsDisplayed()
        rule.onNodeWithContentDescription("Назад").performClick()
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        rule.onAllNodes(tab).assertCountEquals(3)
        rule.onNode(tab and hasContentDescription("Читаю сейчас")).assertIsSelected()
    }

    @Test fun predictiveSettingsBackDoesNotScale() {
        rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
        rule.onNodeWithContentDescription("Настройки").performClick()
        rule.onNodeWithText("Тема").assertIsDisplayed()
        val initial = settingsBounds()
        rule.runOnUiThread {
            val dispatcher = rule.activity.onBackPressedDispatcher
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(120f, 100f, 0.6f, BackEventCompat.EDGE_LEFT))
        }
        rule.waitForIdle()
        val during = settingsBounds()
        assertEquals(initial.width, during.width, 1f)
        assertEquals(initial.height, during.height, 1f)
        assertTrue(during.left > initial.left + 1f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("library-search").assertIsDisplayed()
        rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).assertIsSelected()
    }

    @Test fun themesAndBothOrientationsKeepTheThreeTabs() {
        rule.onNodeWithContentDescription("Настройки").performClick()
        rule.onNodeWithText("Тёмная").performClick()
        rule.onNodeWithContentDescription("Назад").performClick()
        rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
        for (landscape in listOf(true, false)) {
            rule.runOnUiThread {
                rule.activity.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            val expected = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            rule.waitUntil(30_000) { rule.activity.resources.configuration.orientation == expected }
            rule.onNodeWithContentDescription("Настройки").assertIsDisplayed()
            rule.onAllNodes(tab).assertCountEquals(3)
            rule.onNode(tab and hasContentDescription("Читаю сейчас")).assertIsSelected()
        }
    }

    private fun chromeProgress(): Float = rule.onNodeWithTag("chrome-progress", useUnmergedTree = true)
        .fetchSemanticsNode().config[SemanticsProperties.StateDescription].toFloat()

    private fun assertBookNavigation() {
        rule.onNodeWithTag("chrome-tabs").assertDoesNotExist()
        rule.onAllNodes(tab).assertCountEquals(3)
        for (page in listOf("reading", "statistics", "notes")) {
            rule.onNode(tab and hasTestTag("book-tab-$page")).assertIsDisplayed()
        }
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.waitForIdle(1_000, 3_000)
        val bitmap = automation.takeScreenshot() ?: return
        saveShot(bitmap, name)
    }

    private fun saveShot(bitmap: Bitmap, name: String) {
        val file = File(rule.activity.filesDir, "screenshots/$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun settingsBounds(): Rect {
        val coordinates = rule.onNodeWithTag("settings-content").fetchSemanticsNode().layoutInfo.coordinates
        var root = coordinates
        while (root.parentLayoutCoordinates != null) root = requireNotNull(root.parentLayoutCoordinates)
        return root.localBoundingBoxOf(coordinates, clipBounds = false)
    }
}
