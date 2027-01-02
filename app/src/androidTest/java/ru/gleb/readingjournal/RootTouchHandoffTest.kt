package ru.gleb.readingjournal

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import ru.gleb.readingjournal.app.JournalApp
import ru.gleb.readingjournal.app.FixtureShellViewModel
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel

class RootTouchHandoffTest {
    private val motion = TestMotion()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>(
        // Each direction covers seven contacts on the software API 26 emulator.
        ComposeUiTestConfig(effectContext = motion, testTimeout = 8.minutes),
    )

    private lateinit var activity: ComponentActivity
    private lateinit var root: SemanticsNode
    private lateinit var shell: FixtureShellViewModel
    private var eventTime = 0L
    private var downTime = 0L

    @Test fun readingToStatistics() = allGaps(Page.READING, Page.STATISTICS)

    @Test fun statisticsToReading() = allGaps(Page.STATISTICS, Page.READING)

    @Test fun statisticsToLibrary() = allGaps(Page.STATISTICS, Page.LIBRARY)

    @Test fun libraryToStatistics() = allGaps(Page.LIBRARY, Page.STATISTICS)

    @Test fun cancelledAndAlternatingSwipesKeepVerticalInputAndPhysicalTabTapsAvailable() {
        start()
        handoff(Trial(Page.READING, Page.STATISTICS, gap = 16, kind = Stroke.CANCEL))
        handoff(Trial(Page.READING, Page.STATISTICS, gap = 0, kind = Stroke.SHORT))
        repeat(2) {
            handoff(Trial(Page.READING, Page.STATISTICS, gap = 0, kind = Stroke.FAST))
            handoff(Trial(Page.STATISTICS, Page.READING, gap = 32, kind = Stroke.SLOW))
        }

        prepare(Page.READING, Page.STATISTICS)
        val stroke = swipe(Trial(Page.READING, Page.STATISTICS, gap = 0, kind = Stroke.FAST))
        onUi { send(MotionEvent.ACTION_UP, stroke, after = 8) }
        advance(48)
        onUi {
            assertFractional(Page.STATISTICS)
            physicalTap(Page.LIBRARY)
        }
        settle()
        assertSettled(Page.LIBRARY)
    }

    @Test fun offsetsSurviveSwipesAndTheVisibleHorizontalStatusStripHasPriority() {
        start()
        onUi { dragVertically(bounds(Page.READING.feed).center) }
        settle()
        val readingOffset = onUi { scroll(Page.READING) }
        assertTrue("Reading must scroll by the setup drag", readingOffset > 0f)

        handoff(Trial(Page.READING, Page.STATISTICS, gap = 16, kind = Stroke.FAST))
        val statisticsOffset = onUi { scroll(Page.STATISTICS) }
        handoff(Trial(Page.STATISTICS, Page.LIBRARY, gap = 32, kind = Stroke.SLOW))
        val libraryOffset = onUi { scroll(Page.LIBRARY) }
        assertTrue("Statistics must retain the vertical input", statisticsOffset > 0f)
        assertTrue("Library must retain the vertical input", libraryOffset > 0f)

        navigate(Page.READING)
        assertEquals(readingOffset, onUi { scroll(Page.READING) }, .01f)
        navigate(Page.STATISTICS)
        assertEquals(statisticsOffset, onUi { scroll(Page.STATISTICS) }, .01f)
        navigate(Page.LIBRARY)
        assertEquals(libraryOffset, onUi { scroll(Page.LIBRARY) }, .01f)

        reset(Page.LIBRARY)
        val stripTag = "library-statuses"
        val strip = onUi { bounds(stripTag) }
        assertTrue("The horizontal strip must be visible", strip.width > 0f && strip.height > 0f)
        onUi { dragStrip(strip, towardEnd = true) }
        settle()
        val end = onUi { horizontalScroll(stripTag) }
        assertTrue("The nested strip must scroll", end > 0f)
        assertSettled(Page.LIBRARY)
        onUi { dragStrip(strip, towardEnd = false) }
        settle()
        assertTrue("The strip must scroll in the opposite direction", onUi { horizontalScroll(stripTag) } < end)
        assertSettled(Page.LIBRARY)
        // A second swipe at the leading edge still belongs to the strip.
        onUi { dragStrip(strip, towardEnd = false) }
        settle()
        assertEquals(0f, onUi { horizontalScroll(stripTag) }, 1f)
        assertSettled(Page.LIBRARY)
    }

