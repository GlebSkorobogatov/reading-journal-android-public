package ru.gleb.readingjournal.ui.book

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One direction per contact. Leave the down and all pre-slop events available to buttons. */
internal fun Modifier.bookSwipe(page: BookPageScroll, vertical: BookScrollCoordinator? = null) =
    pointerInput(page, vertical) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse) return@awaitEachGesture
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, down.position)
            var axis: Orientation? = null
            var total = Offset.Zero
            var speed = 0f
            page.press()
            vertical?.pointerChanged(true)
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        ?: break
                    if (!change.pressed) {
                        if (axis != null && !change.isConsumed) {
                            velocity.addPosition(change.uptimeMillis, change.position)
                            val limit = viewConfiguration.maximumFlingVelocity
                            val release = velocity.calculateVelocity(Velocity(limit, limit))
                            speed = if (axis == Orientation.Horizontal) release.x else release.y
                        }
                        if (axis == Orientation.Horizontal) awaitPointerEvent(PointerEventPass.Final)
                        break
                    }
                    if (change.isConsumed) break
                    var delta = change.positionChangeIgnoreConsumed()
                    if (delta == Offset.Zero) continue
                    velocity.addPosition(change.uptimeMillis, change.position)
                    if (axis == null) {
                        total += delta
                        val slop = viewConfiguration.touchSlop
                        val horizontal = abs(total.x) > abs(total.y)
                        val major = if (horizontal) total.x else total.y
                        if (abs(major) <= slop) continue
                        axis = if (horizontal) Orientation.Horizontal else Orientation.Vertical
                        val excess = major - sign(major) * slop
                        if (horizontal) {
                            page.beginDrag()
                            delta = Offset(excess, 0f)
                        } else {
                            if (vertical != null) {
                                vertical.beginDragOn(page.beginVerticalDrag(down.position))
                            }
                            delta = Offset(0f, excess)
                        }
                    }
                    if (axis == Orientation.Vertical && vertical != null) {
                        change.consume()
                        vertical.drag(delta.y)
                    } else if (axis == Orientation.Horizontal) {
                        // Descendant horizontal scrollables see Main before this parent. Their
                        // nested-scroll remainder is routed by BookPageScroll below.
                        val main = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id }
                        if (main != null && !main.isConsumed) {
                            main.consume()
                            page.drag(delta.x)
                        }
                    }
                }
            } finally {
                if (axis == Orientation.Horizontal) page.endDrag(speed) else page.release()
                vertical?.pointerChanged(false)
                if (axis == Orientation.Vertical) vertical?.endDrag(speed)
            }
        }
    }

/** Wheel and trackpad input stay separate from the direct-touch recognizer. */
internal fun Modifier.bookScrollDevices(page: BookPageScroll, vertical: BookScrollCoordinator, wheel: Offset) =
    pointerInput(page, vertical, wheel) {
        awaitPointerEventScope {
            var panAxis: Orientation? = null
            var panDistance = 0f
            var paged = false
            fun finishPan() {
                if (panAxis == Orientation.Vertical) vertical.endDrag(0f)
                panAxis = null
            }
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.type == PointerEventType.PanStart) {
                    panAxis = null
                    panDistance = 0f
                    paged = false
                }
                if (page.pointerHeld) {
                    if (event.type == PointerEventType.PanEnd) panAxis = null
                    continue
                }
                val change = event.changes.firstOrNull { !it.isConsumed }
                if (change == null) {
                    if (event.type == PointerEventType.PanEnd) finishPan()
                    continue
                }
                when (event.type) {
                    PointerEventType.Scroll -> {
                        val delta = Offset(-change.scrollDelta.x * wheel.x, -change.scrollDelta.y * wheel.y)
                        val handled = if (abs(delta.x) > abs(delta.y)) page.pageFromPhysicalDelta(delta.x)
                            else vertical.scrollFromDevice(delta.y)
                        if (handled) change.consume()
                    }
                    PointerEventType.PanStart, PointerEventType.PanMove, PointerEventType.PanEnd -> {
                        val delta = -change.historical.fold(change.panOffset) { total, sample -> total + sample.panOffset }
                        val moved = delta.x != 0f || delta.y != 0f
                        if (panAxis == null && moved) {
                            panAxis = if (abs(delta.x) > abs(delta.y)) Orientation.Horizontal else Orientation.Vertical
                        }
                        if (panAxis == Orientation.Vertical && moved) {
                            if (vertical.scrollFromDevice(delta.y)) change.consume()
                        } else if (panAxis == Orientation.Horizontal) {
                            panDistance += delta.x
                            if (!paged && abs(panDistance) > viewConfiguration.touchSlop) {
                                paged = page.pageFromPhysicalDelta(panDistance)
                            }
                            if (paged) change.consume()
                        }
                        if (event.type == PointerEventType.PanEnd) finishPan()
                    }
                }
            }
        }
    }

