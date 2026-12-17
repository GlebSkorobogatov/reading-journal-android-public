package ru.gleb.readingjournal.ui.book

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import java.time.LocalDate
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.DayCalendar
import ru.gleb.readingjournal.ui.forms.FormPage
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.overview.formatCount

@Composable
internal fun ReadingRecordForm(
    book: BookDetails,
    cycle: BookReadingCycle,
    rangeInput: Boolean,
    original: BookReadingSample?,
    today: () -> LocalDate,
    onClose: () -> Unit,
    onSave: (ReadingRecordDraft, LocalDate) -> Boolean,
    rangeTitle: String? = null,
    saving: Boolean = false,
) {
    val focus = LocalFocusManager.current
    val range = rangeInput || original != null
    val title = when {
        original != null -> "Изменить запись"
        range -> rangeTitle ?: "Отметить прочитанным"
        else -> "Записать чтение"
    }
    var page by rememberSaveable { mutableStateOf("") }
    var first by rememberSaveable { mutableStateOf(original?.range?.first?.toString().orEmpty()) }
    var last by rememberSaveable { mutableStateOf(original?.range?.last?.toString().orEmpty()) }
    var date by rememberSaveable { mutableStateOf((original?.date ?: today()).recordDateInput()) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var cannotSave by rememberSaveable { mutableStateOf(false) }
    val draft = ReadingRecordDraft(date, page, first, last)
    val errors = if (submitted) draft.validate(today(), cycle, range, original).errors else emptyMap()
    FormPage(title, { if (!saving) onClose() }, Modifier.testTag("record-destination-${book.id.value}-${cycle.id.value}")) {
        ReadingRecordContext(book, cycle)
        val numberKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next)
        if (range) {
            JournalField(first, { first = it }, "Первая страница", Modifier.testTag("reading-record-first"),
                errors[RecordField.FIRST], keyboardOptions = numberKeyboard, singleLine = true, enabled = !saving)
            JournalField(last, { last = it }, "Последняя страница", Modifier.testTag("reading-record-last"),
                errors[RecordField.LAST], keyboardOptions = numberKeyboard, singleLine = true, enabled = !saving)
        } else {
            JournalField(page, { page = it }, "Текущая страница", Modifier.testTag("reading-record-page"),
                errors[RecordField.PAGE], keyboardOptions = numberKeyboard, singleLine = true, enabled = !saving)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            JournalField(date, { date = it }, "Дата чтения", Modifier.weight(1f).testTag("reading-record-date"),
                errors[RecordField.DATE], singleLine = true, enabled = !saving)
            JournalIconButton("Выбрать дату в календаре", {
                focus.clearFocus()
                calendar = true
            }, enabled = !saving, modifier = Modifier.padding(top = Space.xs).testTag("reading-record-calendar")) {
                LineIcon("Календарь")
            }
        }
        if (cannotSave) RecordFeedback("Запись недоступна. Вернитесь к циклу чтения.")
        JournalButton("Сохранить", {
            submitted = true
            cannotSave = false
            val day = today()
            if (draft.validate(day, cycle, range, original).input != null) {
                focus.clearFocus()
                cannotSave = !onSave(draft, day)
            }
        }, Modifier.fillMaxWidth().testTag("save-reading-record"), enabled = !saving)
        JournalButton("Отмена", onClose, Modifier.fillMaxWidth().testTag("cancel-reading-record"),
            enabled = !saving, kind = ButtonKind.TEXT)
    }
    if (calendar) {
        JournalSheet(onDismiss = { calendar = false }, fullyExpanded = true) {
            Text("Дата чтения", Modifier.semantics { heading() }, style = JournalType.section)
            val currentDay = today()
            DayCalendar(draft.exactDate()?.takeIf { it <= currentDay }, "reading-record-picker", currentDay) { day ->
                date = day.recordDateInput()
                calendar = false
            }
        }
    }
}

