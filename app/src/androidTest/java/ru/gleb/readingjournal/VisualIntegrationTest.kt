package ru.gleb.readingjournal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.designsystem.JournalChrome
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.designsystem.JournalType
import ru.gleb.readingjournal.ui.overview.StatisticsDestination

@RunWith(AndroidJUnit4::class)
class VisualIntegrationTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()
    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun offset() = node("statistics-feed").fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun target(item: SemanticsNodeInteraction) {
        val size = item.assertHasClickAction().fetchSemanticsNode().size
        val minimum = rule.density.density * 48f - .5f
        assertTrue("Target $size", minOf(size.width, size.height) >= minimum)
    }

    @Test fun threeRootsAndExactlyFourAccessibleOutletsReturnToTheSameOverview() {
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        val titles = listOf("Читаю сейчас", "Статистика", "Библиотека")
        val tabs = rule.onAllNodes(tab).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }
        assertEquals(titles, tabs.map { it.config[SemanticsProperties.ContentDescription].single() })
        titles.forEach { target(rule.onNode(tab and hasContentDescription(it))) }
        rule.onNode(tab and hasContentDescription(titles.first())).assertIsSelected()
        rule.onNode(tab and hasContentDescription("Статистика")).performClick().assertIsSelected()

        val outlets = linkedMapOf(
            "xp-card" to "Achievements",
            "overview-ReadingDynamics" to "ReadingDynamics",
            "overview-ActivityCalendar" to "ActivityCalendar",
            "overview-ReadingRecords" to "ReadingRecords",
        )
        assertEquals(outlets.values.toList(), StatisticsDestination.entries.map { it.route })
        val actions = rule.onAllNodes(hasAnyAncestor(hasTestTag("statistics-feed")) and hasClickAction())
            .fetchSemanticsNodes()
        assertEquals((outlets.keys + listOf("period-PREVIOUS", "period-NEXT")).sorted(),
            actions.map { it.config[SemanticsProperties.TestTag] }.sorted())
        for (tag in listOf("period-PREVIOUS", "period-NEXT")) target(node(tag))
        node("period-NEXT").performScrollTo().performClick()
        for ((tag, route) in outlets) {
            val item = node(tag).performScrollTo()
            target(item)
            val before = offset()
            item.performClick()
            node("page-$route").assertIsDisplayed()
            node("placeholder-content").assertDoesNotExist()
            node("chrome-tabs").assertDoesNotExist()
            val back = rule.onNodeWithContentDescription("Назад")
            target(back)
            back.performClick()
            node("selected-period").assertTextEquals("30 дней")
            node(tag).assertIsDisplayed()
            assertEquals(before, offset(), 1f)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class IslandHeadingTest {
    @get:Rule val rule = createComposeRule()

    // Retain the historical JUnit ID for matrix comparison. REL-02D uses 150% at this width.
    @Test fun achievementsAt320DpAndDoubleScaleKeepsEveryLetterAndNoOrphan() {
        rule.setContent {
            // Let the child choose 320 dp even when the host requires a full-width root.
            Box {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                    JournalTheme {
                        Box(Modifier.width(320.dp)) {
                            JournalChrome("Достижения", "Назад", {}) {}
                        }
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        val heading = rule.onNodeWithText("Достижения").assertIsDisplayed()
        heading.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val reported = layouts.single()
        val input = reported.layoutInput
        // AndroidX b/586010498: simple Text semantics can pair the available paragraph
        // width with a narrower measured node. Reapply the original layout inputs.
        val layout = TextMeasurer(input.fontFamilyResolver, input.defaultLocaleList,
            input.density, input.layoutDirection).measure(
            text = input.text, style = input.style, overflow = input.overflow,
            softWrap = input.softWrap, maxLines = input.maxLines, placeholders = input.placeholders,
            constraints = input.constraints,
        )
        val root = rule.onNodeWithTag("chrome-root").fetchSemanticsNode().size
        val text = heading.fetchSemanticsNode()
        val title = rule.onNodeWithTag("chrome-title").fetchSemanticsNode().boundsInRoot
        val back = rule.onNodeWithTag("chrome-action").fetchSemanticsNode().boundsInRoot
        val bounds = text.boundsInRoot
        val details = "hostDensity=${rule.density.density} hostFontScale=${rule.density.fontScale} " +
            "root=$root node=${text.size} text=$bounds title=$title action=$back " +
            "density=${input.density.density} fontScale=${input.density.fontScale} " +
            "constraints=${input.constraints} semantics=${reported.describe()} measured=${layout.describe()}"
        LibraryTestTrace("island-heading").use { trace ->
            trace.note(details)
            // Capture this same frame even on failure, keeping the assertion as the primary error.
            withRestoration({ trace.capture("island-heading-320-font1.5") }) {
                assertEquals(details, 320, root.width)
                assertEquals(details, 1f, input.density.density, 0f)
                assertEquals(details, 1.5f, input.density.fontScale, 0f)
                assertEquals(details, JournalType.section.fontSize, input.style.fontSize)
                assertEquals(details, "Достижения", input.text.text)
                assertEquals(details, text.size, reported.size)
                assertEquals(details, reported.size, layout.size)
                assertFalse(details, reported.didOverflowHeight)
                if (reported.didOverflowWidth) {
                    // Only the known one-line, unused-space mismatch is admissible.
                    assertEquals(details, 1, reported.lineCount)
                    assertEquals(details, input.constraints.maxWidth.toFloat(), reported.multiParagraph.width, 0f)
                    assertTrue(details, reported.multiParagraph.maxIntrinsicWidth <= text.size.width)
                }
                assertFalse(details, layout.hasVisualOverflow)
                assertTrue(details, layout.lineCount > 0)
                assertEquals(details, reported.lineCount, layout.lineCount)
                assertEquals(details, "Достижения".length, layout.getLineEnd(layout.lineCount - 1))
                for (line in 0 until layout.lineCount) {
                    assertEquals(details, reported.getLineStart(line), layout.getLineStart(line))
                    assertEquals(details, reported.getLineEnd(line), layout.getLineEnd(line))
                    assertTrue(details, layout.getLineEnd(line) - layout.getLineStart(line) > 1)
                    for (result in listOf(reported, layout)) {
                        assertFalse(details, result.isLineEllipsized(line))
                        assertTrue(details, result.getLineLeft(line) >= 0f && result.getLineRight(line) <= text.size.width)
                    }
                }
                assertTrue(details, bounds.width == text.size.width.toFloat() && bounds.height == text.size.height.toFloat())
                assertTrue(details, title.left <= bounds.left && title.right >= bounds.right &&
                    title.top <= bounds.top && title.bottom >= bounds.bottom)
                assertTrue(details, title.right < back.left)
            }
        }
    }

    private fun TextLayoutResult.describe(): String {
        val lines = (0 until lineCount).joinToString { line ->
            "${getLineStart(line)}..${getLineEnd(line)} x=${getLineLeft(line)}..${getLineRight(line)} " +
                "y=${getLineTop(line)}..${getLineBottom(line)} ellipsis=${isLineEllipsized(line)}"
        }
        return "size=$size paragraph=${multiParagraph.width}x${multiParagraph.height} " +
            "intrinsic=${multiParagraph.maxIntrinsicWidth} lines=$lineCount [$lines] " +
            "didOverflowWidth=$didOverflowWidth didOverflowHeight=$didOverflowHeight hasVisualOverflow=$hasVisualOverflow"
    }
}