    @Test fun aContactOnTheDepartingSliverStopsScrollingItWhenItBecomesInvisible() {
        start()
        val source = Page.READING
        val target = Page.STATISTICS
        prepare(source, source)
        val end = swipe(Trial(source, target, gap = 0, kind = Stroke.FAST))
        val (point, before, targetBefore) = onUi {
            send(MotionEvent.ACTION_UP, end, after = 8)
            assertFractional(target)
            val sourceBounds = bounds(source.viewport)
            assertTrue("The departing page must still be visible on the second DOWN", sourceBounds.width > 1f)
            send(MotionEvent.ACTION_DOWN, sourceBounds.center, after = 0)
            Triple(sourceBounds.center, scroll(source), scroll(target))
        }

        val first = point + Offset(0f, -firstDragDistance())
        val second = first + Offset(0f, -pixels(26))
        val hiddenOffset = try {
            val firstMove = moveAndRead(source, first)
            assertTrue("The first MOVE must reach the departing page while it is visible", firstMove.scroll > before)
            onUi { assertTrue("The departing page is still visible during the first MOVE", bounds(source.viewport).width > 1f) }

            advance(650)
            rule.waitForIdle()
            val departingOffset = onUi {
                assertEquals("The departing page must be invisible before the next MOVE", 0f, bounds(source.viewport).width, 1f)
                scroll(source)
            }
            val laterMove = moveAndRead(source, second)
            assertEquals("The same pointer cannot scroll a now invisible page", departingOffset, laterMove.scroll, .01f)
            assertEquals("The pointer path cannot transfer to the incoming page mid-contact",
                targetBefore, onUi { scroll(target) }, .01f)
            departingOffset
        } finally {
            onUi { send(MotionEvent.ACTION_UP, second, after = 350) }
            settle()
        }
        assertSettled(target)
        assertEquals("The departing page still retains its position after UP", hiddenOffset, onUi { scroll(source) }, .01f)
        assertEquals("The incoming page also retains its position after UP", targetBefore, onUi { scroll(target) }, .01f)
    }

    @Test fun rootSwipeAndNextVerticalContactWorkWithSystemAnimationsOff() {
        val original = command("settings get global animator_duration_scale").trim()
        try {
            command("settings put global animator_duration_scale 0")
            assertEquals("0", command("settings get global animator_duration_scale").trim())
            // The test recomposer replaces Android's window recomposer. Give it the same
            // duration scale directly so the frame assertions exercise the zero-scale branch.
            motion.scaleFactor = 0f
            start()
            val trial = Trial(Page.READING, Page.STATISTICS, gap = 0, kind = Stroke.SLOW)
            prepare(trial.from, trial.to)
            val stroke = swipe(trial)
            onUi { send(MotionEvent.ACTION_UP, stroke, after = 350) }
            repeat(4) { rule.mainClock.advanceTimeByFrame() }
            assertSettled(Page.STATISTICS)
            val before = onUi { scroll(Page.STATISTICS) }
            onUi { dragVertically(bounds(Page.STATISTICS.feed).center) }
            settle()
            assertTrue(onUi { scroll(Page.STATISTICS) } > before)
            assertSettled(Page.STATISTICS)

            val fast = Trial(Page.STATISTICS, Page.READING, gap = 0, kind = Stroke.FAST)
            prepare(fast.from, fast.to)
            val fastEnd = swipe(fast)
            onUi { send(MotionEvent.ACTION_UP, fastEnd, after = 8) }
            repeat(4) { rule.mainClock.advanceTimeByFrame() }
            assertSettled(Page.READING)
        } finally {
            motion.scaleFactor = 1f
            if (original == "null") command("settings delete global animator_duration_scale")
            else command("settings put global animator_duration_scale $original")
        }
    }

