package ru.gleb.readingjournal

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.*
import ru.gleb.readingjournal.testing.FixtureActivity
import java.io.File
import kotlin.math.abs

/** Uses Android system font_scale, including separate dialog windows, not a local density override. */
class AccessibilityMatrixTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()
    @Test fun themesAtAllRequiredFontScales() = LibraryTestTrace("accessibility-matrix").use { trace ->
        trace.withFixtureDisplay(rule) {
            for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                for (fontScale in listOf(1f, 1.3f, 1.5f)) {
                    val replaced = rule.runOnUiThread {
                        rule.activity.takeIf { abs(it.resources.configuration.fontScale - fontScale) >= .01f }
                    }
                    trace.shell("settings put system font_scale $fontScale")
                    trace.awaitWindow(rule, "font=$fontScale", replaced) { abs(it.fontScale - fontScale) < .01f }
                    rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
                    rule.onNodeWithTag("library-search").assertIsDisplayed()
                    rule.onNodeWithContentDescription("Настройки").performClick()
                    rule.onNode(hasText(theme.label, substring = true) and hasClickAction()).performScrollTo().performClick()
                    rule.onNodeWithText("Каталог компонентов · debug").performScrollTo().performClick()
                    rule.onNodeWithText("Недоступное действие").performScrollTo().assertIsNotEnabled()
                    rule.onNodeWithText("Открыть диалог").performScrollTo().performClick()
                    rule.onNodeWithText("Закрыть").assertIsDisplayed()
                    save("dialog-${theme.name}-$fontScale")
                    rule.onNodeWithText("Закрыть").performClick()
                    rule.onNodeWithContentDescription("Назад").performClick()
                    rule.onNodeWithContentDescription("Назад").performClick()
                    rule.onNode(hasContentDescription("Читаю сейчас") and hasClickAction()).performClick()
                }
            }
        }
    }

    private fun save(name: String) {
        val file = File(rule.activity.filesDir, "screenshots/$name.png")
        file.parentFile?.mkdirs()
        rule.waitForIdle()
        file.outputStream().use { stream ->
            check(requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                .compress(Bitmap.CompressFormat.PNG, 100, stream))
        }
    }
}
