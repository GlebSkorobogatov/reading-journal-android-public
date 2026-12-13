package ru.gleb.readingjournal

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.book.BookScreen
import ru.gleb.readingjournal.ui.book.BookTab
import ru.gleb.readingjournal.ui.book.BookTab.NOTES
import ru.gleb.readingjournal.ui.book.BookTab.READING
import ru.gleb.readingjournal.ui.book.BookTab.STATISTICS
import ru.gleb.readingjournal.ui.book.findBookDetails
import ru.gleb.readingjournal.ui.designsystem.JournalTheme

class BookTouchHandoffTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var composeView: View
    private lateinit var root: SemanticsNode
    private val scene = mutableStateOf(Scene(READING))
    private var eventTime = 0L
    private var downTime = 0L

    @Test fun verticalMotionStartsOnTheFirstMoveAcrossAllReleaseToDownGaps() {
        val cases = listOf(
            Trial(0, READING, STATISTICS, fast = true, onHeader = true),
            Trial(16, STATISTICS, READING, compact = true, checkList = true),
            Trial(32, STATISTICS, NOTES, fast = true, compact = true, downward = true),
            Trial(50, NOTES, STATISTICS, onHeader = true),
            Trial(100, READING, STATISTICS, compact = true, onHeader = true, downward = true),
            Trial(150, STATISTICS, NOTES, compact = true, downward = true, book = "coast"),
            Trial(250, NOTES, STATISTICS, fast = true, onHeader = true),
        )
        start(cases.first().scene())
        cases.forEachIndexed { index, trial ->
            if (index > 0) show(trial.scene())
            if (trial.compact) compact(trial.from)
            handoff(trial)
        }
    }

    @Test fun firstUpwardMoveRestoresAndScrollsARevisitedEmptyPageDuringSettle() {
        start(Scene(STATISTICS, book = "coast"))
        tap(NOTES)
        settle()
        val expanded = onUi { bounds("book-cover").width }
        tap(STATISTICS)
        settle()
        compact(STATISTICS)
        assertTrue(onUi { bounds("book-cover").width } < expanded)
        handoff(Trial(32, STATISTICS, NOTES, book = "coast"), expanded)
        // The small upward gesture must leave the empty tab's own expanded endpoint.
        assertEquals(expanded, onUi { bounds("book-cover").width }, 1f)
    }

    @Test fun cancelAndAlternatingSwipesKeepVerticalInputAndPhysicalTabTapsAvailable() {
        start(Scene(READING))
        handoff(Trial(16, READING, STATISTICS, onHeader = true, cancel = true))
        repeat(2) {
            handoff(Trial(0, READING, STATISTICS, fast = true, onHeader = true))
            handoff(Trial(50, STATISTICS, READING, onHeader = true))
        }
        // The first tap catches a fractional swipe. The last tap is a direct first → third jump.
        val stroke = swipe(Trial(0, READING, STATISTICS, fast = true, onHeader = true))
        onUi { send(MotionEvent.ACTION_UP, stroke, after = 8) }
        advance(32)
        onUi {
            assertTrue("The tab tap must catch an unfinished swipe", unfinishedWidth(READING, STATISTICS) > 1f)
            physicalTap(READING)
        }
        advance(16)
        onUi { physicalTap(NOTES) }
        settle()
        assertSettled(NOTES)
    }

    private fun start(initial: Scene) {
        scene.value = initial
        val books = ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books
        rule.setContent {
            val current = scene.value
            val book = checkNotNull(findBookDetails(books.first { it.id.value == current.book }.id, emptyList(), books))
            val host = LocalView.current
            SideEffect { composeView = host }
            key(current) {
                JournalTheme {
                    Box(Modifier.fillMaxWidth().height(440.dp)) {
                        BookScreen(book, current.tab, onBack = {}, onInformation = {})
                    }
                }
            }
        }
        root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        rule.mainClock.autoAdvance = false
        eventTime = SystemClock.uptimeMillis()
        assertSettled(initial.tab)
    }

    private fun show(next: Scene) {
        onUi { scene.value = next }
        settle()
        assertSettled(next.tab)
    }

    private fun handoff(trial: Trial, savedExpandedWidth: Float? = null) {
        val indicatorAtStart = onUi { bounds("book-tab-indicator").center.x }
        val stroke = swipe(trial)
        val expected = if (trial.cancel) trial.from else trial.to
        val clockAtRelease = rule.mainClock.currentTime
        val towardRight = trial.to.ordinal > trial.from.ordinal
        val scope = if (trial.onHeader) "book-header" else "book-pager"
        val releaseAction = if (trial.cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
        var eventAtRelease = 0L
        var realAtRelease = 0L
        var fractionAtRelease = 0f
        var indicatorAtRelease = 0f

        fun release() {
            eventAtRelease = eventTime + 8
            fractionAtRelease = unfinishedWidth(trial.from, trial.to)
            indicatorAtRelease = bounds("book-tab-indicator").center.x
            realAtRelease = send(releaseAction, stroke, after = 8)
        }

        fun beforeDown(): Contact {
            val region = bounds(scope)
            val targetX = if (towardRight != trial.cancel) .76f else .24f
            val point = Offset(region.left + region.width * targetX, region.center.y)
            return Contact(point, visual(expected), scroll(if (trial.cancel) trial.to else trial.from),
                unfinishedWidth(trial.from, trial.to), visiblePage(expected)?.contains(point) == true)
        }

        fun nextDown(contact: Contact): Contact {
            val realAtDown = send(MotionEvent.ACTION_DOWN, contact.point, after = trial.gap)
            val horizontalGap = contact.unfinishedWidth
            val actualGap = eventTime - eventAtRelease
            val clockGap = rule.mainClock.currentTime - clockAtRelease
            val label = "$trial, " +
                "eventGap=${actualGap}ms clockGap=${clockGap}ms " +
                "dispatchGap=${(realAtDown - realAtRelease) / 1_000_000.0}ms, " +
                "unfinishedWidth=${horizontalGap}px (release=${fractionAtRelease}px), " +
                "header=${bounds("book-header")} firstEnd=$stroke secondDown=${contact.point} " +
                "pager=${bounds("book-pager")} pages=${BookTab.entries.associateWith(::visiblePage)} " +
                "indicator=$indicatorAtStart→$indicatorAtRelease→${bounds("book-tab-indicator").center.x}"
            Log.i("BookTouchHandoff", label)
            assertEquals("Event release-to-DOWN interval", trial.gap, actualGap)
            assertEquals("No automatic animation time elapsed between contacts", trial.gap, clockGap)
            assertTrue("$label: The tab indicator must move during the horizontal drag",
                abs(indicatorAtRelease - indicatorAtStart) > 1f)
            assertTrue("$label: The pager must be fractional on horizontal release", fractionAtRelease > 1f)
            assertTrue("$label: The pager must be fractional on vertical DOWN", horizontalGap > 1f)
            if (trial.gap >= 50) {
                assertTrue("The pager must have started settling before vertical DOWN",
                    horizontalGap < fractionAtRelease - 1f)
            }
            if (!trial.onHeader) assertTrue("The destination must be under the finger", contact.onExpectedTab)
            return contact
        }

        // At gap zero, dispatch UP and the new DOWN consecutively on the same Android UI turn.
        // For the other gaps, only the explicitly controlled Compose clock advances between them.
        val contact = if (trial.gap == 0L) {
            onUi {
                val before = beforeDown()
                release()
                nextDown(before)
            }
        } else {
            onUi { release() }
            advance(trial.gap)
            onUi { nextDown(beforeDown()) }
        }

        val firstDelta = pixels(if (trial.downward) 38 else -38)
        val first = contact.point + Offset(0f, firstDelta)
        onUi { send(MotionEvent.ACTION_MOVE, first, after = 16) }
        // Draw the response while the pointer is still held. Advancing one frame is only
        // needed for layout; waitForIdle cannot drive animation with autoAdvance disabled.
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        val afterFirst = onUi {
            if (trial.gap == 0L) {
                assertTrue("The first vertical response is sampled before the pager finishes",
                    unfinishedWidth(trial.from, trial.to) > 1f)
            }
            visual(expected)
        }
        val movedOnFirst = when {
            trial.checkList -> afterFirst.scroll > contact.visual.scroll
            savedExpandedWidth != null -> afterFirst.coverWidth in
                (contact.visual.coverWidth + 1f)..(savedExpandedWidth - 1f)
            else -> afterFirst.movedFrom(contact.visual, trial.downward)
        }
        assertTrue("$trial, first MOVE ignored while held. Before=${contact.visual}, after=$afterFirst", movedOnFirst)

        val second = first + Offset(0f, pixels(if (trial.downward) 18 else -18))
        onUi { send(MotionEvent.ACTION_MOVE, second, after = 16) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        val afterSecond = onUi { visual(expected) }
        assertTrue("$trial, second MOVE ignored while held. First=$afterFirst, second=$afterSecond",
            if (trial.checkList) afterSecond.scroll > afterFirst.scroll else afterSecond.movedFrom(afterFirst, trial.downward))

        onUi { send(MotionEvent.ACTION_UP, second, after = 300) }
        settle()
        assertSettled(expected)
        if (trial.checkList) {
            assertTrue("The accepted input must remain on the target tab",
                onUi { scroll(expected) } >= afterSecond.scroll)
            val sourceBefore = contact.otherScroll
            tap(trial.from)
            settle()
            assertEquals("The outgoing list must retain its old position", sourceBefore, onUi { scroll(trial.from) }, .01f)
        }
    }

    private fun compact(tab: BookTab) {
        onUi {
            val header = bounds("book-header")
            val start = Offset(header.center.x, header.top + pixels(260))
            val end = start + Offset(0f, -pixels(245))
            send(MotionEvent.ACTION_DOWN, start)
            send(MotionEvent.ACTION_MOVE, end, after = 350)
            send(MotionEvent.ACTION_UP, end, after = 350)
        }
        settle()
        assertSettled(tab)
        assertEquals(pixels(40), onUi { bounds("book-cover").width }, 1f)
        assertTrue("The setup must leave compact chrome and hidden islands",
            onUi { find("book-information")?.config?.getOrNull(SemanticsActions.OnClick) == null })
    }

    private fun swipe(trial: Trial): Offset {
        val header = onUi { bounds("book-header") }
        val towardsNext = trial.to.ordinal > trial.from.ordinal
        val start = Offset(
            header.left + header.width * if (towardsNext) .86f else .14f,
            header.top + header.height * .35f,
        )
        val travel = header.width * (if (trial.cancel) .30f else .61f) * if (towardsNext) -1 else 1
        val stepDuration = if (trial.fast) 12L else 58L
        onUi { send(MotionEvent.ACTION_DOWN, start) }
        val moves = 8
        repeat(moves) { move ->
            val point = start + Offset(travel * (move + 1) / moves, 0f)
            onUi { send(MotionEvent.ACTION_MOVE, point, after = stepDuration) }
            // Apply the drag and its layout while the first contact is still held.
            // The measured interval starts at release after the final move.
            rule.mainClock.advanceTimeByFrame()
        }
        return start + Offset(travel, 0f)
    }

    private fun physicalTap(tab: BookTab) {
        val point = bounds("book-tab-${tab.name.lowercase()}").center
        send(MotionEvent.ACTION_DOWN, point, after = 16)
        send(MotionEvent.ACTION_UP, point, after = 32)
    }

    private fun tap(tab: BookTab) = onUi { physicalTap(tab) }

    private fun send(action: Int, point: Offset, after: Long = 0): Long {
        eventTime += after
        if (action == MotionEvent.ACTION_DOWN) downTime = eventTime
        val origin = IntArray(2)
        composeView.getLocationOnScreen(origin)
        // Supply Compose's local point and keep MotionEvent's raw position in screen space.
        val event = MotionEvent.obtain(downTime, eventTime, action, point.x + origin[0], point.y + origin[1], 0)
        event.offsetLocation(-origin[0].toFloat(), -origin[1].toFloat())
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        val dispatchTime = SystemClock.elapsedRealtimeNanos()
        try {
            val handled = composeView.dispatchTouchEvent(event)
            if (action == MotionEvent.ACTION_DOWN) {
                assertTrue("The pointer must hit the Compose fixture at $point", handled)
            }
        } finally {
            event.recycle()
        }
        return dispatchTime
    }

    private fun advance(time: Long) = rule.mainClock.advanceTimeBy(time, ignoreFrameDuration = true)

    private fun settle() {
        advance(850)
        rule.waitForIdle()
    }

    private fun assertSettled(tab: BookTab) = onUi {
        assertTrue("$tab must be selected", tagged("book-tab-${tab.name.lowercase()}").config[SemanticsProperties.Selected])
        val page = checkNotNull(visiblePage(tab))
        assertTrue("The selected tab has a nonempty viewport: $page", page.width > 0f && page.height > 0f)
        assertEquals("The selected tab fills the viewport", bounds("book-pager").width, page.width, 1f)
    }

    // A precomposed third tab can report viewport-sized bounds before it has been placed.
    // Only the two pages taking part in this swipe define its remaining horizontal distance.
    private fun unfinishedWidth(from: BookTab, to: BookTab): Float = bounds("book-pager").width -
        maxOf(visiblePage(from)?.width ?: 0f, visiblePage(to)?.width ?: 0f)

    private fun visiblePage(tab: BookTab): Rect? {
        val node = find(content(tab)) ?: return null
        if (!node.layoutInfo.isPlaced) return null
        val page = Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
        val visible = page.intersect(bounds("book-pager"))
        return visible.takeIf { it.width > 0f && it.height > 0f }
    }

    private fun visual(tab: BookTab) = Visual(
        bounds("book-cover").width,
        bounds("book-pager").top,
        scroll(tab),
    )

    private fun scroll(tab: BookTab) =
        find(content(tab))?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: 0f

    private fun bounds(tag: String): Rect = tagged(tag).boundsInRoot

    private fun tagged(tag: String) = checkNotNull(find(tag)) { "No semantics node tagged $tag" }

    private fun find(tag: String, node: SemanticsNode = root): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        return node.children.firstNotNullOfOrNull { find(tag, it) }
    }

    private fun content(tab: BookTab) = "book-content-${tab.name.lowercase()}"

    private fun pixels(value: Int): Float = with(rule.density) { value.dp.toPx() }

    private fun <T> onUi(action: () -> T): T = rule.runOnUiThread(action)

    private class Scene(val tab: BookTab, val book: String = "atlas")

    private data class Trial(
        val gap: Long,
        val from: BookTab,
        val to: BookTab,
        val fast: Boolean = false,
        val compact: Boolean = false,
        val checkList: Boolean = false,
        val onHeader: Boolean = false,
        val downward: Boolean = false,
        val book: String = "atlas",
        val cancel: Boolean = false,
    ) {
        fun scene() = Scene(from, book)
    }

    private data class Contact(
        val point: Offset,
        val visual: Visual,
        val otherScroll: Float,
        val unfinishedWidth: Float,
        val onExpectedTab: Boolean,
    )

    private data class Visual(val coverWidth: Float, val listTop: Float, val scroll: Float) {
        fun movedFrom(previous: Visual, downward: Boolean): Boolean {
            val sign = if (downward) 1 else -1
            return (coverWidth - previous.coverWidth) * sign > 1f ||
                (listTop - previous.listTop) * sign > 1f ||
                (previous.scroll - scroll) * sign > .01f
        }
    }
}
