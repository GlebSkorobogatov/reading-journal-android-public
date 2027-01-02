package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.library.*

@Composable
internal fun TagField(catalog: List<LibraryTag>, selected: Set<LibraryTag>, apply: (Set<LibraryTag>) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (selected.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            selected.forEach { tag -> JournalChip(tag.label, true, { apply(selected - tag) }) }
        }
    }
    JournalButton("Выбрать теги", { open = true }, Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY)
    if (!open) return
    var query by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf((catalog + selected).distinctBy { it.id }) }
    var draft by remember { mutableStateOf(selected) }
    JournalSheet({ open = false }, showClose = false, fullyExpanded = true) {
        Text("Теги книги", Modifier.semantics { heading() }, style = JournalType.section)
        JournalField(query, { query = it }, "Поиск или новый тег", Modifier.testTag("tag-query"), singleLine = true)
        val label = query.tagLabel()
        if (choices.allows(label)) {
            JournalButton("Создать «$label»", {
                val id = generateSequence(1) { it + 1 }.map { "tag-$it" }.first { id -> choices.none { it.id == id } }
                val tag = LibraryTag(id, label)
                choices = choices + tag
                draft = draft + tag
                query = ""
            }, kind = ButtonKind.SECONDARY)
        }
        if (choices.isEmpty()) Text("Тегов пока нет")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            choices.filter { it.label.contains(label, ignoreCase = true) }.forEach { tag ->
                JournalChip(tag.label, tag in draft, {
                    draft = if (tag in draft) draft - tag else draft + tag
                }, Modifier.testTag("pick-${tag.id}"))
            }
        }
        JournalButton("Применить", { apply(draft); open = false }, Modifier.fillMaxWidth())
        JournalButton("Отмена", { open = false }, kind = ButtonKind.TEXT)
    }
}

@Composable
internal fun ManageTags(state: LibraryState, additional: Map<ru.gleb.readingjournal.ui.overview.BookId, Set<String>>, action: (LibraryAction) -> Unit, back: () -> Unit) {
    var rename by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val counts = remember(state.books, additional) {
        (state.books.associate { it.id to it.tagIds } + additional).values.flatten().groupingBy { it }.eachCount()
    }
    fun count(tag: LibraryTag) = booksCount(counts[tag.id] ?: 0)
    FormPage("Управление тегами", back, Modifier.testTag("manage-tags")) {
        if (state.tags.isEmpty()) Text("Тегов пока нет")
        state.tags.forEach { tag ->
            HorizontalDivider(color = LocalJournalColors.current.outlineStrong)
            Text(tag.label, Modifier.semantics { heading() }, style = JournalType.card)
            Text(count(tag), Modifier.testTag("count-${tag.id}"), style = JournalType.secondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                JournalButton("Переименовать", { rename = tag.id }, Modifier.testTag("rename-${tag.id}"), kind = ButtonKind.TEXT)
                JournalButton("Удалить", { deleting = tag.id }, Modifier.testTag("remove-${tag.id}"), kind = ButtonKind.DANGER)
            }
        }
    }
    state.tags.find { it.id == rename }?.let { tag ->
        var name by rememberSaveable(tag.id) { mutableStateOf(tag.label) }
        val error = when {
            name.isBlank() -> "Введите название"
            !state.tags.allows(name, tag.id) -> "Такой тег уже есть"
            else -> null
        }
        JournalSheet({ rename = null }, showClose = false, fullyExpanded = true) {
            Text("Переименовать тег", style = JournalType.section)
            JournalField(name, { name = it }, "Название тега", Modifier.testTag("tag-name"), error, singleLine = true)
            JournalButton("Сохранить", {
                action(LibraryAction.RenameTag(tag.id, name))
                rename = null
            }, enabled = error == null)
            JournalButton("Отмена", { rename = null }, kind = ButtonKind.TEXT)
        }
    }
    state.tags.find { it.id == deleting }?.let { tag ->
        JournalDialog("Удалить тег «${tag.label}»?",
            "Связано с тегом — ${count(tag)}. Тег исчезнет у всех книг. Книги и записи сохранятся.",
            { deleting = null }, "Удалить тег", {
                action(LibraryAction.DeleteTag(tag.id))
                deleting = null
            }, "Отмена")
    }
}
