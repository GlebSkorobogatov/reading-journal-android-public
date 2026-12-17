package ru.gleb.readingjournal.ui.notes

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.designsystem.*

private const val ControlsKey = "notes-controls"

internal class NotesFeedState(
    val query: MutableState<String>,
    val filter: MutableState<String?>,
    val oldestFirst: MutableState<Boolean>,
    val expanded: MutableState<List<String>>,
    val deleting: MutableState<String?>,
    private val returnKey: MutableState<String?>,
    private val returnIndex: MutableIntState,
    private val returnOffset: MutableIntState,
) {
    fun visible(rows: List<NoteRow>) = filterNotes(rows, query.value,
        filter.value?.let(NoteKind::valueOf), oldestFirst.value)

    fun toggle(key: String) {
        expanded.value = if (key in expanded.value) expanded.value - key else expanded.value + key
    }

    fun rememberReturn(list: LazyListState) {
        val index = list.firstVisibleItemIndex
        returnIndex.intValue = index
        returnOffset.intValue = list.firstVisibleItemScrollOffset
        returnKey.value = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key as? String
    }

    fun restoreReturn(list: LazyListState, rows: List<NoteRow>) {
        val anchor = returnKey.value ?: return
        val rowIndex = rows.indexOfFirst { it.key == anchor }
        val index = when {
            anchor == ControlsKey -> 0
            rowIndex >= 0 -> rowIndex + 1
            else -> returnIndex.intValue.coerceIn(0, rows.size)
        }
        list.requestScrollToItem(index, returnOffset.intValue)
        returnKey.value = null
    }
}

private val ExpandedNotesSaver = listSaver<List<String>, String>(save = { it }, restore = { it.toList() })

@Composable
internal fun rememberNotesFeedState(): NotesFeedState {
    val query = rememberSaveable { mutableStateOf("") }
    val filter = rememberSaveable { mutableStateOf<String?>(null) }
    val oldest = rememberSaveable { mutableStateOf(false) }
    val expanded = rememberSaveable(stateSaver = ExpandedNotesSaver) { mutableStateOf(emptyList<String>()) }
    val delete = rememberSaveable { mutableStateOf<String?>(null) }
    val anchor = rememberSaveable { mutableStateOf<String?>(null) }
    val index = rememberSaveable { mutableIntStateOf(0) }
    val offset = rememberSaveable { mutableIntStateOf(0) }
    return remember { NotesFeedState(query, filter, oldest, expanded, delete, anchor, index, offset) }
}

@Composable
internal fun RestoreNotesPosition(
    state: NotesFeedState,
    list: LazyListState,
    rows: List<NoteRow>,
    active: Boolean,
) {
    LaunchedEffect(active, rows) {
        if (active) state.restoreReturn(list, rows)
    }
}

@Composable
internal fun NoteCreationButtons(cycle: BookReadingCycle?, onEdit: (NoteTarget) -> Unit) {
    val focus = LocalFocusManager.current
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.xs).testTag("notes-create"),
        horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        NoteKind.entries.forEach { kind ->
            JournalButton(kind.label, {
                focus.clearFocus()
                onEdit(NoteTarget(kind, if (kind == NoteKind.REVIEW) cycle?.id?.value else null))
            }, Modifier.testTag("note-create-${kind.name.lowercase()}"),
                enabled = kind != NoteKind.REVIEW || cycle != null, kind = ButtonKind.SECONDARY)
        }
    }
}

internal fun LazyListScope.notesFeedItems(
    rows: List<NoteRow>,
    state: NotesFeedState,
    list: LazyListState,
    library: Boolean = false,
    onEdit: (NoteRow) -> Unit,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    item(ControlsKey) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            extra()
            NotesControls(state, list, library)
        }
    }
    if (rows.isEmpty()) item("notes-empty") {
        val constrained = state.query.value.isNotBlank() || state.filter.value != null
        JournalEmpty(if (constrained) "Записи не найдены" else "Записей пока нет",
            if (constrained) "Измените запрос или тип записи." else
                if (library) "Заметки, цитаты и отзывы из книг появятся здесь." else "Добавьте заметку, цитату или отзыв.")
    }
    items(rows, key = NoteRow::key) { row ->
        NoteCard(row, library, row.key in state.expanded.value, { state.toggle(row.key) },
            { onEdit(row) }, { state.deleting.value = row.key })
    }
}

@Composable
private fun NotesControls(state: NotesFeedState, list: LazyListState, library: Boolean) {
    JournalField(state.query.value, {
        state.query.value = it
        list.requestScrollToItem(0)
    }, if (library) "Поиск по тексту в библиотеке" else "Поиск по тексту в книге",
        Modifier.testTag("notes-query"), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), singleLine = true)
    var menu by remember { mutableStateOf(false) }
    val selected = state.filter.value?.let(NoteKind::valueOf)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Box {
            JournalButton(selected?.plural ?: "Все типы", { menu = true },
                Modifier.testTag("notes-type"), kind = ButtonKind.SECONDARY)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                containerColor = LocalJournalColors.current.surface) {
                (listOf(null) + NoteKind.entries).forEach { kind ->
                    DropdownMenuItem(text = { Text(kind?.plural ?: "Все типы") }, onClick = {
                        menu = false
                        state.filter.value = kind?.name
                        list.requestScrollToItem(0)
                    }, modifier = Modifier.testTag("notes-filter-${kind?.name?.lowercase() ?: "all"}").semantics {
                        if (selected == kind) stateDescription = "Выбрано"
                    })
                }
            }
        }
        JournalButton(if (state.oldestFirst.value) "Сначала старые" else "Сначала новые", {
            state.oldestFirst.value = !state.oldestFirst.value
            list.requestScrollToItem(0)
        }, Modifier.testTag("notes-order"), kind = ButtonKind.SECONDARY)
    }
}