    @Test fun accessibilityPagingAndIndexActionsStoreTheSelectedPage() {
        start()
        onUi {
            assertFalse(pagerSemantics()[SemanticsActions.PageLeft].action!!.invoke())
            assertTrue(pagerSemantics()[SemanticsActions.PageRight].action!!.invoke())
        }
        settle()
        assertSettled(Page.STATISTICS)

        onUi { assertTrue(pagerSemantics()[SemanticsActions.ScrollToIndex].action!!.invoke(Page.LIBRARY.ordinal)) }
        settle()
        assertSettled(Page.LIBRARY)
        onUi {
            assertFalse(pagerSemantics()[SemanticsActions.PageRight].action!!.invoke())
            assertTrue(pagerSemantics()[SemanticsActions.PageLeft].action!!.invoke())
        }
        settle()
        assertSettled(Page.STATISTICS)
    }

    private fun allGaps(from: Page, to: Page) {
        start()
        val gaps = listOf(0L, 16L, 32L, 50L, 100L, 150L, 250L)
        val failures = gaps.mapIndexedNotNull { index, gap ->
            val trial = Trial(from, to, gap, if (index % 2 == 0) Stroke.FAST else Stroke.SLOW)
            try {
                handoff(trial)
                null
            } catch (failure: AssertionError) {
                Log.e("RootTouchHandoff", "$trial failed", failure)
                failure
            }
        }
        if (failures.isNotEmpty()) {
            val summary = AssertionError("${failures.size}/${gaps.size} handoffs failed from $from to $to")
            failures.forEach(summary::addSuppressed)
            throw summary
        }
    }

    private fun start() {
        activity = rule.activity
        shell = ViewModelProvider(activity)[FixtureShellViewModel::class.java]
        eventTime = SystemClock.uptimeMillis()
        rule.setContent {
            // The compact Statistics overview can fit on a tall emulator. Exercise the
            // app's real route and scrollables in a phone viewport where all can scroll.
            Box {
                Box(Modifier.widthIn(max = 400.dp).fillMaxWidth().height(460.dp)) {
                    JournalApp()
                }
            }
        }
        rule.runOnIdle {
            ViewModelProvider(activity)[ReadingDemoViewModel::class.java]
                .onAction(DemoAction.SelectScenario(DemoScenario.MANY))
        }
        root = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        rule.mainClock.autoAdvance = false
        assertSettled(Page.READING)
    }

