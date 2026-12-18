package ru.gleb.readingjournal

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry

/** Observations for the three isolated synthetic flows. The original assertions decide the result. */
internal class Api35FlowEvidence(
    private val rule: AndroidComposeTestRule<*, out ComponentActivity>,
    private val scenario: String,
) {
    private var capturedFailure = false

    fun run(block: Api35FlowEvidence.() -> Unit) {
        try {
            block()
        } catch (failure: Throwable) {
            screenshot()
            throw failure
        }
    }

    fun requested(step: String, x: Float, y: Float, width: Int, height: Int) {
        log(step, "requestedLocalPx=($x,$y) injectionScopePx=${width}x$height (calculated)")
    }

    fun <T> observe(
        step: String,
        control: String,
        state: (() -> String)? = null,
        action: () -> Unit,
        verify: () -> T,
    ): T {
        state?.let { safely(step, "before data", it) }
        val before = ui(step, "before", control)
        try {
            action()
            // Run the original wait/assertion before asking Compose for another snapshot.
            return verify()
        } catch (failure: Throwable) {
            safeUi(step, "at failure") { logMotion(step, before) }
            screenshot()
            throw failure
        } finally {
            if (!capturedFailure) safeUi(step, "after action") { logMotion(step, before) }
            ui(step, "after check", control)
            state?.let { safely(step, "after data", it) }
        }
    }

    private fun ui(step: String, phase: String, control: String): BeforeTap? {
        return runCatching {
            val (tags, focus) = rule.onAllNodes(
                SemanticsMatcher("diagnostic tags and focus") { node ->
                    node.config.getOrNull(SemanticsProperties.TestTag)?.let { relevant(it, control) } == true ||
                        node.config.getOrNull(SemanticsProperties.Focused) == true ||
                        node.config.contains(SemanticsProperties.Error) ||
                        node.config.contains(SemanticsProperties.IsDialog)
                },
                useUnmergedTree = true,
            ).fetchSemanticsNodes(atLeastOneRootRequired = false).partition { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)?.let { relevant(it, control) } == true
            }
            val activity = rule.activity
            rule.runOnUiThread {
                val targets = tags.filter { it.config.getOrNull(SemanticsProperties.TestTag) == control }
                val target = targets.firstOrNull { !it.boundsInWindow.isEmpty } ?: targets.firstOrNull()
                log(step, "$phase ${window(activity)}")
                log(step, "$phase ui=${tags.filterNot { it.boundsInWindow.isEmpty }.map(::nodeSummary)} " +
                    "otherFocused=${focus.count { it.config.getOrNull(SemanticsProperties.Focused) == true }} " +
                    "otherErrors=${focus.count { it.config.contains(SemanticsProperties.Error) }} " +
                    "dialogs=${focus.count { it.config.contains(SemanticsProperties.IsDialog) }}")
                if (target == null) log(step, "$phase target=$control absent")
                target?.let {
                    log(step, "$phase target=$control screenOriginPx=${it.positionOnScreen} sizePx=${it.size} " +
                        "clippedWindowPx=${it.boundsInWindow} rootTouchPx=${it.touchBoundsInRoot}")
                }
                val view = (target ?: tags.firstOrNull())?.root as? View
                val motion = view?.let { runCatching { retainedMotion(it) } }
                motion?.exceptionOrNull()?.let { log(step, "$phase motion probe unavailable (${it.javaClass.simpleName})") }
                if (view == null || motion == null || motion.isFailure) null else BeforeTap(view, motion.getOrNull())
            }
        }.onFailure { log(step, "$phase UI unavailable (${it.javaClass.simpleName})") }.getOrNull()
    }

    private fun nodeSummary(node: SemanticsNode): String {
        val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        val safeTag = if (tag.startsWith("record-destination-")) "record-destination" else tag
        val properties = node.config
        val flags = buildList {
            properties.getOrNull(SemanticsProperties.Selected)?.let { add("selected=$it") }
            properties.getOrNull(SemanticsProperties.Focused)?.let { add("focused=$it") }
            if (properties.contains(SemanticsActions.OnClick)) {
                add("enabled=${!properties.contains(SemanticsProperties.Disabled)}")
            }
            if (properties.contains(SemanticsProperties.Error)) add("validationError=true")
            if (tag == "note-rating-value") {
                val text = properties.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text
                if (text == "Без оценки" || (text != null && RATING.matches(text))) add("rating=$text")
            }
        }
        return if (flags.isEmpty()) safeTag else "$safeTag(${flags.joinToString()})"
    }

    private fun window(activity: ComponentActivity): String {
        val decor = activity.window.decorView
        val insets = decor.rootWindowInsets
        val ime = WindowInsets.Type.ime()
        val visibleFrame = Rect().also { decor.getWindowVisibleDisplayFrame(it) }
        return "activity=${activity.javaClass.simpleName} windowFocus=${decor.hasWindowFocus()} " +
            "nativeFocus=${activity.currentFocus?.javaClass?.simpleName} touchMode=${decor.isInTouchMode} " +
            "imeVisible=${insets?.isVisible(ime)} imeInsetsPx=${insets?.getInsets(ime)} " +
            "visibleFramePx=$visibleFrame"
    }

    private fun logMotion(step: String, before: BeforeTap?) {
        val after = before?.let { retainedMotion(it.view) }
        if (after == null || after == before.event || after.action != MotionEvent.ACTION_UP ||
            after.source != InputDevice.SOURCE_TOUCHSCREEN) {
            log(step, "deliveredRelease=unavailable (no distinct retained touch UP; geometry is only a calculation)")
        } else {
            log(step, "deliveredRelease=Compose retained UP $after (no DOWN or child hit-test evidence)")
        }
    }

    // Compose 1.12.1 injects into AndroidComposeView.dispatchTouchEvent, skipping the Activity window.
    // Read the view's retained MotionEvent copy on the UI thread without installing or consuming input.
    // This test-only probe is version-sensitive and reports unavailable if Compose changes the field.
    private fun retainedMotion(view: View): TouchRelease? {
        val field = view.javaClass.getDeclaredField("previousMotionEvent").apply { isAccessible = true }
        val event = field.get(view) as? MotionEvent ?: return null
        return TouchRelease(event.actionMasked, event.source, event.downTime, event.eventTime,
            event.x, event.y, event.rawX, event.rawY)
    }

    private fun safeUi(step: String, phase: String, block: () -> Unit) {
        safely(step, phase) {
            rule.runOnUiThread(block)
            "probe finished"
        }
    }

    private fun safely(step: String, phase: String, block: () -> String) {
        runCatching(block).onSuccess { log(step, "$phase $it") }
            .onFailure { log(step, "$phase unavailable (${it.javaClass.simpleName})") }
    }

    private fun screenshot() {
        if (capturedFailure) return
        capturedFailure = true
        safely("failure", "screenshot") {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val directory = instrumentation.targetContext.filesDir.resolve("api35-flow-evidence")
            directory.mkdirs()
            val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                directory.resolve("$scenario.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                image.recycle()
            }
            "saved"
        }
    }

    private fun log(step: String, message: String) {
        Log.i("Api35FlowEvidence", "$scenario/$step uptimeMs=${SystemClock.uptimeMillis()} $message")
    }

    private data class BeforeTap(val view: View, val event: TouchRelease?)
    private data class TouchRelease(
        val action: Int,
        val source: Int,
        val downTimeMs: Long,
        val eventTimeMs: Long,
        val viewX: Float,
        val viewY: Float,
        val rawX: Float,
        val rawY: Float,
    )

    private companion object {
        val RATING = Regex("(?:[1-9]|10) из 10")
        val ROUTE_TAGS = setOf(
            "reading-feed", "statistics-feed", "library-scroll", "reading-map", "save-reading-record",
            "reading-record-detail-range", "reading-record-date", "reading-record-page", "reading-record-first",
            "reading-record-last", "note-editor", "note-editor-text", "note-save", "note-rating-value",
            "achievement-total", "achievement-notice", "reading-map-confirmed",
        )

        fun relevant(tag: String, control: String): Boolean =
            tag == control || tag in ROUTE_TAGS || tag.startsWith("book-content-") ||
                tag.startsWith("book-tab-") || tag.startsWith("record-destination-")
    }
}
