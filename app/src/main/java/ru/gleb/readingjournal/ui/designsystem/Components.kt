package ru.gleb.readingjournal.ui.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Stateless components; no repositories, activities or persistent data. */
enum class ButtonKind { PRIMARY, SECONDARY, DANGER, TEXT }

@Composable
fun JournalButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, kind: ButtonKind = ButtonKind.PRIMARY) {
    val c = LocalJournalColors.current
    var focused by remember { mutableStateOf(false) }
    val m = modifier.defaultMinSize(minWidth = Metric.touch, minHeight = Metric.touch)
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(Metric.focusBorder, c.accent, JournalShape.control) else Modifier)
    val foreground = when (kind) {
        ButtonKind.PRIMARY -> c.onAccent
        ButtonKind.DANGER -> c.error
        else -> c.accent
    }
    Button(onClick, m, enabled, shape = JournalShape.control,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (kind == ButtonKind.PRIMARY) c.accent else if (kind == ButtonKind.TEXT) Color.Transparent else c.surface,
            contentColor = foreground, disabledContainerColor = c.surfaceMuted,
            disabledContentColor = c.disabledText),
        border = if (kind == ButtonKind.SECONDARY || kind == ButtonKind.DANGER)
            BorderStroke(Metric.border, if (kind == ButtonKind.DANGER) c.error else c.outlineStrong) else null,
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        contentPadding = PaddingValues(Space.lg)) {
        Text(text, style = JournalType.button)
    }
}

@Composable
fun JournalIconButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, icon: @Composable () -> Unit) {
    IconButton(onClick, modifier.sizeIn(minWidth = Metric.touch, minHeight = Metric.touch)
        .semantics { contentDescription = label }, enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = LocalJournalColors.current.textPrimary,
            disabledContentColor = LocalJournalColors.current.disabledText), content = icon)
}

@Composable
fun JournalCard(modifier: Modifier = Modifier, large: Boolean = false,
    content: @Composable ColumnScope.() -> Unit) {
    val c = LocalJournalColors.current
    Surface(modifier, shape = if (large) JournalShape.largeCard else JournalShape.card,
        color = c.surface, border = BorderStroke(Metric.border, c.outline), shadowElevation = Metric.shadow) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md), content = content)
    }
}

enum class ReadingStatus(val label: String) {
    READING("Читаю"), WANTED("Хочу прочитать"), COMPLETE("Прочитано"), DEFERRED("Отложено")
}
@Composable
fun JournalStatus(status: ReadingStatus) {
    val c = LocalJournalColors.current
    val fg = when (status) {
        ReadingStatus.READING -> c.onAccentSoft; ReadingStatus.WANTED -> c.textSecondary
        ReadingStatus.COMPLETE -> c.success; ReadingStatus.DEFERRED -> c.warning
    }
    Surface(shape = JournalShape.capsule,
        color = if (status == ReadingStatus.READING) c.accentSoft else c.surfaceMuted) {
        Text(status.label, Modifier.padding(horizontal = Space.md, vertical = Space.xs),
            color = fg, style = JournalType.caption)
    }
}
@Composable
fun JournalChip(label: String, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, role: Role = Role.Checkbox) {
    val c = LocalJournalColors.current
    Surface(modifier.defaultMinSize(minHeight = Metric.touch, minWidth = Metric.touch)
        .selectable(selected, enabled = enabled, role = role, onClick = onClick),
        shape = JournalShape.capsule, color = if (selected) c.accentSoft else c.surfaceMuted,
        border = if (selected) BorderStroke(Metric.border, c.accent) else null) {
        Box(Modifier.padding(Space.md), contentAlignment = Alignment.Center) {
            Text((if (selected) "✓ " else "") + label, style = JournalType.button,
                color = if (!enabled) c.disabledText else if (selected) c.onAccentSoft else c.textSecondary)
        }
    }
}
@Composable
fun JournalField(value: String, onValueChange: (String) -> Unit, label: String,
    modifier: Modifier = Modifier, errorMessage: String? = null, enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, singleLine: Boolean = false) {
    val c = LocalJournalColors.current
    OutlinedTextField(value, onValueChange, modifier.fillMaxWidth()
        .semantics { if (errorMessage != null) error(errorMessage) },
        keyboardOptions = keyboardOptions, singleLine = singleLine,
        enabled = enabled, label = { Text(label) }, textStyle = JournalType.body,
        isError = errorMessage != null, shape = JournalShape.control,
        supportingText = errorMessage?.let { { Text(it, style = JournalType.secondary) } },
        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = c.outlineStrong,
            focusedBorderColor = c.accent, disabledTextColor = c.disabledText,
            disabledBorderColor = c.outline, disabledLabelColor = c.disabledText,
            disabledPlaceholderColor = c.disabledText, disabledSupportingTextColor = c.disabledText,
            errorBorderColor = c.error))
}

