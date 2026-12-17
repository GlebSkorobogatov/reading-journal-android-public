package ru.gleb.readingjournal.ui.forms

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun BookForm(
    original: BookDraft,
    draft: BookDraft,
    editing: Boolean,
    onChange: (BookDraft) -> Unit,
    onPreview: (Int) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    tags: List<ru.gleb.readingjournal.ui.library.LibraryTag> = emptyList(),
    stableKey: String = "new-book",
    today: () -> LocalDate = { LocalDate.now() },
    pickCover: (() -> Unit)? = null,
    readOnlyHistory: Boolean = false,
    coverChoices: List<Pair<Int, String>> = emptyList(),
) {
    var extras by rememberSaveable { mutableStateOf(editing && original.hasExtras) }
    var history by rememberSaveable { mutableStateOf(true) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    val owner = LocalLifecycleOwner.current
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(owner, window) {
        // On Android 8 clearing focus alone can refocus the first editable field.
        // Give the viewport initial input focus without adding a TalkBack stop.
        owner.lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        snapshotFlow { window.isWindowFocused }.first { it }
        initialFocus.requestFocus()
        keyboard?.hide()
    }
    val dirty = draft != original
    val leave = {
        focus.clearFocus()
        keyboard?.hide()
        if (dirty) discarding = true else onBack()
    }
    val lifecycle by owner.lifecycle.currentStateAsState()
    BackHandler(enabled = dirty && lifecycle == Lifecycle.State.RESUMED, onBack = leave)

    val storedInitial = original.initial.toIntOrNull().takeIf { editing && readOnlyHistory }
    val errors = if (attempted) validateDraft(draft, today(), storedInitial) else emptyMap()
    val scroll = rememberScrollState()
    val targets = remember { FormField.entries.associateWith { BringIntoViewRequester() } }
    var invalidSubmit by remember { mutableIntStateOf(0) }
    LaunchedEffect(invalidSubmit) {
        if (invalidSubmit == 0) return@LaunchedEffect
        val field = FormField.entries.firstOrNull { it in errors } ?: return@LaunchedEffect
        // Wait for supporting text and the newly expanded date section to be laid out.
        // A date editor can exceed the viewport. Start at its heading and error.
        withFrameNanos { }
        targets.getValue(field).bringIntoView(Rect(0f, 0f, 1f, scroll.viewportSize.toFloat()))
    }
    FormPage(if (editing) "Редактировать книгу" else "Добавить книгу", leave,
        Modifier.testTag("book-form").focusRequester(initialFocus).focusTarget(),
        scroll = scroll) {
        BookCoverEditor(draft, stableKey, onPreview, onRemove = {
            onChange(draft.copy(cover = null, coverKey = null, selectedCover = null))
        }, pickCover = pickCover, coverChoices = coverChoices)
        JournalField(draft.title, { onChange(draft.copy(title = it)) }, "Название книги",
            Modifier.testTag("form-title").bringIntoViewRequester(targets.getValue(FormField.TITLE)),
            errorMessage = errors[FormField.TITLE], keyboardOptions = nextField)
        JournalField(draft.author, { onChange(draft.copy(author = it)) }, "Автор",
            Modifier.testTag("form-author").bringIntoViewRequester(targets.getValue(FormField.AUTHOR)),
            errorMessage = errors[FormField.AUTHOR], keyboardOptions = nextField)
        PageFields(draft, onChange, errors, targets)
        Text("Начальная страница задаёт начальный рубеж и опору чтения, но не подтверждает предыдущие страницы",
            style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
        StatusField(draft.status, editing, errors[FormField.STATUS],
            Modifier.bringIntoViewRequester(targets.getValue(FormField.STATUS))) {
            focus.clearFocus()
            keyboard?.hide()
            if (it == ReadingStatus.COMPLETE && draft.status != it) history = true
            onChange(draft.copy(status = it))
        }
        if (draft.historical) {
            Disclosure("История прочтения", history, "form-history") { history = !history }
            if (history && readOnlyHistory) {
                Text("Начало чтения · ${draft.start.label}")
                Text("Завершение чтения · ${draft.end.label}")
                Text("Даты можно изменить на вкладке «Чтение» в карточке книги.", style = JournalType.secondary)
            } else if (history) {
                Text("Обе даты необязательны. Даты сами по себе не подтверждают прочитанные страницы.",
                    style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
                DateEditor("Дата начала чтения", draft.start, { onChange(draft.copy(start = it)) },
                    errors[FormField.START], "start", Modifier.bringIntoViewRequester(targets.getValue(FormField.START)), today())
                DateEditor("Дата завершения чтения", draft.end, { onChange(draft.copy(end = it)) },
                    errors[FormField.END], "end", Modifier.bringIntoViewRequester(targets.getValue(FormField.END)), today())
            }
        }
        TagField(tags, draft.tags) { onChange(draft.copy(tags = it)) }
        Disclosure("Дополнительные сведения", extras, "form-extras") { extras = !extras }
        if (extras) ExtraFields(draft, onChange)
        JournalButton(if (editing) "Сохранить изменения" else "Добавить книгу", {
            focus.clearFocus()
            keyboard?.hide()
            attempted = true
            val issues = validateDraft(draft, today(), storedInitial)
            if (FormField.START in issues || FormField.END in issues) history = true
            if (issues.isEmpty()) onSave() else invalidSubmit++
        }, Modifier.fillMaxWidth().testTag("form-save"))
    }
    if (discarding) {
        JournalDialog("Несохранённые изменения", "Если выйти сейчас, изменения в форме будут потеряны.",
            onDismiss = { discarding = false }, dismissLabel = "Продолжить редактирование",
            confirmLabel = "Выйти без сохранения", onConfirm = {
                discarding = false
                onBack()
            })
    }
}

private val nextField = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next)

@Composable
private fun PageFields(
    draft: BookDraft,
    onChange: (BookDraft) -> Unit,
    errors: Map<FormField, String>,
    targets: Map<FormField, BringIntoViewRequester>,
) {
    val totalLabel = "Всего страниц"
    val initialLabel = "Начальная страница"
    val pages: @Composable (Modifier) -> Unit = {
        JournalField(draft.pages, { value -> onChange(draft.copy(pages = value)) }, totalLabel,
            it.testTag("form-pages").bringIntoViewRequester(targets.getValue(FormField.PAGES)),
            errorMessage = errors[FormField.PAGES], singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
    }
    val initial: @Composable (Modifier) -> Unit = {
        JournalField(draft.initial, { value -> onChange(draft.copy(initial = value)) }, initialLabel,
            it.testTag("form-initial").bringIntoViewRequester(targets.getValue(FormField.INITIAL)),
            errorMessage = errors[FormField.INITIAL], singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done))
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val padding = with(density) { Space.lg.roundToPx() * 2 }
        val totalWidth = measurer.measure(totalLabel, JournalType.body).size.width + padding
        val initialWidth = measurer.measure(initialLabel, JournalType.body).size.width + padding
        val rowWidth = totalWidth + initialWidth + with(density) { Space.md.roundToPx() }
        if (density.fontScale <= 1f && rowWidth <= constraints.maxWidth) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                pages(Modifier.weight(totalWidth.toFloat()))
                initial(Modifier.weight(initialWidth.toFloat()))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                pages(Modifier)
                initial(Modifier)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusField(
    status: ReadingStatus?,
    editing: Boolean,
    message: String?,
    modifier: Modifier,
    onSelect: (ReadingStatus) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text("Статус", Modifier.semantics { heading() }, style = JournalType.card)
        if (editing) {
            status?.let { JournalStatus(it) }
        } else {
            FlowRow(Modifier.selectableGroup().semantics { if (message != null) error(message) },
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                listOf(ReadingStatus.WANTED, ReadingStatus.READING, ReadingStatus.COMPLETE, ReadingStatus.DEFERRED)
                    .forEach { option ->
                        JournalChip(option.label, option == status, { onSelect(option) },
                            Modifier.testTag("status-${option.name}"), role = Role.RadioButton)
                    }
            }
            if (message != null) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = JournalType.secondary, color = LocalJournalColors.current.error)
        }
    }
}

@Composable
private fun Disclosure(label: String, expanded: Boolean, tag: String, onToggle: () -> Unit) {
    val focus = LocalFocusManager.current
    HorizontalDivider(color = LocalJournalColors.current.outline)
    Row(Modifier.fillMaxWidth().heightIn(min = Metric.touch).testTag(tag).semantics {
        heading()
        stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто"
    }.clickable(role = Role.Button, onClickLabel = if (expanded) "Свернуть" else "Развернуть") {
        focus.clearFocus()
        onToggle()
    },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(label, Modifier.weight(1f), style = JournalType.section)
        Box(Modifier.rotate(if (expanded) -90f else 90f)) { LineIcon("Вперёд") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtraFields(draft: BookDraft, onChange: (BookDraft) -> Unit) {
    Text("Формат", Modifier.semantics { heading() }, style = JournalType.card)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        BookFormat.entries.forEach { option ->
            JournalChip(option.label, option == draft.format, { onChange(draft.copy(format = option)) },
                Modifier.testTag("format-${option.name}"), role = Role.RadioButton)
        }
    }
    JournalField(draft.publisher, { onChange(draft.copy(publisher = it)) }, "Издательство",
        Modifier.testTag("form-publisher"), keyboardOptions = nextField)
    JournalField(draft.publicationYear, { onChange(draft.copy(publicationYear = it)) }, "Год издания",
        Modifier.testTag("form-year"), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
    JournalField(draft.translator, { onChange(draft.copy(translator = it)) }, "Переводчик",
        Modifier.testTag("form-translator"), keyboardOptions = nextField)
    JournalField(draft.isbn, { onChange(draft.copy(isbn = it)) }, "ISBN",
        Modifier.testTag("form-isbn"), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
    JournalField(draft.edition, { onChange(draft.copy(edition = it)) }, "Издание / редакция",
        Modifier.testTag("form-edition"), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
}
