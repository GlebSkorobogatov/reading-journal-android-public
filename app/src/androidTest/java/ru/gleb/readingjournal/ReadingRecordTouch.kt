package ru.gleb.readingjournal

import android.graphics.Rect as AndroidRect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

internal fun AndroidComposeTestRule<*, *>.tapSaveWithOpenKeyboard(formTag: String) {
    val host = activity
    val form = onNodeWithTag(formTag)
    val save = onNodeWithTag("save-reading-record")
    val ime = WindowInsetsCompat.Type.ime()

    fun readViewport(): EditorViewport? {
        val formNode = form.fetchSemanticsNode()
        val saveNode = save.fetchSemanticsNode()
        return runOnUiThread {
            val decor = host.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            val imeBottom = insets?.getInsets(ime)?.bottom ?: 0
            if (insets?.isVisible(ime) != true || imeBottom <= 0 ||
                !decor.hasWindowFocus() || decor.isLayoutRequested) return@runOnUiThread null
            val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame)
            val aboveIme = minOf(frame.bottom, host.windowManager.currentWindowMetrics.bounds.bottom - imeBottom)
            val visibleFrame = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), aboveIme.toFloat())
            val viewport = formNode.clippedScreenBounds().intersect(visibleFrame)
            val button = Rect(saveNode.positionOnScreen, saveNode.size.toSize())
            val visibleButton = saveNode.clippedScreenBounds().intersect(viewport)
            val clickable = SemanticsProperties.Disabled !in saveNode.config && SemanticsActions.OnClick in saveNode.config
            EditorViewport(imeBottom, viewport, button, visibleButton, clickable)
        }
    }

    fun awaitSettledViewport(): EditorViewport {
        var last: EditorViewport? = null
        var stableSince = SystemClock.uptimeMillis()
        waitUntil("Focused form viewport stable with the IME visible", 15_000) {
            val current = readViewport()
            val now = SystemClock.uptimeMillis()
            if (current != last) {
                last = current
                stableSince = now
            }
            current != null && !current.viewport.isEmpty && now - stableSince >= 350
        }
        return checkNotNull(last)
    }

    var state = awaitSettledViewport()
    var swipes = 0
    while (!state.buttonVisible && swipes < 6) {
        val area = state.viewport
        val x = area.center.x.roundToInt()
        val startY = (area.top + area.height * .85f).roundToInt()
        val endY = (area.top + area.height * .2f).roundToInt()
        assertTrue("Both swipe points must be inside the visible form",
            area.contains(Offset(x.toFloat(), startY.toFloat())) && area.contains(Offset(x.toFloat(), endY.toFloat())))
        touchscreen("swipe $x $startY $x $endY 400")
        swipes++
        state = awaitSettledViewport()
    }

    assertEquals("Save geometry and IME must stay stable immediately before the tap", state, readViewport())
    assertTrue("Save must be fully visible with the IME open after $swipes swipe(s): $state", state.buttonVisible)
    val x = state.button.center.x.roundToInt()
    val y = state.button.center.y.roundToInt()
    assertTrue("Rounded tap position must be inside the visible button",
        state.visibleButton.contains(Offset(x.toFloat(), y.toFloat())))
    touchscreen("tap $x $y")
}

internal fun touchscreen(gesture: String) {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val output = ParcelFileDescriptor.AutoCloseInputStream(
        automation.executeShellCommand("input touchscreen $gesture"),
    ).bufferedReader().use { it.readText().trim() }
    assertEquals("Android touchscreen input: $gesture", "", output)
}

internal fun SemanticsNode.clippedScreenBounds(): Rect =
    boundsInWindow.translate(positionOnScreen - positionInWindow)

private data class EditorViewport(
    val imeBottom: Int,
    val viewport: Rect,
    val button: Rect,
    val visibleButton: Rect,
    val clickable: Boolean,
) {
    val buttonVisible: Boolean get() = clickable && !button.isEmpty && visibleButton == button
}