@Composable
fun JournalProgress(value: Float?, description: String, modifier: Modifier = Modifier) =
    JournalProgress(value, value?.let { (it * 100).toInt() }, description, modifier)

@Composable
internal fun JournalProgress(value: Float?, percent: Int?, description: String, modifier: Modifier = Modifier) {
    require(value == null || value in 0f..1f)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(if (percent == null) "— · $description: неизвестно" else "$description: $percent%",
            style = JournalType.secondary)
        JournalProgressTrack(value, description)
    }
}

@Composable
internal fun JournalProgressTrack(value: Float?, description: String, modifier: Modifier = Modifier,
    thickness: Dp = Metric.progress) {
    val colors = LocalJournalColors.current
    // Unknown progress uses the static track and has no announced numeric range.
    Box(modifier.fillMaxWidth().height(thickness).clip(JournalShape.capsule)
        .background(colors.progressTrack).semantics {
            if (value == null) stateDescription = "$description: значение неизвестно"
            else progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
        }) {
        if (value != null) Box(Modifier.fillMaxWidth(value).fillMaxHeight().background(colors.accent))
    }
}
@Composable
fun JournalCover(title: String, author: String, stableKey: String, modifier: Modifier = Modifier,
    painter: Painter? = null, initialStyle: TextStyle = JournalType.book) {
    val index = (stableKey.hashCode().toLong() and 0x7fffffff) % CoverColors.size
    val initial = coverInitial(title)
    Box(modifier.aspectRatio(Metric.coverRatio).clip(JournalShape.control)
        .background(CoverColors[index.toInt()]).semantics(mergeDescendants = true) {
            contentDescription = "Обложка: $title, $author"
            if (painter == null) stateDescription = "Заглушка обложки: $initial"
        }, contentAlignment = Alignment.Center) {
        if (painter != null) Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Text(initial, Modifier.clearAndSetSemantics {}, color = CoverText,
            style = initialStyle)
    }
}
@Composable
fun JournalEmpty(title: String, explanation: String, modifier: Modifier = Modifier,
    centered: Boolean = false) {
    val textAlign = if (centered) TextAlign.Center else TextAlign.Start
    Column(modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
        Text(title, Modifier.semantics { heading() }, style = JournalType.section, textAlign = textAlign)
        Text(explanation, style = JournalType.body, textAlign = textAlign)
    }
}
@Composable
fun JournalTopBar(title: String, action: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = Metric.topBar)
        .padding(horizontal = Space.lg), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = JournalType.section)
        action()
    }
}
@Composable
fun JournalBottomBar(labels: List<String>, selected: String, onSelect: (String) -> Unit,
    icon: @Composable (String) -> Unit) {
    val c = LocalJournalColors.current
    Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()) {
        labels.forEach { label ->
            Column(Modifier.weight(1f).heightIn(min = Metric.navigation)
                .selectable(selected == label, role = Role.Tab, onClick = { onSelect(label) })
                .padding(horizontal = Space.xs, vertical = Space.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Box(Modifier.size(Metric.indicatorWidth, Metric.indicatorHeight)
                    .background(if (selected == label) c.accent else Color.Transparent))
                CompositionLocalProvider(LocalContentColor provides if (selected == label) c.accent else c.textSecondary) {
                    icon(label)
                    Text(label, style = JournalType.navigation)
                }
            }
        }
    }
}
@Composable
fun JournalDialog(title: String, text: String, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, style = JournalType.section) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(text) } },
        confirmButton = { JournalButton("Закрыть", onDismiss, kind = ButtonKind.TEXT) },
        shape = JournalShape.largeCard, containerColor = LocalJournalColors.current.surface,
        tonalElevation = 0.dp)
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JournalSheet(onDismiss: () -> Unit, showClose: Boolean = true, fullyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, shape = JournalShape.sheet,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = if (fullyExpanded) setOf(SheetValue.Hidden, SheetValue.Expanded)
                else setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded),
        ),
        containerColor = LocalJournalColors.current.surface, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            content()
            if (showClose) JournalButton("Закрыть панель", onDismiss, kind = ButtonKind.TEXT)
        }
    }
}

/** Keep both choices reachable even when large text makes the actions taller than the window. */
@Composable
fun JournalDialog(
    title: String, text: String, onDismiss: () -> Unit,
    confirmLabel: String, onConfirm: () -> Unit, dismissLabel: String,
    confirmKind: ButtonKind = ButtonKind.DANGER,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = JournalShape.largeCard, color = LocalJournalColors.current.surface) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(title, Modifier.semantics { heading() }, style = JournalType.section)
                Text(text)
                JournalButton(dismissLabel, onDismiss, Modifier.fillMaxWidth())
                JournalButton(confirmLabel, onConfirm, Modifier.fillMaxWidth(), kind = confirmKind)
            }
        }
    }
}
