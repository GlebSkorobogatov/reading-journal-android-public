package ru.gleb.readingjournal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.ui.book.BookHistoryCard
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.BookTabs
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.overview.ConfirmedPagesIndicator
import ru.gleb.readingjournal.ui.overview.QuantityUi

class BookPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun tabsRecoverFromZeroWidthAndSubDpSectors() {
        val width = mutableStateOf(240.dp)
        var measuredWidth = -1
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                JournalTheme(ThemeMode.LIGHT) {
                    Box(Modifier.width(width.value).onSizeChanged { measuredWidth = it.width }) {
                        BookTabs(position = { 2f }, selected = 2, onSelect = {})
                    }
                }
            }
        }
        val notes = rule.onNodeWithTag("book-tab-notes")
        val indicator = rule.onNodeWithTag("book-tab-indicator")
        notes.assertIsDisplayed().assertIsSelected()
        val normalIndicatorWidth = indicator.assertIsDisplayed().fetchSemanticsNode().size.width
        for (widthPx in listOf(0, 1)) {
            rule.runOnIdle { width.value = widthPx.dp }
            rule.runOnIdle { assertEquals(widthPx, measuredWidth) }
        }
        rule.runOnIdle { width.value = 240.dp }
        notes.assertIsDisplayed().assertIsSelected()
        assertEquals(normalIndicatorWidth, indicator.assertIsDisplayed().fetchSemanticsNode().size.width)
    }

    @Test fun historyKeepsDateRangeAndActualContributionSeparateInBothThemes() {
        val theme = mutableStateOf(ThemeMode.LIGHT)
        val scale = mutableFloatStateOf(1f)
        val entry = mutableStateOf(BookReadingSample(LocalDate.of(2026, 11, 18), 189..200, 7))
        rule.setContent {
            val density = Density(LocalDensity.current.density, scale.floatValue)
            CompositionLocalProvider(LocalDensity provides density) {
                JournalTheme(theme.value) {
                    Box(Modifier.width(310.dp)) { BookHistoryCard(entry.value) }
                }
            }
        }
        val date = rule.onNodeWithText("18 ноября 2026")
        val range = rule.onNodeWithText("Страницы 189–200")
        val contribution = rule.onNodeWithContentDescription("Подтверждено 7 страниц")
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            rule.runOnIdle { theme.value = mode }
            date.assertIsDisplayed()
            range.assertIsDisplayed()
            contribution.assertIsDisplayed().assertHasNoClickAction()
            assertTrue(date.fetchSemanticsNode().boundsInWindow.bottom < range.fetchSemanticsNode().boundsInWindow.top)
            assertTrue(range.fetchSemanticsNode().boundsInWindow.right <=
                contribution.fetchSemanticsNode().boundsInWindow.left)
        }
        rule.runOnIdle {
            scale.floatValue = 1.5f
            entry.value = entry.value.copy(range = 123456789..987654321, pageCount = 123456789)
        }
        rule.onNodeWithText("Страницы 123456789–987654321").assertIsDisplayed()
        rule.onNodeWithContentDescription("Подтверждено 123 456 789 страниц").assertIsDisplayed()
    }

    @Test fun confirmedTotalIsInlineOrWrapsAndPreservesAllValuesInBothThemes() {
        val theme = mutableStateOf(ThemeMode.LIGHT)
        val scale = mutableFloatStateOf(1f)
        val quantity = mutableStateOf(QuantityUi(168))
        rule.setContent {
            val density = Density(LocalDensity.current.density, scale.floatValue)
            CompositionLocalProvider(LocalDensity provides density) {
                JournalTheme(theme.value) {
                    Column(Modifier.width(310.dp)) {
                        ConfirmedPagesIndicator(quantity.value, Modifier.testTag("confirmed-sample"))
                    }
                }
            }
        }
        val label = "Подтверждённые страницы текущего цикла"
        val caption = "Подтверждённые страницы"
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            rule.runOnIdle {
                theme.value = mode
                scale.floatValue = 1f
                quantity.value = QuantityUi(168)
            }
            val ordinaryValue = rule.onNodeWithText("168", useUnmergedTree = true).assertIsDisplayed()
            val ordinaryCaption = rule.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()
            val valueBounds = ordinaryValue.fetchSemanticsNode().boundsInWindow
            val captionBounds = ordinaryCaption.fetchSemanticsNode().boundsInWindow
            assertTrue("Inline caption at ordinary size", captionBounds.left > valueBounds.right &&
                captionBounds.top >= valueBounds.top && captionBounds.bottom <= valueBounds.bottom)
            ordinaryValue.assertAllTextFits("Ordinary value, theme=$mode")
            ordinaryCaption.assertAllTextFits("Ordinary caption, theme=$mode")
            assertEquals(1, ordinaryCaption.textLayout().lineCount)

            rule.runOnIdle { scale.floatValue = 1.5f }
            for ((input, expected) in listOf(
                QuantityUi(168) to "168 страниц",
                QuantityUi(1_234_567) to "1 234 567 страниц",
                QuantityUi(0) to "0 страниц",
                QuantityUi(null, "Сохранилась неполная история") to "значение неизвестно. Сохранилась неполная история",
                QuantityUi(12, "Подтверждена только часть диапазонов") to "не менее 12 страниц. Подтверждена только часть диапазонов",
            )) {
                rule.runOnIdle { quantity.value = input }
                rule.onNodeWithTag("confirmed-sample").assertIsDisplayed().assertHasNoClickAction()
                    .assertContentDescriptionEquals("$label, $expected")
                val count = expected.substringBefore(" страниц").removePrefix("не менее ")
                val valueNode = rule.onNodeWithText(if (input.value == null) "—" else count, useUnmergedTree = true)
                    .assertIsDisplayed()
                val captionNode = rule.onNodeWithText(
                    if (input.value != null && input.explanation != null) "$caption · минимум" else caption,
                    useUnmergedTree = true,
                ).assertIsDisplayed()
                val context = "theme=$mode scale=${scale.floatValue} quantity=$input"
                valueNode.assertAllTextFits("Value $context")
                captionNode.assertAllTextFits("Caption $context")
                if (input.value == 1_234_567) {
                    assertTrue("Caption wraps below the wide count ($context)",
                        captionNode.fetchSemanticsNode().boundsInWindow.top >=
                            valueNode.fetchSemanticsNode().boundsInWindow.bottom)
                }
            }
        }
    }

    private fun SemanticsNodeInteraction.assertAllTextFits(context: String) {
        val layout = textLayout()
        val text = layout.layoutInput.text.text
        val diagnostic = "$context, text=«$text», size=${layout.size}, " +
            "paragraph=${layout.multiParagraph.width}×${layout.multiParagraph.height}, lines=${layout.lineCount}"
        assertFalse(diagnostic, layout.hasVisualOverflow)
        assertEquals(diagnostic, text.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }
}