    private fun handoff(trial: Trial) {
        prepare(trial.from, trial.expected)
        val end = swipe(trial)
        val releaseAction = if (trial.kind == Stroke.CANCEL) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
        val releaseDelay = if (trial.kind == Stroke.SHORT) 350L else 8L
        val clockAtRelease = rule.mainClock.currentTime
        fun release(): Release = Release(
            gap = unfinished(trial.expected),
            dispatchTime = send(releaseAction, end, releaseDelay),
            eventTime = eventTime,
        )
        fun down(): Contact {
            val target = bounds(trial.expected.viewport)
            val point = bounds(trial.expected.feed).center
            val pager = bounds("root-pager")
            val before = scroll(trial.expected)
            val outgoing = scroll(trial.other)
            val unfinished = pager.width - target.width
            val dispatchTime = send(MotionEvent.ACTION_DOWN, point, trial.gap)
            return Contact(point, before, outgoing, unfinished, target.width > pager.width / 2f, dispatchTime)
        }

        // No test-rule idle, semantics fetch or generic touch injection between contacts.
        // At 0 ms the two events also share one Android UI turn.
        val (released, touched) = if (trial.gap == 0L) {
            onUi { release() to down() }
        } else {
            val released = onUi { release() }
            advance(trial.gap)
            released to onUi { down() }
        }
        val clockGap = rule.mainClock.currentTime - clockAtRelease
        val eventGap = eventTime - released.eventTime
        val dispatchGap = (touched.dispatchTime - released.dispatchTime) / 1_000_000.0
        val label = "$trial event=${eventGap}ms clock=${clockGap}ms wall=${dispatchGap}ms " +
            "remainingOnDown=${touched.unfinished}px remainingOnRelease=${released.gap}px"
        Log.i("RootTouchHandoff", label)

        val first = touched.point + Offset(0f, -firstDragDistance())
        val second = first + Offset(0f, -pixels(14))
        val afterSecond = try {
            assertEquals("$label, model event gap", trial.gap, eventGap)
            assertEquals("$label, Compose animation gap", trial.gap, clockGap)
            assertTrue("$label, the active page must be partly visible at the second DOWN", touched.unfinished > 1f)
            assertTrue("$label, the vertical DOWN must hit the majority-visible page", touched.hitExpectedPage)
            if (trial.gap >= 50) {
                assertTrue("$label, the horizontal settle must already have moved",
                    touched.unfinished < released.gap - 1f)
            }

            val afterFirst = moveAndRead(trial.expected, first)
            val afterSecond = moveAndRead(trial.expected, second)
            assertTrue("$label, first MOVE ignored while held: ${touched.scroll} → ${afterFirst.scroll}",
                afterFirst.scroll > touched.scroll + .001f)
            assertTrue("$label, later MOVE ignored while held: ${afterFirst.scroll} → ${afterSecond.scroll}",
                afterSecond.scroll > afterFirst.scroll + .001f)
            assertTrue("$label, vertical motion must not reverse horizontal settlement",
                afterSecond.unfinished <= afterFirst.unfinished + 1f &&
                    afterFirst.unfinished <= touched.unfinished + 1f)
            if (trial.gap == 0L) {
                assertTrue("$label, first vertical response is sampled before horizontal settlement",
                    afterFirst.unfinished > 1f)
            }
            Log.i("RootTouchHandoff", "$label held MOVE scroll=${touched.scroll}→${afterFirst.scroll}→${afterSecond.scroll}")
            afterSecond
        } finally {
            onUi { send(MotionEvent.ACTION_UP, second, after = 350) }
            settle()
        }

        assertSettled(trial.expected)
        assertTrue("$label, accepted vertical input must survive release",
            onUi { scroll(trial.expected) } >= afterSecond.scroll - .01f)
        assertEquals("$label, the other page must retain its old position",
            touched.outgoingScroll, onUi { scroll(trial.other) }, .01f)
    }

    private fun prepare(from: Page, target: Page) {
        // Setup uses the same taps and reset action, with animations disabled while
        // arranging the fixture. The swipe starts after the original scale is restored.
        val previousScale = motion.scaleFactor
        motion.scaleFactor = 0f
        try {
            navigate(target)
            reset(target)
            navigate(from)
        } finally {
            motion.scaleFactor = previousScale
        }
    }

    private fun reset(page: Page) {
        val changed = onUi {
            val node = findTag(page.feed)
            assertNotNull(node)
            scroll(page) > 0f && node!!.config[SemanticsActions.ScrollBy].action!!.invoke(0f, -pixels(2500))
        }
        if (changed) settle()
        onUi {
            val axis = range(page.feed, SemanticsProperties.VerticalScrollAxisRange)
            assertTrue("$page must have vertical room in the fixture: ${axis.value()} of ${axis.maxValue()}",
                axis.maxValue() - axis.value() >= pixels(38))
        }
    }

