package ru.gleb.readingjournal

import android.graphics.Point
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import java.util.concurrent.ConcurrentLinkedQueue

/** The Compose test injector dispatches directly to its root View, bypassing Window.Callback. */
internal class ReviewTapTrace(private val route: String, private val observesMotionEvents: Boolean = false) {
    private class Tap(val starTag: String, val expectedPoints: Int) {
        val lines = ConcurrentLinkedQueue<String>()
    }

    @Volatile private var activeTap: Tap? = null

    @Composable
    fun ObserveFixture(content: @Composable () -> Unit) {
        val view = LocalView.current
        // Observe the initial pass without consuming events or intercepting out-of-bounds children.
        Box(Modifier.pointerInput(view) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial).motionEvent
                    val tap = activeTap
                    if (tap != null && event != null) recordEvent(tap, view, event)
                }
            }
        }, propagateMinConstraints = true) {
            content()
        }
    }

    fun rate(
        decor: View,
        target: SemanticsNodeInteraction,
        rating: SemanticsNodeInteraction,
        star: Int,
        fraction: Float,
        points: Int,
    ) {
        val tap = Tap("note-star-$star", points)
        try {
            target.performScrollTo().performTouchInput {
                val local = Offset(width * fraction, height * .5f)
                tap.lines.add("requested ${stamp()} visibleSize=${width}x$height targetLocal=$local")
                activeTap = tap
                // No Compose idling, keyboard wait, or time advance beyond the original click.
                if (!decor.post {
                        tap.lines.add(diagnostic("queued_snapshot") {
                            snapshot(decor.findComposeRoot(), decor, tap.starTag, local)
                        })
                    }) {
                    tap.lines.add("queued_snapshot_unavailable ${stamp()}")
                }
                click(local)
            }
            rating.assertTextEquals("$points из 10")
            tap.lines.add("rating_assertion=passed ${stamp()}")
        } finally {
            activeTap = null
            val eventSource = if (observesMotionEvents) "fixture_initial_pass" else "unobserved_main_activity"
            tap.lines.forEach { line ->
                Log.i("HalfStarTrace", "route=$route star=${tap.starTag} expected=${tap.expectedPoints} observer=$eventSource $line")
            }
        }
    }

    private fun recordEvent(tap: Tap, view: View, event: MotionEvent) {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> "ACTION_DOWN"
            MotionEvent.ACTION_UP -> "ACTION_UP"
            MotionEvent.ACTION_CANCEL -> "ACTION_CANCEL"
            else -> return
        }
        val coords = "view(${event.x},${event.y}) rawScreen(${event.rawX},${event.rawY})"
        tap.lines.add(
            "observed action=$action eventUptimeMs=${event.eventTime} downUptimeMs=${event.downTime} " +
                "$coords " + diagnostic("event_snapshot") {
                    snapshot(view as? ViewRootForTest, view.rootView, tap.starTag)
                },
        )
    }

    private fun snapshot(root: ViewRootForTest?, decor: View, starTag: String, local: Offset? = null): String {
        val star = root?.semanticsOwner?.unmergedRootSemanticsNode?.findTag(starTag)
        val clipped = star?.boundsInRoot
        val full = star?.let { Rect(it.positionInRoot, it.size.toSize()) }
        val origin = root?.view?.screenOrigin()
        val requestedRoot = if (clipped != null && local != null) clipped.topLeft + local else null
        val requestedScreen = if (origin != null && requestedRoot != null) {
            Offset(origin.x + requestedRoot.x, origin.y + requestedRoot.y)
        } else null
        val window = decor.screenOrigin().let { start ->
            android.graphics.Rect(start.x, start.y, start.x + decor.width, start.y + decor.height)
        }
        val visibleWindow = android.graphics.Rect().also(decor::getWindowVisibleDisplayFrame)
        val insets = decor.rootWindowInsets
        val ime = insets?.getInsets(WindowInsets.Type.ime())
        val imeTop = ime?.bottom?.takeIf { it > 0 }?.let { window.bottom - it }
        return "starFullRoot=$full starClippedRoot=$clipped starClippedWindow=${star?.boundsInWindow} " +
            "composeOriginScreen=$origin windowScreen=$window visibleWindowScreen=$visibleWindow " +
            "windowFocused=${decor.hasWindowFocus()} imeVisible=${insets?.isVisible(WindowInsets.Type.ime())} " +
            "imeInsets=$ime imeTopScreenFromBottomInset=$imeTop " +
            "computedRoot=$requestedRoot computedScreen=$requestedScreen"
    }

    private fun diagnostic(phase: String, capture: () -> String): String {
        val time = stamp()
        return runCatching { "$phase $time ${capture()}" }
            .getOrElse { "$phase $time snapshot_error=${it.javaClass.simpleName}" }
    }

    private fun stamp() = "sampleUptimeMs=${SystemClock.uptimeMillis()} epochMs=${System.currentTimeMillis()}"

    private fun View.screenOrigin(): Point {
        val location = IntArray(2)
        getLocationOnScreen(location)
        return Point(location[0], location[1])
    }

    private fun View.findComposeRoot(): ViewRootForTest? {
        if (this is ViewRootForTest) return this
        if (this !is ViewGroup) return null
        return (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findComposeRoot() }
    }

    private fun SemanticsNode.findTag(tag: String): SemanticsNode? {
        if (config.getOrNull(SemanticsProperties.TestTag) == tag) return this
        return children.firstNotNullOfOrNull { it.findTag(tag) }
    }
}
