package ru.gleb.readingjournal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.spring
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.book.*
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.designsystem.LocalJournalDark

class BookAccessibilityTest {
    private val animationScale = mutableFloatStateOf(0f)
    @get:Rule val rule = createComposeRule(ComposeUiTestConfig(effectContext = object : MotionDurationScale {
        override val scaleFactor get() = animationScale.floatValue
    }))

    private val source = ReadingDemoFixtures.create(DemoScenario.LONG_TEXT).books
    private val book = checkNotNull(findBookDetails(source.first().id, emptyList(), source))
    private val scale = mutableFloatStateOf(1f)
    private val theme = mutableStateOf(ThemeMode.SYSTEM)

    private fun start() = rule.setContent {
        val density = Density(LocalDensity.current.density, scale.floatValue)
        CompositionLocalProvider(LocalDensity provides density) {
            JournalTheme(theme.value) {
                Box(Modifier.fillMaxSize().testTag("book-theme-${LocalJournalDark.current}")) {
                    BookScreen(book, BookTab.READING, onBack = {}, onInformation = {})
                }
            }
        }
    }

    @Test fun fullTitleAndActionsStayAccessibleInAllThemesAndLargeCompactLayout() {
        start()
        for ((mode, tag) in listOf(ThemeMode.LIGHT to "book-theme-false", ThemeMode.DARK to "book-theme-true")) {
            rule.runOnIdle { theme.value = mode }
            rule.onNodeWithTag(tag).assertIsDisplayed()
            rule.onNodeWithTag("book-title").assertTextEquals(book.title)
        }
        rule.runOnIdle {
            theme.value = ThemeMode.SYSTEM
            scale.floatValue = 1.5f
        }
        val layout = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag("book-title").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertFalse("The expanded title must fit at the enlarged font scale", layout.single().hasVisualOverflow)
        rule.onNodeWithTag("book-header").performTouchInput {
            down(center)
            moveBy(Offset(0f, -210.dp.toPx()), delayMillis = 200)
            moveBy(Offset(0f, -1f), delayMillis = 400)
            up()
        }
        val cover = rule.onNodeWithTag("book-cover").fetchSemanticsNode().boundsInWindow
        val progress = rule.onNodeWithTag("book-progress-label").fetchSemanticsNode().boundsInWindow
        assertTrue("At large font scale the progress starts below the miniature", progress.top >= cover.bottom)
        rule.onNodeWithTag("book-title").assertTextEquals(book.title)
        rule.onNodeWithTag("book-information").assertHasClickAction()
        rule.onNodeWithTag("book-tab-statistics").assertTextEquals("Статистика").performClick().assertIsSelected()
    }

    @Test fun shortWideHeaderScrollsToBookDetailsWithLargeTextAndFixedTabs() {
        assertExpandedHeaderOverflow(500, 320)
    }

    @Test fun narrowPortraitHeaderScrollsToBookDetailsWithLargeTextAndFixedTabs() {
        assertExpandedHeaderOverflow(320, 480)
    }