@Composable
internal fun rememberBookPageScroll(pager: PagerState, selection: AnimationSpec<Float>): BookPageScroll {
    val reverse = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Horizontal, false)
    // Same minimum fling speed as the standard Compose pager.
    val flingSpeed = with(LocalDensity.current) { 400.dp.toPx() }
    val scope = rememberCoroutineScope()
    return remember(pager, selection, reverse, flingSpeed, scope) {
        BookPageScroll(pager, selection, if (reverse) -1f else 1f, flingSpeed, scope)
    }
}

internal class BookPageScroll(
    private val pager: PagerState,
    private val selection: AnimationSpec<Float>,
    private val direction: Float,
    private val flingSpeed: Float,
    private val scope: CoroutineScope,
) : NestedScrollConnection {
    val active: Boolean get() = pressed || releaseVelocity != null || animationTarget != null
    private var running: Job? = null
    private var generation = 0
    private var pressed by mutableStateOf(false)
    private var dragging = false
    private var moved = false
    private var startPage = 0
    private var releaseVelocity by mutableStateOf<Float?>(null)
    private var animationTarget by mutableStateOf<Int?>(null)
    private var pausedPage: Int? = null
    var headerHeight = Int.MAX_VALUE
    val pointerHeld: Boolean get() = pressed

    fun press() {
        pressed = true
        // Preserve the requested destination even before PagerState publishes targetPage.
        pausedPage = releaseVelocity?.let(::releaseTarget) ?: animationTarget
        cancelAnimation()
        dragging = false
    }

    fun release() {
        pressed = false
        val resume = pausedPage
        if (resume != null) select(resume)
    }

    fun beginDrag() {
        dragging = true
        pausedPage = null
        moved = pager.currentPageOffsetFraction != 0f
        startPage = pager.currentPage
    }

    fun beginVerticalDrag(down: Offset): Int {
        val layout = pager.layoutInfo
        val fromStart = if (direction < 0f) down.x else layout.viewportSize.width - down.x
        val underPointer = if (down.y >= headerHeight) layout.visiblePagesInfo.firstOrNull {
            fromStart >= it.offset && fromStart < it.offset + layout.pageSize
        }?.index else null
        val tab = underPointer ?: pager.currentPage
        // The pager was held at the second down. Align the page hit by that contact
        // while its list and chrome start receiving vertical deltas independently.
        pausedPage = null
        if (tab != pager.currentPage || pager.currentPageOffsetFraction != 0f) animate(tab)
        return tab
    }

    fun drag(delta: Float): Float {
        val applied = pager.dispatchRawDelta(delta * direction)
        moved = moved || applied != 0f
        return applied * direction
    }

    fun endDrag(velocity: Float) {
        pressed = false
        // The child's scroll coroutine can deliver its last nested delta after Final.
        // Defer reading the offset, but keep the release available to the next down.
        animate(tab = null, velocity = velocity)
    }

    private fun releaseTarget(velocity: Float): Int? {
        if (!moved) return null
        val layoutVelocity = velocity * direction
        val position = pager.currentPage + pager.currentPageOffsetFraction
        val target = when {
            layoutVelocity >= flingSpeed -> ceil(position).toInt()
            layoutVelocity <= -flingSpeed -> floor(position).toInt()
            else -> pager.currentPage
        }.coerceIn(startPage - 1, startPage + 1)
        return target.coerceIn(0, pager.pageCount - 1)
    }

    fun select(page: Int): Boolean {
        if (page !in 0 until pager.pageCount) return false
        pausedPage = null
        dragging = false
        animate(page)
        return true
    }

    fun pageBy(delta: Int): Boolean = select((animationTarget ?: pausedPage ?: pager.targetPage) + delta)

    fun pageFromPhysicalDelta(delta: Float): Boolean = pageBy((delta * direction).sign.toInt())

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        // A child catching its own fling can start before touch slop. Wait for the
        // book's axis decision before allowing that contact to move the child.
        return if (pressed && !dragging && source == NestedScrollSource.UserInput) Offset(available.x, 0f)
            else Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!dragging || source != NestedScrollSource.UserInput || available.x == 0f) return Offset.Zero
        return Offset(drag(available.x), 0f)
    }

    private fun cancelAnimation() {
        generation++
        running?.cancel()
        running = null
        releaseVelocity = null
        animationTarget = null
    }

    private fun animate(tab: Int?, velocity: Float? = null) {
        cancelAnimation()
        val ticket = generation
        animationTarget = tab
        releaseVelocity = velocity
        val start = if (velocity == null) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT
        running = scope.launch(start = start) {
            try {
                val destination = if (velocity != null) {
                    val target = releaseTarget(velocity)
                    dragging = false
                    animationTarget = target
                    releaseVelocity = null
                    target
                } else tab
                if (destination != null) pager.animateScrollToPage(destination, animationSpec = selection)
            } finally {
                if (ticket == generation) animationTarget = null
            }
        }
    }
}
