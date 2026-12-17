package ru.gleb.readingjournal.ui.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import ru.gleb.readingjournal.ui.designsystem.*

/** Lives with the editor destination during recreation. Nothing is written to saved state. */
internal class NoteEditorSession(
    val source: NoteSource,
    private val onSave: suspend (NoteDraft) -> Boolean,
) : ViewModel() {
    val initial = source.initial
    var draft by mutableStateOf(initial)
    var confirmingExit by mutableStateOf(false)
    var saveFailed by mutableStateOf(false)
    var saving by mutableStateOf(false)
        private set
    var saved by mutableStateOf(false)
        private set

    fun save() {
        if (saving || saved || draft == initial || !source.canSave(draft)) return
        saving = true
        val submitted = draft
        viewModelScope.launch {
            try {
                saved = onSave(submitted)
                saveFailed = !saved
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun NoteEditor(
    bookTitle: String,
    kind: NoteKind,
    session: NoteEditorSession,
    active: Boolean,
    onBack: () -> Unit,
) {
    val source = session.source
    LaunchedEffect(active, session.saved) {
        if (active && session.saved) onBack()
    }
    val draft = session.draft
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val exit = exit@{
        if (session.saving || session.saved) return@exit
        focus.clearFocus()
        keyboard?.hide()
        if (session.draft != session.initial) session.confirmingExit = true else onBack()
    }
    BackHandler(enabled = active, onBack = exit)
    val colors = LocalJournalColors.current
    val pageError = source.pageError(draft)
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()
        .testTag("note-editor")) {
        val inline = maxHeight < 220.dp
        val actions: @Composable (Modifier) -> Unit = { modifier ->
            Row(modifier.fillMaxWidth().padding(vertical = Space.xs),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                JournalIslandAction("Назад", exit, Modifier.testTag("note-editor-back"))
                JournalButton("Сохранить", {
                    focus.clearFocus()
                    keyboard?.hide()
                    if (active) session.save()
                }, Modifier.testTag("note-save"),
                    enabled = !session.saving && !session.saved && source.canSave(draft) && draft != session.initial)
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (!inline) actions(Modifier.padding(horizontal = Space.lg))
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (inline) actions(Modifier)
                Text(kind.label, Modifier.semantics { heading() }, style = JournalType.screen)
                Text(listOfNotNull(bookTitle, source.cycle?.label).joinToString(" · "),
                    style = JournalType.secondary, color = colors.textSecondary)
                OutlinedTextField(draft.text, { session.draft = session.draft.copy(text = it) },
                    Modifier.fillMaxWidth().testTag("note-editor-text"), label = { Text("Текст") },
                    textStyle = JournalType.literary, shape = JournalShape.control, minLines = 5, maxLines = 12,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface,
                        unfocusedBorderColor = colors.outlineStrong, focusedBorderColor = colors.accent))
                if (source.cycle == null) {
                    JournalField(draft.page, { session.draft = session.draft.copy(page = it) }, "Страница (необязательно)",
                        Modifier.testTag("note-editor-page"), errorMessage = pageError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                } else {
                    val rawRating = source.cycle.ratingLabel().takeIf { draft.keepFixtureRating }
                    RatingStars(draft.points, rawRating) { points ->
                        session.draft = session.draft.copy(points = points, keepFixtureRating = false)
                    }
                }
                if (session.saveFailed) Text("Запись не сохранилась. Проверьте данные и повторите.",
                    color = colors.error, style = JournalType.secondary)
            }
        }
    }
    if (session.saving) Dialog(onDismissRequest = {}) { CircularProgressIndicator() }
    if (session.confirmingExit) {
        JournalDialog("Выйти без сохранения?", "Изменения записи будут потеряны.",
            onDismiss = { session.confirmingExit = false }, dismissLabel = "Продолжить редактирование",
            confirmLabel = "Выйти без сохранения", onConfirm = {
                session.confirmingExit = false
                onBack()
            })
    }
}

@Composable
private fun RatingStars(points: Int?, fixture: String?, onSelect: (Int?) -> Unit) {
    val colors = LocalJournalColors.current
    Text("Оценка (необязательно)", Modifier.semantics { heading() }, style = JournalType.card)
    Text(points?.let { "$it из 10" } ?: fixture ?: "Без оценки",
        Modifier.testTag("note-rating-value"), style = JournalType.secondary, color = colors.textSecondary)
    FlowRow(Modifier.selectableGroup().testTag("note-rating-stars")) {
        for (star in 1..5) {
            val full = star * 2
            val half = full - 1
            RatingStar(star, points, half, full, onSelect)
        }
    }
    if (points != null || fixture != null) {
        JournalButton("Убрать оценку", { onSelect(null) }, Modifier.testTag("note-rating-clear"),
            kind = ButtonKind.TEXT)
    }
}

@Composable
private fun RatingStar(star: Int, points: Int?, half: Int, full: Int, onSelect: (Int) -> Unit) {
    val colors = LocalJournalColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val fill = ((points ?: 0) - half + 1).coerceIn(0, 2)
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.size(Metric.touch).testTag("note-star-$star")
        .onFocusChanged { focused = it.isFocused }
        .drawBehind {
            if (focused) drawRoundRect(colors.accent,
                cornerRadius = CornerRadius(Space.sm.toPx()), style = Stroke(Metric.focusBorder.toPx()))
        }
        .semantics {
            contentDescription = "Звезда $star"
            stateDescription = when (fill) { 2 -> "Полная"; 1 -> "Половина"; else -> "Пустая" }
            customActions = listOf(CustomAccessibilityAction("Выбрать $half из 10") {
                select(half)
                true
            })
        }
        .selectable(selected = points == half || points == full, role = Role.RadioButton, onClick = { select(full) })
        .pointerInput(rtl, half, full) {
            detectTapGestures { position ->
                val leadingHalf = if (rtl) position.x > size.width / 2f else position.x < size.width / 2f
                select(if (leadingHalf) half else full)
            }
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(Metric.icon)) {
            val starPath = Path().apply {
                for (vertex in 0 until 10) {
                    val angle = (vertex - 2.5) * PI / 5
                    val radius = size.minDimension * if (vertex % 2 == 0) .45f else .20f
                    val x = center.x + radius * cos(angle).toFloat()
                    val y = center.y + radius * sin(angle).toFloat()
                    if (vertex == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            if (fill == 2) drawPath(starPath, colors.accent)
            if (fill == 1) clipRect(left = if (rtl) center.x else 0f, right = if (rtl) size.width else center.x) {
                drawPath(starPath, colors.accent)
            }
            drawPath(starPath, if (fill > 0) colors.accent else colors.outlineStrong,
                style = Stroke(Metric.focusBorder.toPx()))
        }
    }
}
