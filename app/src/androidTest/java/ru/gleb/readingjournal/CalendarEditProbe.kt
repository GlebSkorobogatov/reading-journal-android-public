package ru.gleb.readingjournal

import android.app.Activity
import android.graphics.Rect as AndroidRect
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
internal class CalendarEditProbe(private val scenario: String, scenarioTags: Set<String>) {
    private val tags = scenarioTags + setOf(
        "page-ActivityCalendar", "details-heading", "details-pages",
        "reading-record-first", "reading-record-last", "reading-record-date", "save-reading-record",
    )
    private val feedback = setOf(
        "Запись недоступна. Вернитесь к циклу чтения.",
        "Записи изменились. Откройте форму заново и проверьте данные.",
        "Запись не добавлена. Проверьте уже подтверждённые страницы на карте.",
    )

    fun observe(savedState: () -> String, action: () -> Unit) {
        try {
            action()
        } catch (failure: Throwable) {
            outcome("FAIL", savedState, "type=${failure.javaClass.simpleName}")
            throw failure
        }
        outcome("PASS", savedState)
    }

    fun tapReturned() {
        log("tap-returned", "performClick returned")
        uiAfterAction("after-tap")
    }

    fun tapSaveWithOpenKeyboard(rule: ComposeTestRule, activity: Activity, formTag: String) {
        val form = rule.onNodeWithTag(formTag)
        val save = rule.onNodeWithTag("save-reading-record")
        val ime = WindowInsetsCompat.Type.ime()

        fun readViewport(): EditorViewport? {
            val formNode = form.fetchSemanticsNode()
            val saveNode = save.fetchSemanticsNode()
            return rule.runOnUiThread {
                val decor = activity.window.decorView
                val insets = ViewCompat.getRootWindowInsets(decor)
                val imeBottom = insets?.getInsets(ime)?.bottom ?: 0
                if (insets?.isVisible(ime) != true || imeBottom <= 0 ||
                    !decor.hasWindowFocus() || decor.isLayoutRequested) return@runOnUiThread null
                val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame)
                val aboveIme = minOf(frame.bottom, activity.windowManager.currentWindowMetrics.bounds.bottom - imeBottom)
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
            rule.waitUntil("Focused form viewport stable with the IME visible", 15_000) {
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
        log("ime-settled", "$state")
        var swipes = 0
        while (!state.buttonVisible && swipes < 6) {
            val area = state.viewport
            val x = area.center.x.roundToInt()
            val startY = (area.top + area.height * .85f).roundToInt()
            val endY = (area.top + area.height * .2f).roundToInt()
            assertTrue("Both swipe points must be inside the visible form",
                area.contains(Offset(x.toFloat(), startY.toFloat())) && area.contains(Offset(x.toFloat(), endY.toFloat())))
            val gesture = "swipe $x $startY $x $endY 400"
            log("physical-swipe", "gesture=$gesture $state")
            touchscreen(gesture)
            swipes++
            state = awaitSettledViewport()
            log("ime-settled", "afterSwipes=$swipes $state")
        }

        val beforeTap = readViewport()
        assertEquals("Save geometry and IME must stay stable immediately before the tap", state, beforeTap)
        assertTrue("Save must be fully visible with the IME open after $swipes swipe(s): $state", state.buttonVisible)
        val x = state.button.center.x.roundToInt()
        val y = state.button.center.y.roundToInt()
        assertTrue("Rounded tap position must be inside the visible button", state.visibleButton.contains(Offset(x.toFloat(), y.toFloat())))
        log("physical-tap", "gesture=tap $x $y swipes=$swipes imeVisible=true $state")
        touchscreen("tap $x $y")
        log("physical-tap-returned", "input touchscreen completed")
        uiAfterAction("after-tap")
    }

    fun uiAfterAction(phase: String) {
        // Let the following assertion or navigation use its original synchronization.
        Handler(Looper.getMainLooper()).post { collect(phase) { logWindows(phase) } }
    }

    fun ui(phase: String) {
        collect(phase) {
            // Read the current Compose layout on the main thread without waiting for Compose idle.
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                collect(phase) { logWindows(phase) }
            }
        }
    }

    private fun logWindows(phase: String) {
        var matchingNodes = 0
        WindowInspector.getGlobalWindowViews().forEachIndexed { index, window ->
            val ime = WindowInsetsCompat.Type.ime()
            val insets = ViewCompat.getRootWindowInsets(window)
            val frame = AndroidRect().also(window::getWindowVisibleDisplayFrame)
            log(phase, "window=$index focused=${window.hasWindowFocus()} " +
                "imeVisible=${insets?.isVisible(ime)} imeInsets=${insets?.getInsets(ime)} frame=$frame")
            for (root in window.composeRoots()) {
                for (node in root.semanticsOwner.unmergedRootSemanticsNode.descendants()) {
                    val properties = node.config
                    val tag = properties.getOrNull(SemanticsProperties.TestTag)
                    val error = properties.getOrNull(SemanticsProperties.Error)
                    val text = properties.getOrNull(SemanticsProperties.Text)
                    val dialog = SemanticsProperties.IsDialog in properties
                    if (tag !in tags && error == null && !dialog && text.orEmpty().none { it.text in feedback }) continue
                    matchingNodes++
                    val bounds = node.boundsInWindow
                    val screen = bounds.translate(node.positionOnScreen - node.positionInWindow)
                    val visible = root.view.isShown && !screen.isEmpty &&
                        screen.left < frame.right && screen.right > frame.left &&
                        screen.top < frame.bottom && screen.bottom > frame.top
                    val centerVisible = visible && frame.contains(screen.center.x.toInt(), screen.center.y.toInt())
                    log(phase, "window=$index tag=$tag windowBounds=$bounds screenBounds=$screen " +
                        "visible=$visible centerInVisibleFrame=$centerVisible " +
                        "enabled=${SemanticsProperties.Disabled !in properties} " +
                        "hasClick=${SemanticsActions.OnClick in properties} " +
                        "focused=${properties.getOrNull(SemanticsProperties.Focused)} dialog=$dialog error=$error " +
                        "text=$text field=${properties.getOrNull(SemanticsProperties.EditableText)} " +
                        "description=${properties.getOrNull(SemanticsProperties.ContentDescription)}")
                }
            }
        }
        log(phase, "matchingNodes=$matchingNodes")
    }

    private fun outcome(phase: String, savedState: () -> String, detail: String = "") {
        log(phase, "original-test $detail")
        ui(phase)
        collect(phase) { log(phase, "saved-state ${savedState()}") }
    }

    private fun collect(phase: String, read: () -> Unit) {
        try {
            read()
        } catch (failure: Exception) {
            log(phase, "diagnostic-error=${failure.javaClass.simpleName}")
        }
    }

    private fun log(phase: String, message: String) {
        Log.i("CalendarEditProbe", "scenario=$scenario phase=$phase $message")
    }

    private fun touchscreen(gesture: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val output = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input touchscreen $gesture"),
        ).bufferedReader().use { it.readText().trim() }
        assertEquals("Android touchscreen input: $gesture", "", output)
    }

    private fun SemanticsNode.clippedScreenBounds(): Rect =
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

    private fun View.composeRoots(): Sequence<ViewRootForTest> = sequence {
        if (this@composeRoots is ViewRootForTest) {
            yield(this@composeRoots)
        } else if (this@composeRoots is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).composeRoots())
        }
    }

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequence {
        yield(this@descendants)
        for (child in children) yieldAll(child.descendants())
    }
}
