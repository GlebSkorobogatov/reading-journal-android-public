package ru.gleb.readingjournal

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect as AndroidRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.app.FixtureShellViewModel
import ru.gleb.readingjournal.app.ThemeMode

class BookFormsLayoutTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    private fun tag(id: String) = rule.onNodeWithTag(id)
    private fun action(label: String) = rule.onNode(hasContentDescription(label) and hasClickAction())
    private fun add() {
        action("Библиотека").performClick()
        action("Добавить книгу").performClick()
        tag("book-form").assertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.bounds(): Rect {
        val node = fetchSemanticsNode()
        return rule.runOnUiThread { Rect(node.positionOnScreen, node.size.toSize()) }
    }

    private fun capture(trace: LibraryTestTrace, name: String) {
        rule.waitForIdle()
        trace.capture("ui05-$name")
    }

    private fun verifyFullText(node: SemanticsNodeInteraction, expected: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.assertTextEquals(expected).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertFalse("Text must wrap without clipping: $expected", layouts.single().hasVisualOverflow)
    }

    @Test fun rotatedDarkFormKeepsLongMetadataAndUsesAnAccessibleMenuNearWindowEdge() {
        withConfiguration("ui05-dark") { trace ->
            rule.runOnIdle { ViewModelProvider(rule.activity)[FixtureShellViewModel::class.java].selectTheme(ThemeMode.DARK) }
            tag("theme-true").assertExists()
            tag("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
            tag("open-atlas").performClick()
            tag("book-information").performClick()
            tag("info-author").assertTextEquals("Анна Северная")
            action("Редактировать").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
            val title = "Тайный дневник исследователя старинных библиотек и дальних берегов северного моря"
            val publisher = "Издательское объединение хранителей редких книг и древних рукописей ".repeat(3).trim()
            tag("form-title").performTextReplacement(title)
            tag("form-extras").assert(hasStateDescription("Развёрнуто"))
            tag("form-publisher").performScrollTo().performTextReplacement(publisher)
            verifyFormRecreation(trace, title, publisher)
            for (scale in listOf(1.3f, 1.5f)) {
                trace.shell("settings put system font_scale $scale")
                awaitDisplay(Configuration.ORIENTATION_PORTRAIT, scale)
                waitForIme(false)
                tag("form-extras").assert(hasStateDescription("Развёрнуто"))
                val total = tag("form-pages").bounds()
                val initial = tag("form-initial").bounds()
                assertTrue("Page fields must stack at scale $scale", initial.top >= total.bottom - 1f)
                tag("form-title").assertTextContains(title)
            }
            tag("form-title").performScrollTo()
            capture(trace, "14-dark-large")
            rule.runOnUiThread { rule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            awaitDisplay(Configuration.ORIENTATION_LANDSCAPE, 1.5f)
            waitForIme(false)
            tag("form-publisher").assertTextContains(publisher)
            val form = tag("book-form")
            val offset = form.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            if (offset > 0) form.performSemanticsAction(SemanticsActions.ScrollBy) { scroll ->
                assertTrue(scroll(0f, -offset))
            }
            val menu = tag("cover-menu").performScrollTo().assertIsDisplayed()
            val anchor = menu.bounds()
            menu.performTouchInput { click() }
            rule.waitUntilExactlyOneExists(isPopup(), timeoutMillis = 10_000)
            val popup = rule.onNode(isPopup()).assertIsDisplayed().bounds()
            val window = rule.runOnUiThread {
                AndroidRect().also { rule.activity.window.decorView.getWindowVisibleDisplayFrame(it) }
            }
            capture(trace, "15-menu-landscape")
            assertEquals("Popup follows the icon after rotation", anchor.right, popup.right, 2f)
            assertTrue("Popup $popup must stay inside $window", popup.top >= window.top - 2f &&
                popup.bottom <= window.bottom + 2f && popup.left >= window.left - 2f && popup.right <= window.right + 2f)
            rule.onNodeWithText("Удалить обложку").performScrollTo().assertIsDisplayed()
            trace.shell("input keyevent KEYCODE_BACK")
            rule.waitUntilDoesNotExist(isPopup(), timeoutMillis = 10_000)
            tag("form-save").performScrollTo().assertIsDisplayed().performClick()
            verifyFullText(tag("info-title"), title)
            verifyFullText(rule.onNodeWithText(publisher, useUnmergedTree = true), publisher)
            tag("info-title").performScrollTo()
            capture(trace, "16-information-landscape")
            action("Назад").performClick()
            tag("book-title").assertTextEquals(title)
            tag("book-back").performClick()
            tag("reading-feed").performScrollToNode(hasText(title))
            rule.onNodeWithText(title).assertIsDisplayed()
        }
    }

    private fun verifyFormRecreation(trace: LibraryTestTrace, title: String, publisher: String) {
        val extras = tag("form-extras")
        val publisherField = tag("form-publisher")
        var previous: FixtureActivity? = null
        try {
            // Compare scroll positions with the same available height on both sides of recreation.
            extras.performScrollTo()
            recordFormState(trace, "before-collapse", title, publisher)
            extras.performClick()
            recordFormState(trace, "after-collapse", title, publisher)
            extras.assert(hasStateDescription("Свёрнуто"))
            publisherField.assertDoesNotExist()
            extras.performClick()
            recordFormState(trace, "after-expand", title, publisher)
            extras.assert(hasStateDescription("Развёрнуто"))
            waitForIme(false)
            tag("form-save").performScrollTo().assertIsDisplayed()
            val before = tag("form-save").bounds()
            recordFormState(trace, "before-recreate", title, publisher)
            assertDraftText("form-title", title)
            assertDraftText("form-publisher", publisher)
            previous = rule.activity
            rule.activityRule.scenario.recreate()

            // Keep the first read and scroll assertion at the original synchronization points.
            tag("form-publisher").assertTextContains(publisher)
            waitForIme(false)
            assertEquals("Restored scroll after recreation", before.top, tag("form-save").bounds().top, 2f)
            recordFormState(trace, "after-recreate", title, publisher)
            tag("book-form").assertExists()
            extras.assert(hasStateDescription("Развёрнуто"))
            assertDraftText("form-title", title)
            assertDraftText("form-publisher", publisher)
        } catch (failure: Throwable) {
            runCatching {
                trace.note("REL02H primary failure: $failure")
                recordFormState(trace, "failure", title, publisher)
            }.exceptionOrNull()?.let(failure::addSuppressed)
            if (previous != null) {
                runCatching {
                    trace.awaitWindow(rule, "REL02H recreated form", replaced = previous, timeoutMillis = 10_000)
                    recordFormState(trace, "window-ready-after-failure", title, publisher)
                    val mergedPublisherCount = rule.onAllNodesWithTag("form-publisher").fetchSemanticsNodes().size
                    trace.note("REL02H window-ready-after-failure mergedPublisherCount=$mergedPublisherCount")
                }.exceptionOrNull()?.let(failure::addSuppressed)
            }
            runCatching {
                trace.note("REL02H failure semantics (unmerged)\n" +
                    rule.onAllNodes(isRoot(), useUnmergedTree = true).printToString())
            }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { trace.capture("ui05-rel02h-recreation-failure") }
                .exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private fun assertDraftText(id: String, expected: String) {
        val value = tag(id).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
        assertEquals("Editable text of $id", expected, value)
    }

    private fun recordFormState(trace: LibraryTestTrace, phase: String, title: String, publisher: String) {
        val window = rule.runOnUiThread {
            val host = rule.activity
            val decor = host.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            val visible = AndroidRect().also { decor.getWindowVisibleDisplayFrame(it) }
            "$host attached=${decor.isAttachedToWindow} focus=${decor.hasWindowFocus()} " +
                "laidOut=${decor.isLaidOut} layoutRequested=${decor.isLayoutRequested} visible=$visible " +
                "ime=${insets?.isVisible(WindowInsetsCompat.Type.ime())}"
        }
        trace.note("REL02H $phase $window")
        val tags = listOf("book-form", "form-extras", "form-title", "form-publisher", "form-save",
            "info-title", "book-details-atlas", "reading-feed")
        val nodes = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag),
            useUnmergedTree = true).fetchSemanticsNodes()
        val states = rule.runOnUiThread {
            tags.map { id ->
                val matches = nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                val properties = matches.joinToString { node ->
                    val scroll = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                    val value = node.config.getOrNull(SemanticsProperties.EditableText)?.text
                    val expected = when (id) {
                        "form-title" -> title
                        "form-publisher" -> publisher
                        else -> null
                    }
                    "bounds=${node.boundsInWindow} size=${node.size} " +
                        "state=${node.config.getOrNull(SemanticsProperties.StateDescription)} " +
                        "scroll=${scroll?.value?.invoke()}/${scroll?.maxValue?.invoke()} " +
                        "valueLength=${value?.length} exact=${expected?.let { value == it }}"
                }
                "REL02H $phase $id count=${matches.size} $properties"
            }
        }
        trace.note(states.joinToString("\n"))
    }

    @Test fun saveStaysReachableWithTheRealImeAndLargeText() {
        withConfiguration("ui05-ime") { trace ->
            add()
            trace.shell("settings put system font_scale 1.5")
            awaitDisplay(Configuration.ORIENTATION_PORTRAIT, 1.5f)
            focusFieldWithIme("form-title")
            tag("form-title").performTextInput("Небо")
            tag("form-title").assertTextContains("Небо")
            verifySaveWithIme(trace, "17-keyboard")
            waitForIme(false)
            tag("form-author").assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            rule.runOnUiThread { rule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            awaitDisplay(Configuration.ORIENTATION_LANDSCAPE, 1.5f)
            focusFieldWithIme("form-author")
            tag("form-author").performTextInput("Анна")
            verifySaveWithIme(trace, "18-keyboard-landscape")
            waitForIme(false)
            tag("form-pages").assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        }
    }

    private fun focusFieldWithIme(id: String) {
        val field = tag(id).performScrollTo().assertIsDisplayed()
        rule.waitUntil("The form window has focus before tapping $id", 20_000) {
            rule.runOnUiThread { rule.activity.window.decorView.hasWindowFocus() }
        }
        field.performTouchInput { click() }.assertIsFocused()
        waitForIme(true)
    }

    private fun verifySaveWithIme(trace: LibraryTestTrace, name: String) {
        val save = tag("form-save").performScrollTo().assertIsDisplayed().assertIsEnabled()
        val viewport = tag("book-form").bounds()
        val button = save.bounds()
        assertTrue("The whole button must fit $viewport while editing: $button",
            button.top >= viewport.top - 2f && button.bottom <= viewport.bottom + 2f)
        assertTrue(imeVisible())
        capture(trace, name)
        save.performTouchInput { click(center) }
    }

    @Test fun invalidYearInCollapsedHistoryIsRevealedAndRecoveredWithoutLosingTheStart() {
        add()
        tag("form-title").performTextReplacement("Истории приморских городов")
        tag("form-author").performTextReplacement("Ирина Берег")
        tag("form-pages").performScrollTo().performTextReplacement("640")
        tag("status-COMPLETE").performScrollTo().performClick()
        tag("start-YEAR").performScrollTo().performClick()
        tag("start-year").performScrollTo().performTextReplacement("2020")
        tag("end-YEAR").performScrollTo().performClick()
        tag("end-year").performScrollTo().performTextReplacement("2019")
        tag("form-history").performScrollTo().performClick()
        tag("end-year").assertDoesNotExist()
        tag("form-save").performScrollTo().performClick()
        val message = rule.onNodeWithText("Завершение не может быть раньше начала чтения")
        message.assertIsDisplayed()
        tag("start-year").assertTextContains("2020")
        tag("end-UNKNOWN").performScrollTo().performClick()
        message.assertDoesNotExist()
        tag("form-save").performScrollTo().performClick()
        tag("library-count").assertTextEquals("25 книг")
        rule.onNodeWithText("Указать уже прочитанные страницы?").assertDoesNotExist()
    }

    private fun waitForIme(visible: Boolean) = rule.waitUntil("IME visibility = $visible", 20_000) {
        imeVisible() == visible
    }

    private fun imeVisible(): Boolean = rule.runOnUiThread {
        ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }

    private fun withConfiguration(name: String, block: (LibraryTestTrace) -> Unit) {
        LibraryTestTrace(name, stage = "ui05").use { trace ->
            val original = Configuration(rule.activity.resources.configuration)
            val requested = rule.activity.requestedOrientation
            val scaleSetting = trace.shell("settings get system font_scale").trim()
            trace.note("REL02G_BEFORE raw=$scaleSetting effective=${original.fontScale} " +
                "orientation=${original.orientation} requested=$requested pid=${android.os.Process.myPid()}")
            try {
                block(trace)
            } finally {
                if (scaleSetting == "null") trace.shell("settings delete system font_scale")
                else trace.shell("settings put system font_scale $scaleSetting")
                rule.runOnUiThread { rule.activity.requestedOrientation = requested }
                awaitDisplay(original.orientation, original.fontScale)
                val restoredSetting = trace.shell("settings get system font_scale").trim()
                val restored = Configuration(rule.activity.resources.configuration)
                trace.note("REL02G_AFTER raw=$restoredSetting effective=${restored.fontScale} " +
                    "orientation=${restored.orientation} requested=${rule.activity.requestedOrientation} " +
                    "pid=${android.os.Process.myPid()}")
            }
        }
    }

    private fun awaitDisplay(orientation: Int, scale: Float) {
        rule.waitUntil("Laid out window with orientation=$orientation, fontScale=$scale", 30_000) {
            rule.runOnUiThread {
                val host = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<FixtureActivity>().singleOrNull() ?: return@runOnUiThread false
                val configuration = host.resources.configuration
                val screen = host.window.decorView
                configuration.orientation == orientation && abs(configuration.fontScale - scale) < .01f &&
                    screen.isLaidOut && !screen.isLayoutRequested &&
                    (screen.width > screen.height) == (orientation == Configuration.ORIENTATION_LANDSCAPE)
            }
        }
        rule.waitForIdle()
    }
}