    private fun startInSafeViewport(width: Int, height: Int) {
        rule.setContent {
            // Apply the host's real system insets before defining the synthetic safe viewport.
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                    JournalTheme(ThemeMode.LIGHT) {
                        Box(Modifier.size(width.dp, height.dp).testTag("sized-book-viewport")) {
                            BookScreen(book, BookTab.READING, onBack = {}, onInformation = {})
                        }
                    }
                }
            }
        }
        assertEquals(IntSize(width, height), rule.onNodeWithTag("sized-book-viewport")
            .fetchSemanticsNode().layoutInfo.coordinates.size)
    }

    private fun assertExpandedHeaderOverflow(width: Int, height: Int) {
        startInSafeViewport(width, height)
        val header = rule.onNodeWithTag("book-header")
        val tabs = rule.onNodeWithTag("book-tabs").assertIsDisplayed()
        val title = rule.onNodeWithTag("book-title").assertTextEquals(book.title)
        val cover = rule.onNodeWithTag("book-cover")
        val titleLayout = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(titleLayout) }
        assertFalse("The expanded title must keep every line", titleLayout.single().hasVisualOverflow)

        val initialTabs = tabs.fetchSemanticsNode().boundsInWindow
        assertTrue("The safe viewport keeps at least a 48 px tab target", initialTabs.height >= 48f)
        val initialCoverWidth = cover.fetchSemanticsNode().layoutInfo.coordinates.size.width
        val initialTitleY = title.fetchSemanticsNode().layoutInfo.coordinates.localToWindow(Offset.Zero).y
        header.performTouchInput {
            down(Offset(width * .7f, 60f))
            moveBy(Offset(0f, -48f), delayMillis = 200)
        }
        try {
            val titleY = title.fetchSemanticsNode().layoutInfo.coordinates.localToWindow(Offset.Zero).y
            assertTrue("Header text must move while the finger is still down", titleY < initialTitleY - 1f)
            assertEquals(initialTabs, tabs.fetchSemanticsNode().boundsInWindow)
            assertEquals(initialCoverWidth, cover.fetchSemanticsNode().layoutInfo.coordinates.size.width)
        } finally {
            header.performTouchInput {
                moveBy(Offset(0f, -1f), delayMillis = 300)
                up()
            }
        }

        val remaining = linkedMapOf(
            "author" to rule.onNodeWithText(book.author),
            "status" to rule.onNodeWithText(book.status.label),
            "progress label" to rule.onNode(hasTestTag("book-progress-label") and hasText(book.progress.label)),
            "progress track" to rule.onNodeWithTag("book-progress-track"),
        )
        val lastLine = titleLayout.single().let { it.lineCount - 1 }
        var titleEndVisible = false
        for (step in 0..64) {
            val viewport = header.fetchSemanticsNode().boundsInWindow
            val titleY = title.fetchSemanticsNode().layoutInfo.coordinates.localToWindow(Offset.Zero).y
            val lastLineTop = titleY + titleLayout.single().getLineTop(lastLine)
            val lastLineBottom = titleY + titleLayout.single().getLineBottom(lastLine)
            titleEndVisible = titleEndVisible || (lastLineTop >= viewport.top && lastLineBottom <= viewport.bottom)
            remaining.entries.removeAll { (_, node) ->
                if (!node.isDisplayed()) return@removeAll false
                val visible = node.fetchSemanticsNode()
                visible.boundsInWindow.height >= visible.layoutInfo.coordinates.size.height - 1f
            }
            if (remaining.isEmpty() && titleEndVisible) break
            header.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, 20f) }
        }
        assertTrue("The last title line must scroll fully into view", titleEndVisible)
        assertTrue("Details must become visible in the expanded header: ${remaining.keys}", remaining.isEmpty())
        assertEquals(initialTabs, tabs.fetchSemanticsNode().boundsInWindow)
        rule.onNodeWithTag("book-tab-reading").assertIsSelected()
        header.performTouchInput { swipeLeft() }
        rule.onNodeWithTag("book-tab-statistics").assertIsSelected()
    }

    @Test fun expandedTabRestoresItsHeaderOffsetAfterAVisitToACompactTab() {
        animationScale.floatValue = 1f
        startInSafeViewport(500, 320)
        val header = rule.onNodeWithTag("book-header")
        val cover = rule.onNodeWithTag("book-cover")
        val title = rule.onNodeWithTag("book-title")
        fun range() = header.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun coverWidth() = cover.fetchSemanticsNode().layoutInfo.coordinates.size.width
        fun titleY() = title.fetchSemanticsNode().layoutInfo.coordinates.localToWindow(Offset.Zero).y

        val expandedCover = coverWidth()
        val readingScroll = range().maxValue() * .6f
        assertTrue("The expanded Reading header must overflow", readingScroll > 24f)
        header.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, readingScroll)) }
        val savedOffset = range().value()
        assertEquals(readingScroll, savedOffset, 1f)
        val savedTitleY = titleY()

        rule.onNodeWithTag("book-tab-statistics").performClick().assertIsSelected()
        assertEquals("Statistics starts with its own offset", 0f, range().value(), 1f)
        val statisticsEnd = range().maxValue()
        header.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, statisticsEnd)) }
        assertEquals(statisticsEnd, range().value(), 1f)
        rule.onNodeWithTag("book-content-statistics").performTouchInput {
            down(center)
            moveBy(Offset(0f, -150f), delayMillis = 300)
            moveBy(Offset(0f, -1f), delayMillis = 400)
            up()
        }
        assertTrue("Statistics must leave the header fully compact", coverWidth() < expandedCover)
        rule.onNodeWithText(book.author).assertDoesNotExist()

        rule.onNodeWithTag("book-tab-reading").performClick().assertIsSelected()
        assertEquals(expandedCover, coverWidth())
        assertEquals("Reading must restore its own expanded header offset", savedOffset, range().value(), 1f)
        assertEquals(savedTitleY, titleY(), 1f)
    }

    @Test fun zeroMotionFinishesTheHeaderAndTabWithoutAnIntermediateRestState() {
        start()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("book-header").performTouchInput {
                down(center)
                moveBy(Offset(0f, -190.dp.toPx()), delayMillis = 100)
                moveBy(Offset(0f, -1f), delayMillis = 400)
                up()
            }
            repeat(3) { rule.mainClock.advanceTimeByFrame() }
            rule.onNodeWithTag("book-cover").assertWidthIsEqualTo(40.dp)
            rule.onNodeWithTag("book-tab-statistics").performClick()
            repeat(3) { rule.mainClock.advanceTimeByFrame() }
            rule.onNodeWithTag("book-tab-statistics").assertIsSelected()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun progressMovesContinuouslyPastTheCoverForShortAndLongTitles() {
        val collapse = mutableFloatStateOf(.8f)
        val displayed = mutableStateOf(book.copy(title = "Короткая книга"))
        rule.setContent {
            JournalTheme {
                Box(Modifier.widthIn(max = 411.dp).fillMaxWidth()) {
                    BookHeader(displayed.value, collapse.floatValue, 500.dp,
                        wideAndShort = false, stackCompactProgress = false)
                }
            }
        }
        val maximumStep = with(rule.density) { 12.dp.toPx() }
        for (edition in listOf(displayed.value, book)) {
            rule.runOnIdle { displayed.value = edition }
            var previous: Float? = null
            for (step in 40..50) {
                rule.runOnIdle { collapse.floatValue = step / 50f }
                val track = rule.onNodeWithTag("book-progress-track").fetchSemanticsNode().boundsInWindow
                val cover = rule.onNodeWithTag("book-cover").fetchSemanticsNode().boundsInWindow
                assertTrue("The progress track must not intersect the cover",
                    track.left >= cover.right || track.top >= cover.bottom)
                previous?.let { assertTrue("The progress jumped near ${step / 50f}", abs(it - track.top) <= maximumStep) }
                previous = track.top
            }
        }
    }

    @Test fun theHorizontalChildOwnsMotionUntilTheSameSwipeReachesItsEdge() {
        lateinit var scrollNearEdge: (Int) -> Unit
        lateinit var bookPager: PagerState
        rule.setContent {
            val pager = rememberPagerState { BookTab.entries.size }
            val input = rememberBookPageScroll(pager, spring())
            BookPager(pager, Modifier.fillMaxSize().bookSwipe(input), input) { index ->
                SideEffect { bookPager = pager }
                if (index == 0) {
                    val scroll = rememberScrollState()
                    val scope = rememberCoroutineScope()
                    SideEffect { scrollNearEdge = { margin -> scope.launch { scroll.scrollTo(scroll.maxValue - margin) } } }
                    Row(Modifier.fillMaxSize().horizontalScroll(scroll).testTag("book-horizontal-strip")) {
                        Box(Modifier.size(2000.dp, 48.dp))
                        Text("Конец")
                    }
                } else {
                    Text("Вкладка $index")
                }
            }
        }
        val strip = rule.onNodeWithTag("book-horizontal-strip")
        strip.performTouchInput { swipeLeft() }
        rule.onNodeWithText("Вкладка 1").assertDoesNotExist()
        val margin = with(rule.density) { 32.dp.roundToPx() }
        rule.runOnIdle { scrollNearEdge(margin) }
        rule.waitForIdle()
        val semanticDistance = with(rule.density) { 160.dp.toPx() }
        strip.performSemanticsAction(SemanticsActions.ScrollBy) { it(semanticDistance, 0f) }
        rule.runOnIdle {
            assertEquals(0, bookPager.currentPage)
            assertEquals(0f, bookPager.currentPageOffsetFraction, .01f)
        }
        rule.runOnIdle { scrollNearEdge(margin) }
        rule.waitForIdle()
        var dragWidth = 0f
        strip.performTouchInput {
            dragWidth = width.toFloat()
            down(Offset(dragWidth * .92f, centerY))
            moveBy(Offset(-dragWidth * .48f, 0f), delayMillis = 200)
        }
        val midway = rule.runOnIdle { bookPager.currentPage + bookPager.currentPageOffsetFraction }
        assertTrue("The horizontal remainder must reach the pager before release, position=$midway", midway in 0.05f..0.60f)
        strip.performTouchInput { moveBy(Offset(-dragWidth * .36f, 0f), delayMillis = 150); up() }
        rule.onNodeWithText("Вкладка 1").assertIsDisplayed()
    }
}
