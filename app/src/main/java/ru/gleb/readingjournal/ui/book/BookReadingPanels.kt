package ru.gleb.readingjournal.ui.book

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.LocalDate
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.DateEditor
import ru.gleb.readingjournal.ui.forms.DatePrecision
import ru.gleb.readingjournal.ui.forms.FormField
import ru.gleb.readingjournal.ui.forms.FormPage
import ru.gleb.readingjournal.ui.forms.HistoricalDate
import ru.gleb.readingjournal.ui.overview.formatCount

@Composable
internal fun BookReadingControls(
    cycle: BookReadingCycle,
    actions: List<ReadingCycleAction>,
    showCycles: (() -> Unit)?,
    onRecord: (() -> Unit)?,
    onAction: (ReadingCycleAction) -> Unit,
    onDates: () -> Unit,
    onMap: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (onRecord != null) {
            JournalButton("Записать чтение", onRecord, Modifier.fillMaxWidth().testTag("record-book-cycle"))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (showCycles == null) {
                Text(cycle.label, Modifier.align(Alignment.CenterVertically).semantics { heading() },
                    style = JournalType.card)
            } else {
                JournalButton(cycle.label, showCycles, Modifier.testTag("book-cycle-picker"), kind = ButtonKind.SECONDARY)
            }
            actions.forEach { action ->
                JournalButton(action.label, { onAction(action) }, Modifier.testTag("book-cycle-${action.name.lowercase()}"),
                    kind = if (cycle.status == ReadingStatus.READING) ButtonKind.TEXT else ButtonKind.SECONDARY)
            }
        }
        if (cycle.status != ReadingStatus.WANTED) Text("Начало · ${cycle.start.label}", style = JournalType.secondary)
        if (cycle.status == ReadingStatus.COMPLETE) {
            Text("Завершение · ${cycle.end.label}", style = JournalType.secondary)
        }
        if (cycle.status != ReadingStatus.WANTED) {
            JournalButton("Изменить даты цикла", onDates, Modifier.testTag("book-cycle-dates"), kind = ButtonKind.TEXT)
        }
        if (onMap != null) {
            JournalButton("Карта прочтения", onMap, Modifier.fillMaxWidth().testTag("book-reading-map"),
                kind = ButtonKind.SECONDARY)
        }
    }
}

@Composable
internal fun BookCyclePicker(
    cycles: List<BookReadingCycle>,
    selected: BookReadingCycle,
    onSelect: (BookReadingCycle) -> Unit,
    onDismiss: () -> Unit,
) {
    JournalSheet(onDismiss, fullyExpanded = true) {
        Text("Циклы чтения", Modifier.semantics { heading() }, style = JournalType.section)
        cycles.forEach { cycle ->
            JournalChip("${cycle.label} · ${cycle.status.label}", cycle.id == selected.id, { onSelect(cycle) },
                Modifier.testTag("select-cycle-${cycle.number}"))
        }
    }
}

@Composable
internal fun ConfirmCycleAction(
    action: ReadingCycleAction,
    book: BookDetails,
    onDismiss: () -> Unit,
    onConfirm: suspend () -> Boolean,
) {
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    JournalSheet({ if (!saving) onDismiss() }, showClose = false, fullyExpanded = true) {
        Text("${action.label}?", Modifier.semantics { heading() }, style = JournalType.section)
        Text(book.title, style = JournalType.card)
        Text(action.confirmation, style = JournalType.body)
        if (failed) Text("Действие недоступно. Проверьте статус цикла и дату устройства.",
            style = JournalType.secondary, color = LocalJournalColors.current.error)
        JournalButton(action.label, {
            if (!saving) {
                saving = true
                scope.launch {
                    try {
                        if (onConfirm()) onDismiss() else failed = true
                    } finally {
                        saving = false
                    }
                }
            }
        }, Modifier.fillMaxWidth().testTag("confirm-cycle-action"), enabled = !saving)
        JournalButton("Отмена", onDismiss, Modifier.fillMaxWidth(), enabled = !saving, kind = ButtonKind.TEXT)
    }
}