private val noteDate = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru-RU"))

@Composable
private fun NoteCard(
    row: NoteRow,
    showBook: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalJournalColors.current
    val quote = row.target.kind == NoteKind.QUOTE
    val text = row.excerpt?.text
    val rating = row.cycle?.ratingLabel()
    val secondary = buildList {
        row.cycle?.let { add(it.label) }
        row.excerpt?.page?.let { add("Страница $it") }
        if (row.date != Instant.EPOCH) add(row.date.atZone(ZoneId.systemDefault()).format(noteDate))
    }.joinToString(" · ")
    Surface(Modifier.fillMaxWidth().testTag("note-card-${row.key}"), shape = JournalShape.card,
        color = if (quote) colors.surfaceMuted else colors.surface,
        border = BorderStroke(Metric.border, colors.outline)) {
        val quoteRule = if (quote) Modifier.drawBehind {
            val x = Space.xs.toPx()
            drawLine(colors.accent, Offset(x, Space.md.toPx()), Offset(x, size.height - Space.md.toPx()),
                Metric.focusBorder.toPx())
        } else Modifier
        Row(Modifier.then(quoteRule).padding(start = Space.lg, end = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            val textAction = if (text == null) Modifier else Modifier
                .clickable(onClickLabel = if (expanded) "Свернуть текст" else "Развернуть текст",
                    role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (expanded) "Текст развёрнут" else "Предпросмотр" }
            Column(Modifier.weight(1f).then(textAction).testTag("note-text-${row.key}")
                .padding(vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(row.target.kind.label, style = JournalType.card, modifier = Modifier.semantics { heading() })
                if (showBook) Text("${row.bookTitle} · ${row.bookAuthor}",
                    style = JournalType.secondary, color = colors.textSecondary)
                if (secondary.isNotEmpty()) Text(secondary, style = JournalType.caption, color = colors.textSecondary)
                if (rating != null) Text("Оценка · $rating", style = JournalType.secondary, color = colors.textSecondary)
                if (text != null) Text(text, style = if (quote) JournalType.literary else JournalType.body,
                    maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            }
            NoteMenu(row.key, text, onEdit, onDelete)
        }
    }
}

@Composable
private fun NoteMenu(key: String, text: String?, onEdit: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Box {
        JournalIconButton("Действия с записью", { open = true }, Modifier.testTag("note-menu-$key")) {
            Text("…", style = JournalType.section)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false },
            containerColor = LocalJournalColors.current.surface) {
            DropdownMenuItem(text = { Text("Редактировать") }, onClick = { open = false; onEdit() },
                modifier = Modifier.testTag("note-edit"))
            DropdownMenuItem(text = { Text("Скопировать текст") }, enabled = text != null, onClick = {
                open = false
                if (text != null) scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Запись", text))) }
            }, modifier = Modifier.testTag("note-copy"))
            DropdownMenuItem(text = { Text("Удалить") }, onClick = { open = false; onDelete() },
                modifier = Modifier.testTag("note-delete"))
        }
    }
}

@Composable
internal fun ConfirmNoteDeletion(rows: List<NoteRow>, state: NotesFeedState, onDelete: suspend (NoteRow) -> Boolean) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    if (pending) return
    val row = rows.firstOrNull { it.key == state.deleting.value } ?: return
    val ratingOnly = row.excerpt == null
    val message = when {
        ratingOnly -> "Оценка будет удалена из итогов цикла."
        row.cycle?.ratingLabel() != null -> "Текст отзыва будет удалён. Оценка останется в итогах цикла."
        else -> "Запись будет удалена из ленты."
    }
    JournalDialog(if (ratingOnly) "Удалить оценку?" else "Удалить запись?", message,
        onDismiss = { state.deleting.value = null }, confirmLabel = "Удалить", onConfirm = {
            if (!pending) {
                pending = true
                scope.launch {
                    try {
                        if (onDelete(row)) state.deleting.value = null
                    } finally {
                        pending = false
                    }
                }
            }
        }, dismissLabel = "Отмена")
}

@Composable
internal fun LibraryNotes(
    rows: List<NoteRow>,
    active: Boolean,
    onBack: () -> Unit,
    onEdit: (NoteRow) -> Unit,
    onDelete: suspend (NoteRow) -> Boolean,
) {
    val state = rememberNotesFeedState()
    val list = rememberLazyListState()
    val visible = state.visible(rows)
    RestoreNotesPosition(state, list, visible, active)
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("library-notes")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            JournalIslandAction("Назад", onBack)
            Text("Записи библиотеки", Modifier.semantics { heading() }, style = JournalType.screen)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("library-notes-list"),
            state = list, contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            notesFeedItems(visible, state, list, library = true, onEdit = { note ->
                focus.clearFocus()
                state.rememberReturn(list)
                onEdit(note)
            })
        }
    }
    ConfirmNoteDeletion(rows, state, onDelete)
}
