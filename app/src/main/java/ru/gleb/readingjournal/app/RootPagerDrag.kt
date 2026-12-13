package ru.gleb.readingjournal.app

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.DragScope
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun Modifier.rootPagerDrag(
    pager: PagerState,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onDragStarted: () -> Unit,
    onDragStopped: suspend (Float) -> Unit,
): Modifier {
    val dragState = remember(pager) { RootPagerDragState(pager) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun selectPage(index: Int): Boolean {
        if (index !in 0 until pager.pageCount) return false
        onSelect(index)
        return true
    }

    // Scrollable's immediate-drag path claims DOWN in Initial while a fling is active.
    // This draggable participates after horizontal slop, including between pages.
    return draggable(
        state = dragState,
        orientation = Orientation.Horizontal,
        enabled = enabled,
        reverseDirection = !rtl,
        startDragImmediately = false,
        onDragStarted = { onDragStarted() },
        onDragStopped = { onDragStopped(it) },
    ).semantics {
        if (enabled) {
            val right = if (rtl) -1 else 1
            pageLeft { selectPage(pager.currentPage - right) }
            pageRight { selectPage(pager.currentPage + right) }
            scrollBy { x, _ -> x != 0f && selectPage(pager.currentPage + if (x > 0) 1 else -1) }
            scrollToIndex(action = ::selectPage)
        }
    }
}

private class RootPagerDragState(private val pager: PagerState) : DraggableState {
    override suspend fun drag(dragPriority: MutatePriority, block: suspend DragScope.() -> Unit) {
        pager.scroll(dragPriority) {
            val scroll = this
            block(object : DragScope {
                override fun dragBy(pixels: Float) {
                    scroll.scrollBy(pixels)
                }
            })
        }
    }

    override fun dispatchRawDelta(delta: Float) {
        pager.dispatchRawDelta(delta)
    }
}

internal suspend fun PagerState.settleRootDrag(fling: TargetedFlingBehavior, velocity: Float) {
    scroll {
        val scroll = this
        with(fling) {
            scroll.performFling(velocity) { remaining ->
                val stride = layoutInfo.pageSize + layoutInfo.pageSpacing
                if (stride > 0) {
                    val displacement = (remaining / stride + currentPageOffsetFraction).roundToInt()
                    scroll.updateTargetPage(currentPage + displacement)
                }
            }
        }
        // Match Pager's rounding correction at the end of its native fling.
        val offset = currentPageOffsetFraction
        if (offset != 0f && abs(offset) < 0.001f) updateCurrentPage(currentPage)
    }
}

@Composable
internal fun Modifier.keepRootScrollOnVisiblePage(pager: PagerState, page: Int): Modifier =
    nestedScroll(remember(pager, page) {
        object : NestedScrollConnection {
            // A contact can start on the departing page's visible strip. Android keeps its hit
            // path while the finger stays down, even when Pager moves that page out of view.
            private fun isOutsideViewport() = pager.layoutInfo.visiblePagesInfo.none { it.index == page }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y != 0f && isOutsideViewport()) Offset(0f, available.y) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity =
                if (available.y != 0f && isOutsideViewport()) Velocity(0f, available.y) else Velocity.Zero
        }
    })
