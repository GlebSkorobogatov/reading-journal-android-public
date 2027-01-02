package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun FormPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    // On recreation the first measure can precede the system bars. ScrollState then
    // clamps a position near the bottom against a temporarily taller viewport.
    val restoredOffset = remember(scroll) { scroll.value }
    LaunchedEffect(scroll) {
        if (restoredOffset == 0) return@LaunchedEffect
        withFrameNanos { }
        if (scroll.value < restoredOffset && !scroll.isScrollInProgress) scroll.scrollTo(restoredOffset)
    }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
        // A short landscape IME can leave less height than a toolbar and one field.
        val inline = maxHeight < Metric.touch * 3 + Space.lg * 2
        val actions: @Composable (Modifier) -> Unit = {
            Row(it.fillMaxWidth().padding(vertical = Space.xs), horizontalArrangement = Arrangement.SpaceBetween) {
                JournalIslandAction("Назад", onBack)
                if (onEdit != null) JournalIslandAction("Редактировать", onEdit)
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (!inline) actions(Modifier.padding(horizontal = Space.lg))
            Column(modifier.fillMaxSize().verticalScroll(scroll).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (inline) actions(Modifier)
                Text(title, Modifier.semantics { heading() }, style = JournalType.screen)
                content()
            }
        }
    }
}
