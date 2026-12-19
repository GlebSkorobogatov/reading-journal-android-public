package ru.gleb.readingjournal

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry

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
            val frame = Rect().also(window::getWindowVisibleDisplayFrame)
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