    private fun swipe(trial: Trial): Offset {
        val towardsNext = trial.to.ordinal > trial.from.ordinal
        val start = onUi {
            val pager = bounds("root-pager")
            val x = pager.left + pager.width * if (towardsNext) .90f else .10f
            if (trial.from == Page.LIBRARY) librarySwipeStart(x) else Offset(x, pager.center.y)
        }
        val width = onUi { bounds("root-pager").width }
        val fraction = if (trial.kind == Stroke.SHORT || trial.kind == Stroke.CANCEL) .28f else .61f
        val distance = width * fraction * if (towardsNext) -1 else 1
        val stepDuration = if (trial.kind == Stroke.FAST) 12L else 90L
        onUi { send(MotionEvent.ACTION_DOWN, start, after = 16) }
        repeat(8) { step ->
            val point = start + Offset(distance * (step + 1) / 8, 0f)
            onUi { send(MotionEvent.ACTION_MOVE, point, after = stepDuration) }
            // Allow the Compose drag consumer to apply each delta while the finger is
            // held. The measured release-to-DOWN interval starts after the last delta.
            rule.mainClock.advanceTimeByFrame()
        }
        return start + Offset(distance, 0f)
    }

    private fun librarySwipeStart(x: Float): Offset {
        val statuses = findTag("library-statuses")?.boundsInWindow ?: Rect.Zero
        val card = find {
            val tag = it.config.getOrNull(SemanticsProperties.TestTag)
            if (tag?.startsWith("library-book-") == true) {
                val visible = it.boundsInWindow
                x > visible.left && x < visible.right && visible.height > pixels(12)
            } else {
                false
            }
        }
        assertNotNull("A visible library book must be under the swipe's start column", card)
        val area = card!!.boundsInWindow
        val start = Offset(x, area.top + minOf(pixels(20), area.height / 2))
        assertTrue("Swipe start must hit the library book: start=$start, book=$area", start in area)
        assertTrue("Swipe start must be below the horizontal status strip: start=$start, strip=$statuses",
            start.y >= statuses.bottom && start !in statuses)
        Log.i("RootTouchHandoff", "Library swipe DOWN=$start book=$area statusStrip=$statuses")
        return start
    }

