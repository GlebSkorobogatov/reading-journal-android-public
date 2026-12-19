package ru.gleb.readingjournal

import android.graphics.Rect
import android.util.Log
import android.view.WindowInsets
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule

internal const val SAVE_EVIDENCE = "SaveFailureEvidence"

internal val bookFormSaveNodes = SemanticsMatcher("book form or previous pages offer") { node ->
    val tag = node.config.getOrNull(SemanticsProperties.TestTag)
    tag == "book-form" || tag == "library-search" ||
        tag?.startsWith("form-") == true || tag?.startsWith("status-") == true
} or hasText("Указать уже прочитанные страницы?") or hasText("Указать страницы") or hasText("Позже")

/** Record synthetic test state before the Activity rule tears down the windows. */
internal fun ComposeTestRule.withSaveFailureEvidence(
    step: String,
    nodes: SemanticsMatcher,
    model: () -> String,
    action: () -> Unit,
) {
    try {
        action()
    } catch (failure: Throwable) {
        Log.i(SAVE_EVIDENCE, "$step failed: ${failure.javaClass.simpleName}")
        runCatching {
            runOnUiThread {
                val ime = WindowInsets.Type.ime()
                WindowInspector.getGlobalWindowViews().forEachIndexed { index, window ->
                    val origin = IntArray(2).also(window::getLocationOnScreen)
                    val frame = Rect().also(window::getWindowVisibleDisplayFrame)
                    val insets = window.rootWindowInsets
                    Log.i(SAVE_EVIDENCE, "$step window=$index focused=${window.hasWindowFocus()} " +
                        "origin=${origin.contentToString()} size=${window.width}x${window.height} frame=$frame " +
                        "imeVisible=${insets?.isVisible(ime)} imeInsets=${insets?.getInsets(ime)}")
                }
            }
        }.onFailure(failure::addSuppressed)
        runCatching {
            val matches = onAllNodes(nodes or SemanticsMatcher.keyIsDefined(SemanticsProperties.Error),
                useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            Log.i(SAVE_EVIDENCE, "$step matchingNodes=${matches.size}")
            for (node in matches) {
                val config = node.config
                val screenBounds = node.boundsInWindow.translate(node.positionOnScreen - node.positionInWindow)
                Log.i(SAVE_EVIDENCE, "$step screen=$screenBounds size=${node.size} " +
                    "tag=${config.getOrNull(SemanticsProperties.TestTag)} " +
                    "text=${config.getOrNull(SemanticsProperties.Text)} " +
                    "input=${config.getOrNull(SemanticsProperties.InputText)} " +
                    "selected=${config.getOrNull(SemanticsProperties.Selected)} " +
                    "error=${config.getOrNull(SemanticsProperties.Error)} " +
                    "scroll=${config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)}")
            }
        }.onFailure(failure::addSuppressed)
        runCatching { Log.i(SAVE_EVIDENCE, "$step ${model()}") }.onFailure(failure::addSuppressed)
        throw failure
    }
}
