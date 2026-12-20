package ru.gleb.readingjournal

import android.graphics.Bitmap
import android.graphics.Insets
import android.graphics.Rect as AndroidRect
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.toSize
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import ru.gleb.readingjournal.testing.FixtureActivity

/** Observes system-dispatched touchscreen input in the test activity's window. */
internal class FirstStarTouchTrace(private val rule: AndroidComposeTestRule<*, FixtureActivity>) {
    private val activity = rule.activity
    private val decor = activity.window.decorView
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private var activeTap: Tap? = null // Accessed on the UI thread.
    private var openKeyboard: Keyboard? = null
    private var keyboardChange: String? = null

    fun compare() {
        val original = rule.runOnUiThread { checkNotNull(activity.window.callback) }
        val listener = ViewTreeObserver.OnPreDrawListener {
            checkSession(keyboard())
            true
        }
        rule.runOnUiThread {
            activity.window.callback = object : Window.Callback by original {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    val tap = activeTap
                    if (tap == null || tap.downTime != event.downTime) {
                        return original.dispatchTouchEvent(event)
                    }
                    val point = Offset(event.rawX, event.rawY)
                    val geometry = snapshot()
                    val handled = original.dispatchTouchEvent(event)
                    tap.events += Received(event.actionMasked, point, geometry, handled)
                    log("expected=${tap.points} window_event=${MotionEvent.actionToString(event.action)} " +
                        "eventMs=${event.eventTime} downMs=${event.downTime} screen=$point " +
                        "location=${geometry?.location(point, tap.fraction)} handled=$handled geometry=$geometry")
                    return handled
                }

                override fun onWindowFocusChanged(hasFocus: Boolean) {
                    if (!hasFocus && openKeyboard != null) recordKeyboardChange("window lost focus")
                    original.onWindowFocusChanged(hasFocus)
                }
            }
            decor.viewTreeObserver.addOnPreDrawListener(listener)
            val initial = snapshot()
            log("after_text_input geometry=$initial legacyLeft=${initial?.legacyPoint(.25f)} " +
                "legacyRight=${initial?.legacyPoint(.75f)}")
        }
        try {
            var geometry = awaitStableGeometry()
            repeat(4) {
                if (!geometry.exposesBothHalves) {
                    val area = geometry.viewport
                    val x = area.center.x.roundToInt()
                    val startY = (area.top + .85f * area.height).roundToInt()
                    val endY = (area.top + .2f * area.height).roundToInt()
                    assertTrue("Swipe must stay in the visible editor: $geometry",
                        listOf(startY, endY).all { area.contains(Offset(x.toFloat(), it.toFloat())) })
                    log("user_swipe=($x,$startY)-($x,$endY) geometry=$geometry")
                    touchscreen("swipe $x $startY $x $endY 400")
                    geometry = awaitStableGeometry()
                }
            }
            log("comparison_start geometry=$geometry")
            assertTrue("Both halves must be visible above the IME: $geometry", geometry.exposesBothHalves)
            rule.runOnUiThread { openKeyboard = geometry.keyboard }
            val failures = listOf(.25f to 1, .75f to 2).mapNotNull { (fraction, points) ->
                try {
                    probe(fraction, points)
                    null
                } catch (failure: AssertionError) {
                    log("expected=$points failure=${failure.message}")
                    failure
                }
            }
            if (failures.isNotEmpty()) {
                throw AssertionError(failures.joinToString("\n") { it.message.orEmpty() }).also { failure ->
                    failures.forEach(failure::addSuppressed)
                }
            }
        } finally {
            rule.runOnUiThread {
                decor.viewTreeObserver.removeOnPreDrawListener(listener)
                activity.window.callback = original
            }
        }
    }

    private fun probe(fraction: Float, points: Int) {
        val before = awaitStableGeometry()
        val point = before.point(fraction)
        val legacy = before.legacyPoint(fraction)
        log("expected=$points pre_tap geometry=$before legacy=$legacy " +
            "legacyLocation=${before.location(legacy, fraction)} requested=$point")
        frame("$points-before")
        assertTrue("Expected $points: the intended half must be visible at $point", before.hits(point, fraction))
        val tap = rule.runOnUiThread {
            assertEquals("Expected $points: geometry changed after the pre-tap frame", before, snapshot())
            assertEquals("Expected $points: IME/focus changed before the tap", null, keyboardChange)
            Tap(fraction, points, SystemClock.uptimeMillis()).also { activeTap = it }
        }
        val accepted: List<Boolean>
        val events: List<Received>
        try {
            accepted = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).map { action ->
                inject(tap.downTime, action, point)
            }
        } finally {
            events = rule.runOnUiThread {
                activeTap = null
                tap.events.toList()
            }
        }
        rule.waitForIdle()
        val after = rule.runOnUiThread { snapshot() }
        log("expected=$points injectionAccepted=$accepted observed=${events.size} result=${after?.rating} geometry=$after")
        frame("$points-after")
        assertTrue("Expected $points: Android input injection failed: $accepted", accepted.all { it })
        assertEquals("Expected $points: activity window must receive ACTION_DOWN and ACTION_UP",
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), events.map { it.action })
        assertTrue("Expected $points: a window event missed the intended visible half or was unhandled",
            events.all { (it.point - point).getDistance() <= 1f && it.handled &&
                it.geometry?.hits(it.point, fraction) == true })
        assertTrue("Expected $points: the keyboard/focus changed at delivery",
            events.all { it.geometry?.keyboard == before.keyboard })
        val continuity = rule.runOnUiThread { keyboardChange }
        assertEquals("Expected $points: IME/focus changed during comparison", null, continuity)
        assertEquals("Expected $points: IME/focus changed after the tap", before.keyboard, after?.keyboard)
        rule.onNodeWithTag("note-rating-value").assertTextEquals("$points из 10")
    }

    private fun awaitStableGeometry(): Geometry {
        var previous: Geometry? = null
        var stable: Geometry? = null
        var changedAt = SystemClock.uptimeMillis()
        rule.waitUntil("Review editor focused with stable window geometry and visible IME", 15_000) {
            val current = rule.runOnUiThread {
                assertEquals("IME/focus changed during comparison", null, keyboardChange)
                snapshot()
            }
            val now = SystemClock.uptimeMillis()
            if (current != previous) {
                log("waiting_for_stable_geometry previous=$previous current=$current")
                previous = current
                changedAt = now
            }
            stable = current?.takeIf { it.keyboard.isOpen && !it.layoutPending && !it.viewport.isEmpty }
            stable != null && now - changedAt >= 350
        }
        return checkNotNull(stable)
    }

    private fun snapshot(): Geometry? {
        val root = decor.findComposeRoot()?.semanticsOwner?.unmergedRootSemanticsNode ?: return null
        val form = root.findTag("note-editor") ?: return null
        val star = form.findTag("note-star-1") ?: return null
        val window = activity.windowManager.currentWindowMetrics.bounds.asComposeRect()
        val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame).asComposeRect()
        val keyboard = keyboard(form)
        val imeSafe = Rect(
            window.left + keyboard.insets.left, window.top + keyboard.insets.top,
            window.right - keyboard.insets.right, window.bottom - keyboard.insets.bottom,
        )
        val rating = form.findTag("note-rating-value")?.config?.getOrNull(SemanticsProperties.Text)
            ?.joinToString { it.text }
        return Geometry(window, frame, imeSafe, keyboard, decor.isLayoutRequested,
            form.clippedScreenBounds().intersect(frame).intersect(imeSafe),
            Rect(star.positionOnScreen, star.size.toSize()), star.clippedScreenBounds(), rating)
    }

    private fun keyboard(form: SemanticsNode? = decor.findComposeRoot()
        ?.semanticsOwner?.unmergedRootSemanticsNode?.findTag("note-editor")): Keyboard {
        val insets = decor.rootWindowInsets
        val ime = WindowInsets.Type.ime()
        return Keyboard(decor.hasWindowFocus(), form?.findTag("note-editor-text")?.hasFocus() == true,
            insets?.isVisible(ime) == true, insets?.getInsets(ime) ?: Insets.NONE)
    }

    private fun checkSession(current: Keyboard) {
        val opened = openKeyboard ?: return
        if (opened != current) recordKeyboardChange("from $opened to $current")
    }

    private fun recordKeyboardChange(message: String) {
        if (keyboardChange == null) {
            keyboardChange = message
            log("ime_or_focus_changed=$message")
        }
    }

    private fun frame(name: String) {
        val file = File(activity.filesDir, "screenshots/first-star-$name.png")
        file.parentFile?.mkdirs()
        val bitmap = automation.takeScreenshot()
        assertTrue("Missing display screenshot $name", bitmap != null)
        checkNotNull(bitmap)
        try {
            file.outputStream().use { assertTrue("Could not save frame $name", bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            log("frame=${file.name} pixels=${bitmap.width}x${bitmap.height}")
        } finally {
            bitmap.recycle()
        }
    }

    private fun inject(downTime: Long, action: Int, point: Offset): Boolean {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
        return try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            automation.injectInputEvent(event, true)
        } finally {
            event.recycle()
        }
    }

    private data class Keyboard(
        val windowFocused: Boolean,
        val editorFocused: Boolean,
        val imeVisible: Boolean,
        val insets: Insets,
    ) {
        val isOpen get() = windowFocused && editorFocused && imeVisible && insets.bottom > 0
    }

    private data class Geometry(
        val window: Rect,
        val visibleDisplayFrame: Rect,
        val imeSafeWindow: Rect,
        val keyboard: Keyboard,
        val layoutPending: Boolean,
        val viewport: Rect,
        val fullStar: Rect,
        val clippedStar: Rect,
        val rating: String?,
    ) {
        val visibleStar = fullStar.intersect(clippedStar).intersect(viewport)
        val exposesBothHalves get() = hits(point(.25f), .25f) && hits(point(.75f), .75f)

        fun point(fraction: Float) = Offset(fullStar.left + fraction * fullStar.width, visibleStar.center.y)
        fun legacyPoint(fraction: Float) = Offset(clippedStar.left + fraction * clippedStar.width, clippedStar.center.y)
        fun hits(point: Offset, fraction: Float) = location(point, fraction) == "intended_half"
        fun location(point: Offset, fraction: Float) = when {
            !fullStar.contains(point) -> "outside_current_star"
            !visibleStar.contains(point) -> "clipped_or_covered"
            point.x == fullStar.center.x || (point.x < fullStar.center.x) != (fraction < .5f) -> "wrong_half"
            else -> "intended_half"
        }

        override fun toString() = "window=$window displayFrame=$visibleDisplayFrame imeSafe=$imeSafeWindow " +
            "keyboard=$keyboard layoutPending=$layoutPending viewport=$viewport fullStar=$fullStar " +
            "clippedStar=$clippedStar visibleStar=$visibleStar rating=$rating"
    }

    private class Tap(val fraction: Float, val points: Int, val downTime: Long) {
        val events = mutableListOf<Received>()
    }

    private data class Received(val action: Int, val point: Offset, val geometry: Geometry?, val handled: Boolean)

    private fun AndroidRect.asComposeRect() = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    private fun View.findComposeRoot(): ViewRootForTest? {
        if (this is ViewRootForTest) return this
        if (this !is ViewGroup) return null
        return (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findComposeRoot() }
    }

    private fun SemanticsNode.findTag(tag: String): SemanticsNode? {
        if (config.getOrNull(SemanticsProperties.TestTag) == tag) return this
        return children.firstNotNullOfOrNull { it.findTag(tag) }
    }

    private fun SemanticsNode.hasFocus(): Boolean =
        config.getOrNull(SemanticsProperties.Focused) == true || children.any { it.hasFocus() }

    private fun log(message: String) {
        Log.i("HalfStarTrace", "uptimeMs=${SystemClock.uptimeMillis()} $message")
    }
}
