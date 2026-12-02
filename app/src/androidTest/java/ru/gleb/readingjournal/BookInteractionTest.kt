package ru.gleb.readingjournal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.book.BookScreen
import ru.gleb.readingjournal.ui.book.BookTab
import ru.gleb.readingjournal.ui.book.findBookDetails
import ru.gleb.readingjournal.ui.designsystem.JournalTheme

class BookInteractionTest {
    @get:Rule val rule = createComposeRule()

    private fun start(direction: LayoutDirection = LayoutDirection.Ltr) {
        val source = ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books
        val book = checkNotNull(findBookDetails(source.first().id, emptyList(), source))
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                JournalTheme {
                    Box(Modifier.fillMaxWidth().height(440.dp)) {
                        BookScreen(book, BookTab.READING, onBack = {}, onInformation = {})
                    }
                }
            }
        }
    }

    @Test fun rapidShortReversalDoesNotSendAPartialSwipeAcrossTwoTabs() {
        start()
        tab("statistics").performClick().assertIsSelected()
        node("book-header").performTouchInput {
            down(Offset(width * .90f, height * .42f))
            moveBy(Offset(-width * .82f, 4.dp.toPx()), delayMillis = 300)
            moveBy(Offset(width * .07f, 0f), delayMillis = 16)
            moveBy(Offset(width * .07f, 0f), delayMillis = 16)
            up()
        }
        tab("statistics").assertIsSelected()
        node("book-content-statistics").assertIsDisplayed()
    }

    @Test fun verticalContactDuringHorizontalSettleMovesTheVisiblePageAndKeepsItsPosition() {
        start()
        compact()
        val oldReading = scroll("reading")
        val pager = node("book-pager")
        rule.mainClock.autoAdvance = false
        try {
            pager.performTouchInput {
                down(Offset(width * .86f, height * .36f))
                moveBy(Offset(-width * .69f, 0f), delayMillis = 200)
                moveBy(Offset(-1f, 0f), delayMillis = 400)
                up()
            }
            rule.mainClock.advanceTimeBy(48)
            tab("statistics").assertIsSelected()
            val before = scroll("statistics")
            pager.performTouchInput {
                down(Offset(width * .79f, height * .90f))
                moveBy(Offset(12.dp.toPx(), -147.dp.toPx()), delayMillis = 240)
            }
            rule.mainClock.advanceTimeByFrame()
            assertTrue("The visible Statistics list must move", scroll("statistics") > before)
            pager.performTouchInput { moveBy(Offset(0f, -1f), delayMillis = 400); up() }
            rule.mainClock.advanceTimeBy(900)
            tab("statistics").assertIsSelected()
            assertTrue(scroll("statistics") > before)
            tab("reading").performClick()
            rule.mainClock.advanceTimeBy(900)
            assertEquals(oldReading, scroll("reading"), .01f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun verticalContactOnTheTrailingPageUsesThePageUnderTheFinger() {
        start()
        compact()
        val before = scroll("reading")
        val pager = node("book-pager")
        rule.mainClock.autoAdvance = false
        try {
            pager.performTouchInput {
                down(Offset(width * .86f, height * .37f))
                moveBy(Offset(-width * .67f, 0f), delayMillis = 200)
                moveBy(Offset(-1f, 0f), delayMillis = 400)
                up()
            }
            rule.mainClock.advanceTimeBy(16)
            tab("statistics").assertIsSelected()
            val beforeStatistics = scroll("statistics")
            pager.performTouchInput {
                down(Offset(width * .10f, height * .88f))
                moveBy(Offset(0f, -130.dp.toPx()), delayMillis = 210)
            }
            rule.mainClock.advanceTimeByFrame()
            assertTrue("Reading is still visible under the finger", scroll("reading") > before)
            assertEquals(beforeStatistics, scroll("statistics"), .01f)
            pager.performTouchInput { moveBy(Offset(0f, -1f), delayMillis = 400); up() }
            rule.mainClock.advanceTimeBy(900)
            tab("reading").assertIsSelected()
            assertTrue(scroll("reading") > before)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun aNewContactStopsTheListAnimationStartedByAnAccessibilityScrollAction() {
        start()
        compact()
        val list = node("book-content-reading")
        rule.mainClock.autoAdvance = false
        try {
            val before = scroll("reading")
            val distance = with(rule.density) { 580.dp.toPx() }
            list.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, distance)) }
            rule.mainClock.advanceTimeBy(64)
            val moving = scroll("reading")
            assertTrue("The accessibility action must start moving the list", moving > before)
            list.performTouchInput { down(center) }
            val paused = scroll("reading")
            rule.mainClock.advanceTimeBy(500)
            assertEquals(paused, scroll("reading"), .01f)
            list.performTouchInput {
                moveBy(Offset(0f, -110.dp.toPx()), delayMillis = 200)
                moveBy(Offset(0f, -1f), delayMillis = 400)
                up()
            }
            rule.mainClock.advanceTimeBy(450)
            assertTrue(scroll("reading") > paused)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun wheelScrollAndLogicalAccessibilityPagingStayAvailableInRtl() {
        start(LayoutDirection.Rtl)
        compact()
        val before = scroll("reading")
        node("book-content-reading").performMouseInput {
            moveTo(center)
            scroll(3f)
        }
        assertTrue(scroll("reading") > before)
        val pager = node("book-pager")
        pager.performSemanticsAction(SemanticsActions.PageRight) { assertTrue(it()) }
        tab("statistics").assertIsSelected()
        pager.performSemanticsAction(SemanticsActions.PageLeft) { assertTrue(it()) }
        tab("reading").assertIsSelected()
    }

    private fun compact() {
        node("book-header").performTouchInput {
            down(center)
            moveBy(Offset(0f, -235.dp.toPx()), delayMillis = 280)
            moveBy(Offset(0f, -1f), delayMillis = 400)
            up()
        }
        node("book-cover").assertWidthIsEqualTo(40.dp)
    }

    private fun scroll(tab: String) = node("book-content-$tab").fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun tab(key: String) = node("book-tab-$key")
    private fun node(tag: String) = rule.onNodeWithTag(tag)
}
