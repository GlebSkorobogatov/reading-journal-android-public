package ru.gleb.readingjournal

import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.toSize
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.library.FixtureLibrary

/** Only observes the synthetic fixture. No Compose actions or assertions run inside the probes. */
internal class Rel02nPreviousPagesTrace(
    private val rule: AndroidComposeTestRule<*, FixtureActivity>,
    private val readState: () -> FixtureLibrary,
) {
    private val events = StringBuilder("ru.gleb.readingjournal.PreviousPagesIntegrationTest#" +
        "previousRangeRequiresExplicitSaveOnTheOfferedEditionAndAnExactDay\n")
    private val directory get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        .resolve("rel02n-diagnostics/B").apply { mkdirs() }

    inline fun record(test: Rel02nPreviousPagesTrace.() -> Unit) {
        try {
            test()
        } catch (original: Throwable) {
            runCatching { finish(original) }
            throw original
        }
        runCatching { finish(null) }
    }

    private fun note(text: String) {
        events.appendLine("wallMs=${System.currentTimeMillis()} elapsedMs=${SystemClock.elapsedRealtime()} $text")
    }

    private fun probe(label: String, read: () -> Unit) {
        try {
            read()
        } catch (error: Throwable) {
            note("probe failed $label $error")
            Log.e("REL02N-B", label, error)
        }
    }

    fun initialDate() = probe("date before replacement") {
        rule.runOnUiThread {
            rule.runWithoutImplicitWait {
                val date = rule.onNodeWithTag("reading-record-date").fetchSemanticsNode().config
                note("before replacement EditableText=${date.getOrNull(SemanticsProperties.EditableText)?.text}" +
                    " InputText=${date.getOrNull(SemanticsProperties.InputText)?.text}")
            }
        }
    }

    fun beforeSave(phase: String) = snapshot("before $phase click")

    // In-memory timestamp only. The return is not proof of the button's onClick.
    fun clickReturned() = note("performClick returned")

    fun partialChecksPassed() {
        snapshot("partial message and empty history checks passed", both = true)
        history()
    }

    // Read current semantics without advancing the clock or adding idle waits.
    private fun snapshot(phase: String, both: Boolean = false, dump: Boolean = false) = probe(phase) {
        rule.runOnUiThread {
            rule.runWithoutImplicitWait {
                note("$phase pid=${Process.myPid()}")
                var visible: Rect? = null
                probe("window") {
                    val host = rule.activity
                    val decor = host.window.decorView
                    val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame)
                    val bounds = host.windowManager.currentWindowMetrics.bounds
                    val ime = WindowInsets.Type.ime()
                    val insets = decor.rootWindowInsets
                    val bottom = insets?.getInsets(ime)?.bottom
                    visible = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(),
                        minOf(frame.bottom, bounds.bottom - (bottom ?: 0)).toFloat())
                    val config = host.resources.configuration
                    note("activity=$host windowFocus=${decor.hasWindowFocus()} layoutPending=${decor.isLayoutRequested} " +
                        "font=${config.fontScale} orientation=${config.orientation} dpi=${config.densityDpi} " +
                        "window=$bounds frame=$frame systemBars=${insets?.getInsets(WindowInsets.Type.systemBars())} " +
                        "ime=${insets?.isVisible(ime)} imeBottom=$bottom visibleScreen=$visible")
                }
                for (unmerged in listOf(false, true)) {
                    if (unmerged && !both) continue
                    val tree = if (unmerged) "unmerged" else "merged"
                    probe("$tree fields") { fields(tree, unmerged, visible) }
                    if (dump) probe("$tree tree") {
                        val roots = rule.onAllNodes(isRoot(), useUnmergedTree = unmerged)
                        note("$tree roots\n${roots.printToString(maxDepth = Int.MAX_VALUE)}")
                    }
                }
            }
        }
    }

    private fun fields(tree: String, unmerged: Boolean, visible: Rect?) {
        val message = hasText("Введите точную дату в формате ДД.ММ.ГГГГ")
        val nodes = rule.onAllNodes(SemanticsMatcher("all") { true }, useUnmergedTree = unmerged)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        val missing = setOf("record-destination-demo-2-demo-2-1", "reading-record-first", "reading-record-last",
            "reading-record-date", "save-reading-record") - nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet()
        note("$tree nodes=${nodes.size} exactTextMatches=${nodes.count(message::matches)} missingFormTags=$missing")
        for (node in nodes) {
            val config = node.config
            val tag = config.getOrNull(SemanticsProperties.TestTag)
            val editable = config.getOrNull(SemanticsProperties.EditableText)?.text
            val error = config.getOrNull(SemanticsProperties.Error)
            val focus = config.getOrNull(SemanticsProperties.Focused)
            if (tag?.startsWith("record-destination-") != true && tag?.startsWith("reading-record-") != true &&
                tag != "save-reading-record" && tag != "library-screen" && tag != "library-search" &&
                editable == null && error == null && focus != true && !message.matches(node)) continue
            val screen = Rect(node.positionOnScreen, node.size.toSize())
            val clipped = node.boundsInWindow.translate(node.positionOnScreen - node.positionInWindow)
            events.appendLine("$tree #${node.id} tag=$tag EditableText=$editable Error=$error focused=$focus " +
                "InputText=${config.getOrNull(SemanticsProperties.InputText)?.text} " +
                "Text=${config.getOrNull(SemanticsProperties.Text)} Selected=${config.getOrNull(SemanticsProperties.Selected)} " +
                "enabled=${SemanticsProperties.Disabled !in config} " +
                "OnClick=${config.getOrNull(SemanticsActions.OnClick)?.action != null} " +
                "root=${node.boundsInRoot} rootCenter=${node.boundsInRoot.center} window=${node.boundsInWindow} " +
                "screen=$screen clippedScreen=$clipped clippedCenter=${clipped.center} visibleScreen=${visible?.intersect(clipped)}")
        }
    }

    private fun history() = probe("LibraryViewModel") {
        val state = readState()
        note("state editions=${state.editions.keys.map { it.value }} rangeOffer=${state.rangeOffer?.value}")
        for (id in setOf("demo-1", "demo-2") + state.editions.keys.map { it.value }) {
            val book = state.editions.entries.singleOrNull { it.key.value == id }?.value?.details
            note("$id present=${book != null} detailsId=${book?.id?.value} cycle=${book?.cycleId?.value} reached=${book?.progress?.reached} " +
                "history=${book?.history?.map { "${it.id} ${it.range} ${it.date}" }}")
        }
    }

    fun finish(original: Throwable?) {
        if (original != null) {
            note("first failure $original")
            snapshot("first failure", both = true, dump = true)
        } else {
            note("test body PASS including recreation, final history, range, date and offer checks")
        }
        history()
        probe("trace") {
            original?.let { events.appendLine(it.stackTraceToString()) }
            File(directory, "previous-pages.txt").writeText(events.toString(), Charsets.UTF_8)
        }
        if (original != null) probe("screenshot") {
            Log.i("REL02N-B", "first-failure.png requested elapsedMs=${SystemClock.elapsedRealtime()}")
            val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            try {
                File(directory, "first-failure.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
