package ru.gleb.readingjournal

import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import ru.gleb.readingjournal.testing.FixtureActivity

class SystemThemeTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    private val rule = createAndroidComposeRule<FixtureActivity>()
    private val trace = LibraryTestTrace("system-theme", "rel02a")

    // Keep the existing STALL collector armed through ActivityScenario.close and Compose teardown.
    @get:Rule val traced = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() = trace.use {
                trace.step("SystemThemeTest including Compose rule") { rule.apply(base, description).evaluate() }
            }
        }
    }

    @Test fun systemThemeTracksAndroidNightModeAndManualModeOverridesIt() {
        val original = nightMode()
        val initial = trace.awaitWindow(rule, "initial", timeoutMillis = 15_000)
        val mask = rule.runOnUiThread { initial.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK }
        var replaced: FixtureActivity? = null
        withRestoration(
            { trace.shell("cmd uimode night $original") },
            { assertEquals(original, nightMode()) },
            { trace.awaitWindow(rule, "restore $original", replaced, 15_000) {
                it.uiMode and Configuration.UI_MODE_NIGHT_MASK == mask
            } },
        ) {
            replaced = night("yes", Configuration.UI_MODE_NIGHT_YES).takeIf { mask != Configuration.UI_MODE_NIGHT_YES }
            trace.step("assert system dark") { rule.onAllNodesWithTag("theme-true").assertCountEquals(1) }
            trace.step("manual light and return to system") {
                rule.onNodeWithContentDescription("Настройки").performClick()
                rule.onNodeWithText("Светлая").performClick()
                rule.onNodeWithTag("theme-false").assertExists()
                rule.onNodeWithText("Системная").performClick()
                rule.onNodeWithTag("theme-true").assertExists()
            }
            replaced = night("no", Configuration.UI_MODE_NIGHT_NO).takeIf { mask != Configuration.UI_MODE_NIGHT_NO }
            trace.step("assert system light") { rule.onAllNodesWithTag("theme-false").assertCountEquals(1) }
        }
        trace.note("Test body complete, closing Compose rule")
    }

    private fun nightMode(): String = trace.shell("cmd uimode night").lineSequence()
        .first { it.startsWith("Night mode: ") }.substringAfter("Night mode: ").trim()
        .also { check(it in setOf("yes", "no", "auto", "custom")) { "Unsupported night mode: $it" } }

    private fun night(mode: String, expected: Int): FixtureActivity {
        val replaced = rule.runOnUiThread {
            rule.activity.takeIf { it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != expected }
        }
        trace.shell("cmd uimode night $mode")
        assertEquals(mode, nightMode())
        return trace.awaitWindow(rule, "night $mode", replaced, 15_000) {
            it.uiMode and Configuration.UI_MODE_NIGHT_MASK == expected
        }
    }
}