private val CycleDateSaver = listSaver<HistoricalDate, String>(
    save = { listOf(it.precision.name, it.year, it.month?.toString().orEmpty(), it.day?.toString().orEmpty()) },
    restore = { (precision, year, month, day) ->
        HistoricalDate(DatePrecision.valueOf(precision), year, month.toIntOrNull(),
            day.takeIf(String::isNotEmpty)?.let(LocalDate::parse))
    },
)

@Composable
internal fun BookCycleDateEditor(
    cycle: BookReadingCycle,
    onDismiss: () -> Unit,
    today: () -> LocalDate,
    onSave: suspend (HistoricalDate, HistoricalDate, LocalDate) -> Boolean,
) {
    var start by rememberSaveable(cycle.id.value, stateSaver = CycleDateSaver) { mutableStateOf(cycle.start) }
    var end by rememberSaveable(cycle.id.value, stateSaver = CycleDateSaver) { mutableStateOf(cycle.end) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val day = today()
    val errors = if (submitted) cycle.dateIssues(start, end, day) else emptyMap()
    JournalSheet({ if (!saving) onDismiss() }, showClose = false, fullyExpanded = true) {
        Text("Даты · ${cycle.label}", Modifier.semantics { heading() }, style = JournalType.section)
        DateEditor("Дата начала чтения", start, { if (!saving) start = it }, errors[FormField.START], "start", today = day)
        if (cycle.status == ReadingStatus.COMPLETE) {
            DateEditor("Дата завершения чтения", end, { if (!saving) end = it }, errors[FormField.END], "end", today = day)
        }
        JournalButton("Сохранить даты", {
            submitted = true
            val date = today()
            if (!saving && cycle.dateIssues(start, end, date).isEmpty()) {
                saving = true
                scope.launch {
                    try {
                        if (onSave(start, end, date)) onDismiss()
                    } finally {
                        saving = false
                    }
                }
            }
        }, Modifier.fillMaxWidth().testTag("save-cycle-dates"), enabled = !saving)
        JournalButton("Отмена", onDismiss, Modifier.fillMaxWidth(), enabled = !saving, kind = ButtonKind.TEXT)
    }
}

internal data class CompletionReward(val xp: Int, val stage: String?)

@Composable
internal fun ReadingCompletionScreen(book: BookDetails, cycle: BookReadingCycle,
    reward: CompletionReward? = null, onClose: () -> Unit) {
    FormPage("Прочтение завершено", onClose, modifier = Modifier.testTag("reading-completion")) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            JournalCover(book.title, book.author, book.id.value, Modifier.width(160.dp),
                painter = coverPainter(book.cover, book.coverKey))
            Text(book.title, style = JournalType.book, textAlign = TextAlign.Center)
            Text(book.author, style = JournalType.secondary, textAlign = TextAlign.Center)
        }
        val count = cycle.confirmed.value
        val pages = when {
            count == null -> "—"
            cycle.confirmed.explanation != null -> "Не менее ${formatCount(count)}"
            else -> formatCount(count)
        }
        JournalCard(Modifier.fillMaxWidth()) {
            Text("Подтверждённые страницы · $pages", style = JournalType.card)
            cycle.confirmed.explanation?.let { Text(it, style = JournalType.secondary) }
            val records = if (cycle.recordsUnavailable) "—" else formatCount(cycle.history.size)
            Text("Записи чтения · $records", style = JournalType.body)
            if (reward == null) {
                Text("XP · —", style = JournalType.body)
                Text("Награды · —", style = JournalType.body)
                Text("Начисления недоступны.", style = JournalType.secondary)
            } else {
                Text("За завершение · +${reward.xp} XP", style = JournalType.body)
                Text("Награды · ${reward.stage ?: "нет"}", style = JournalType.body)
            }
        }
        JournalButton("Закрыть", onClose, Modifier.fillMaxWidth().testTag("close-reading-completion"))
    }
}
