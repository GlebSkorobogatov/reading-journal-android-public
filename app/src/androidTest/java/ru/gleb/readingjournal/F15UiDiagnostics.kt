package ru.gleb.readingjournal

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowInsets
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import ru.gleb.readingjournal.app.F15FixtureTapTrace
import ru.gleb.readingjournal.demo.AnalyticsDemo
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import ru.gleb.readingjournal.ui.overview.BookId

/** Records only named controls and the selected synthetic fixture cycle. */
internal class F15UiDiagnostics(
    private val rule: ComposeTestRule,
    private val activity: () -> FixtureActivity,
    private val case: String,
    private val bookId: String? = null,
    private val cycleNumber: Int? = null,
) {
    fun cycle(): BookReadingCycle? {
        val host = activity()
        return rule.runOnIdle { cycle(host) }
    }

    fun click(
        phase: String,
        target: SemanticsNodeInteraction,
        vararg tags: String,
        extra: SemanticsMatcher? = null,
        note: String? = null,
        requireEvidence: Boolean = false,
        input: () -> Unit = { target.performClick() },
    ): List<String> {
        val beforeCaptured = snapshot("before-$phase", *tags, extra = extra, target = target, note = note)
        check(!requireEvidence || beforeCaptured) { "Missing state or screenshot before $case/$phase" }
        val callbacks = mutableListOf<String>()
        F15FixtureTapTrace.sink = {
            val event = "uptimeMs=${SystemClock.uptimeMillis()} $it"
            callbacks.add(event)
            Log.i("F15UiDiagnostics", "$case/$phase $event")
        }
        val afterCaptured: Boolean
        try {
            input()
        } finally {
            try {
                afterCaptured = snapshot("after-$phase", *tags, extra = extra, callbacks = callbacks)
            } finally {
                F15FixtureTapTrace.sink = null
            }
        }
        check(!requireEvidence || afterCaptured) { "Missing state or screenshot after $case/$phase" }
        return callbacks.toList()
    }

    fun snapshot(
        phase: String,
        vararg tags: String,
        extra: SemanticsMatcher? = null,
        target: SemanticsNodeInteraction? = null,
        callbacks: List<String> = emptyList(),
        note: String? = null,
    ): Boolean {
        val state = runCatching {
            val directory = File(activity().filesDir, "screenshots/f15-ci50/$case")
            directory.mkdirs()
            val host = activity()
            val selectors = tags.map(::hasTestTag) + listOfNotNull(extra)
            val nodes = rule.onAllNodes(selectors.reduce { first, second -> first or second }, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
            val clicked = target?.fetchSemanticsNode()
            val report = rule.runOnIdle {
                val config = host.resources.configuration
                buildString {
                    appendLine("$phase uptimeMs=${SystemClock.uptimeMillis()} activityId=${System.identityHashCode(host)} " +
                        "activityState=${host.lifecycle.currentState} fontScale=${config.fontScale} " +
                        "fontScaleSetting=${Settings.System.getString(host.contentResolver, Settings.System.FONT_SCALE)} " +
                        "densityDpi=${config.densityDpi} uiMode=${config.uiMode} sdk=${android.os.Build.VERSION.SDK_INT}")
                    appendLine("activity window: ${describeWindow(host.window.decorView)}")
                    if (note != null) appendLine(note)
                    if (clicked != null) appendLine("tap target: ${describe(clicked)}")
                    nodes.mapNotNull { (it.root as? ViewRootForTest)?.view }.distinct().forEach { view ->
                        appendLine("compose window: ${describeWindow(view)}")
                    }
                    appendLine("probes=$tags extra=${extra?.description}")
                    nodes.forEach { appendLine(describe(it)) }
                    callbacks.forEach { appendLine(it) }
                    cycle(host)?.let { cycle ->
                        appendLine("fixture cycle=${cycle.id.value} number=${cycle.number} start=${cycle.start} " +
                            "end=${cycle.end} reached=${cycle.progress.reached} history=${cycle.history.size}")
                        cycle.history.forEach { appendLine("sample=${it.id} date=${it.date} range=${it.range}") }
                    }
                }
            }
            File(directory, "$phase.txt").writeText(report)
        }.onFailure { Log.w("F15UiDiagnostics", "$case/$phase state capture failed", it) }
        val frame = runCatching {
            val directory = File(activity().filesDir, "screenshots/f15-ci50/$case").apply { mkdirs() }
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val screenshot = checkNotNull(automation.takeScreenshot())
            File(directory, "$phase.png").outputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }.onFailure { Log.w("F15UiDiagnostics", "$case/$phase screenshot failed", it) }
        return state.isSuccess && frame.isSuccess
    }

    private fun cycle(host: FixtureActivity): BookReadingCycle? {
        val id = bookId ?: return null
        val provider = ViewModelProvider(host)
        val demo = provider[ReadingDemoViewModel::class.java].state.value
        val library = provider[LibraryViewModel::class.java].state.value
        return AnalyticsDemo.edition(demo, library, BookId(id))?.readingCycles()
            ?.firstOrNull { it.number == cycleNumber }
    }

    private fun describe(node: SemanticsNode): String {
        val config = node.config
        val view = (node.root as? ViewRootForTest)?.view
        val screenCenter = node.positionOnScreen + (node.boundsInRoot.center - node.positionInRoot)
        return "tag=${config.getOrNull(SemanticsProperties.TestTag)} text=${config.getOrNull(SemanticsProperties.Text)} " +
            "input=${config.getOrNull(SemanticsProperties.EditableText)} " +
            "description=${config.getOrNull(SemanticsProperties.ContentDescription)} " +
            "selected=${config.getOrNull(SemanticsProperties.Selected)} " +
            "focused=${config.getOrNull(SemanticsProperties.Focused)} error=${config.getOrNull(SemanticsProperties.Error)} " +
            "bounds=${node.boundsInRoot} windowBounds=${node.boundsInWindow} touchBounds=${node.touchBoundsInRoot} " +
            "estimatedCenterOnScreen=$screenCenter root=${view?.let(System::identityHashCode)}"
    }

    private fun describeWindow(view: View): String {
        val insets = view.rootWindowInsets
        val ime = WindowInsets.Type.ime()
        val frame = Rect().also(view::getWindowVisibleDisplayFrame)
        return "root=${System.identityHashCode(view)} visibleFrame=$frame windowFocused=${view.hasWindowFocus()} " +
            "layoutRequested=${view.isLayoutRequested} imeVisible=${insets?.isVisible(ime)} " +
            "imeBottom=${insets?.getInsets(ime)?.bottom}"
    }
}