    private fun moveAndRead(page: Page, point: Offset): Position {
        onUi { send(MotionEvent.ACTION_MOVE, point, after = 16) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        return onUi { Position(scroll(page), unfinished(page)) }
    }

    private fun dragVertically(start: Offset) {
        val move = start + Offset(0f, -firstDragDistance())
        val end = move + Offset(0f, -pixels(14))
        send(MotionEvent.ACTION_DOWN, start, after = 16)
        send(MotionEvent.ACTION_MOVE, move, after = 300)
        send(MotionEvent.ACTION_MOVE, end, after = 100)
        send(MotionEvent.ACTION_UP, end, after = 350)
    }

    private fun dragStrip(strip: Rect, towardEnd: Boolean) {
        val start = Offset(strip.left + strip.width * if (towardEnd) .88f else .12f, strip.center.y)
        val travel = strip.width * if (towardEnd) -.75f else .75f
        send(MotionEvent.ACTION_DOWN, start, after = 16)
        repeat(8) { step ->
            send(MotionEvent.ACTION_MOVE, start + Offset(travel * (step + 1) / 8, 0f), after = 40)
        }
        send(MotionEvent.ACTION_UP, start + Offset(travel, 0f), after = 350)
    }

    private fun navigate(page: Page) {
        val changed = onUi {
            if (shell.rootPage == page.ordinal && unfinished(page) <= 1f) {
                false
            } else {
                physicalTap(page)
                true
            }
        }
        if (changed) settle()
        assertSettled(page)
    }

    private fun physicalTap(page: Page) {
        val point = tab(page).boundsInWindow.center
        send(MotionEvent.ACTION_DOWN, point, after = 16)
        send(MotionEvent.ACTION_UP, point, after = 32)
    }

    private fun send(action: Int, point: Offset, after: Long): Long {
        eventTime += after
        if (action == MotionEvent.ACTION_DOWN) downTime = eventTime
        val event = MotionEvent.obtain(downTime, eventTime, action, point.x, point.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        val now = SystemClock.elapsedRealtimeNanos()
        try {
            activity.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
        return now
    }

    private fun settle() {
        advance(if (motion.scaleFactor == 0f) 64 else 850)
        rule.waitForIdle()
    }

    private fun advance(ms: Long) = rule.mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)

    private fun assertSettled(page: Page) = onUi {
        assertEquals("Restorable shell page", page.ordinal, shell.rootPage)
        assertTrue("$page must be selected", tab(page).config[SemanticsProperties.Selected])
        assertEquals("$page must fill the viewport", 0f, unfinished(page), 1f)
    }

    private fun assertFractional(page: Page) {
        val value = unfinished(page)
        assertTrue("The root pager must still have a fractional position ($value px)", value > 1f)
    }

    private fun unfinished(page: Page): Float = bounds("root-pager").width - bounds(page.viewport).width

    private fun scroll(page: Page): Float = range(page.feed, SemanticsProperties.VerticalScrollAxisRange).value()

    private fun horizontalScroll(tag: String): Float = range(tag, SemanticsProperties.HorizontalScrollAxisRange).value()

    private fun range(tag: String, property: SemanticsPropertyKey<ScrollAxisRange>) =
        checkNotNull(findTag(tag)?.config?.getOrNull(property)) { "No $property on $tag" }

    private fun bounds(tag: String): Rect = checkNotNull(findTag(tag)) { "No semantics node tagged $tag" }.boundsInWindow

    private fun pagerSemantics() = checkNotNull(findTag("root-pager")).config

    private fun findTag(tag: String): SemanticsNode? = find { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun tab(page: Page): SemanticsNode = checkNotNull(find {
        it.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(page.title) == true
    }) { "No visible navigation tab for $page" }

    private fun find(node: SemanticsNode = root, predicate: (SemanticsNode) -> Boolean): SemanticsNode? =
        if (predicate(node)) node else node.children.firstNotNullOfOrNull { find(it, predicate) }

    private fun firstDragDistance(): Float = ViewConfiguration.get(activity).scaledTouchSlop + pixels(18)

    private fun pixels(value: Int): Float = with(rule.density) { value.dp.toPx() }

    private fun <T> onUi(action: () -> T): T = rule.runOnUiThread(action)

    private fun command(shellCommand: String): String = InstrumentationRegistry.getInstrumentation()
        .uiAutomation.executeShellCommand(shellCommand).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it) }
        .bufferedReader().use { it.readText() }

    private enum class Page(val title: String, val feed: String, val viewport: String = feed) {
        READING("Читаю сейчас", "reading-feed"),
        STATISTICS("Статистика", "statistics-feed"),
        LIBRARY("Библиотека", "library-scroll", "library-screen"),
    }

    private enum class Stroke { FAST, SLOW, SHORT, CANCEL }

    private data class Trial(val from: Page, val to: Page, val gap: Long, val kind: Stroke) {
        val expected = if (kind == Stroke.SHORT || kind == Stroke.CANCEL) from else to
        val other = if (expected == to) from else to
    }

    private data class Release(val gap: Float, val dispatchTime: Long, val eventTime: Long)

    private data class Contact(
        val point: Offset,
        val scroll: Float,
        val outgoingScroll: Float,
        val unfinished: Float,
        val hitExpectedPage: Boolean,
        val dispatchTime: Long,
    )

    private data class Position(val scroll: Float, val unfinished: Float)

    private class TestMotion : MotionDurationScale {
        @Volatile override var scaleFactor: Float = 1f
    }
}