@Composable
internal fun ReadingMapScreen(
    book: BookDetails,
    cycle: BookReadingCycle,
    onMark: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val colors = LocalJournalColors.current
    val total = cycle.progress.pages
    val confirmed = cycle.confirmedRanges ?: remember(cycle.history) { confirmedSpans(cycle.history) }
    val spans = remember(confirmed, total) { readingMapSpans(confirmed, total) }
    FormPage("Карта прочтения", onBack, Modifier.testTag("reading-map")) {
        ReadingRecordContext(book, cycle)
        Text("Достигнутый рубеж · ${cycle.progress.label}", style = JournalType.body)
        val mappedCount = confirmed.sumOf { it.last - it.first + 1 }
        Text("Подтверждённые страницы по карте · ${formatCount(mappedCount)}",
            Modifier.testTag("reading-map-confirmed"), style = JournalType.body)
        cycle.confirmed.explanation?.let { Text(it, style = JournalType.secondary) }
        if (onMark != null) {
            JournalButton("Отметить прочитанным", onMark, Modifier.fillMaxWidth().testTag("reading-map-mark"))
        }
        if (total != null) ReadingMapTrack(spans, colors.outlineStrong)
        if (total == null) Text("Объём книги неизвестен", style = JournalType.secondary)
        if (spans.isEmpty()) Text("Подтверждённых диапазонов пока нет", style = JournalType.secondary)
        spans.forEach { ReadingMapRange(it) }
    }
}

@Composable
internal fun ReadingMapTrack(spans: List<ReadingMapSpan>, unconfirmed: Color) {
    if (spans.isEmpty()) return
    val accent = LocalJournalColors.current.accent
    Row(Modifier.fillMaxWidth().height(Space.sm).clip(JournalShape.capsule)) {
        spans.forEach { span ->
            Box(Modifier.weight((span.range.last - span.range.first + 1).toFloat())
                .height(Space.sm).background(if (span.confirmed) accent else unconfirmed))
        }
    }
}

@Composable
internal fun ReadingMapRange(span: ReadingMapSpan) {
    val colors = LocalJournalColors.current
    val label = if (span.confirmed) "Прочитано" else "Не подтверждено"
    Row(Modifier.fillMaxWidth().testTag("reading-map-${span.range.first}-${span.range.last}"),
        horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Top) {
        Text(span.range.recordLabel(), Modifier.weight(1f), style = JournalType.body)
        Text(label, Modifier.weight(1f), style = JournalType.secondary,
            color = if (span.confirmed) colors.accent else colors.textSecondary)
    }
}

@Composable
internal fun ReadingRecordDetails(
    entry: BookReadingSample,
    unknownContribution: String,
    onClose: () -> Unit,
    onEdit: () -> Unit,
    onDelete: suspend () -> Boolean,
) {
    val scope = rememberCoroutineScope()
    var deleting by remember(entry.id) { mutableStateOf(false) }
    var confirming by rememberSaveable(entry.id) { mutableStateOf(false) }
    var failed by rememberSaveable(entry.id) { mutableStateOf(false) }
    JournalSheet(onClose, fullyExpanded = true) {
        Text("Запись чтения", Modifier.semantics { heading() }, style = JournalType.section)
        Text(entry.date.dateLabel(), Modifier.testTag("reading-record-detail-date"), style = JournalType.card)
        Text("Страницы ${entry.range.recordLabel()}", Modifier.testTag("reading-record-detail-range"),
            style = JournalType.body)
        val count = entry.pageCount
        Text(if (count == null) unknownContribution
            else "Вклад записи · ${formatCount(count)} стр.", style = JournalType.secondary)
        if (failed) RecordFeedback("Не удалось удалить запись.")
        JournalButton("Изменить", onEdit, Modifier.fillMaxWidth().testTag("edit-reading-record"), enabled = !deleting)
        JournalButton("Удалить", { confirming = true }, Modifier.fillMaxWidth().testTag("delete-reading-record"),
            enabled = !deleting, kind = ButtonKind.DANGER)
    }
    if (confirming) {
        JournalDialog("Удалить запись чтения?", "Из этого цикла будет удалена запись за ${entry.date.dateLabel()} " +
            "(стр. ${entry.range.recordLabel()}). Страницы, подтверждённые другими записями, останутся на карте.",
            onDismiss = { confirming = false }, confirmLabel = "Удалить запись", onConfirm = {
                if (confirming && !deleting) {
                    confirming = false
                    deleting = true
                    scope.launch {
                        try { failed = !onDelete() } finally { deleting = false }
                    }
                }
            }, dismissLabel = "Отмена")
    }
}

@Composable
private fun ReadingRecordContext(book: BookDetails, cycle: BookReadingCycle) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(book.title, style = JournalType.card)
        Text("${book.author} · ${cycle.label}", style = JournalType.secondary)
    }
}

@Composable
private fun RecordFeedback(text: String) {
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = LocalJournalColors.current.error, style = JournalType.secondary)
}

internal fun IntRange.recordLabel() = if (first == last) "$first" else "$first–$last"
