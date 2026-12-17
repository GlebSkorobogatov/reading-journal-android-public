package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun BookCoverEditor(draft: BookDraft, stableKey: String, onPreview: (Int) -> Unit, onRemove: () -> Unit,
    pickCover: (() -> Unit)? = null, coverChoices: List<Pair<Int, String>> = emptyList(),
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val choose = {
        focus.clearFocus()
        if (pickCover != null) pickCover() else choosing = true
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
        JournalCover(draft.title, draft.author, stableKey, Modifier.width(72.dp).testTag("form-cover"),
            painter = draft.selectedCover?.let { androidx.compose.ui.graphics.painter.BitmapPainter(it.preview) }
                ?: coverPainter(draft.cover, draft.coverKey))
        if (draft.cover == null && draft.coverKey == null && draft.selectedCover == null) {
            JournalButton("Добавить обложку", choose, Modifier.testTag("cover-add"), kind = ButtonKind.SECONDARY)
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Обложка", style = JournalType.card)
                coverChoices.firstOrNull { it.first == draft.cover }?.let { (_, name) ->
                    Text(name, style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
                }
            }
            CoverMenu(choose, onRemove)
        }
    }
    if (choosing && pickCover == null) {
        JournalSheet(onDismiss = { choosing = false }) {
            Text("Обложки", Modifier.semantics { heading() }, style = JournalType.section)
            coverChoices.forEachIndexed { index, (id, name) ->
                Row(Modifier.fillMaxWidth().clip(JournalShape.control).testTag("cover-select-$index")
                    .clickable(role = Role.Button, onClickLabel = "Открыть предпросмотр") {
                        choosing = false
                        onPreview(id)
                    }.padding(Space.sm),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    JournalCover(name, "", name, Modifier.width(56.dp).clearAndSetSemantics {},
                        painterResource(id))
                    Text(name, Modifier.weight(1f), style = JournalType.card)
                    LineIcon("Вперёд")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoverMenu(onReplace: () -> Unit, onRemove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // As in ReadingPinMenu, only the button and its small gap define the popup anchor.
    Box {
        JournalIconButton("Действия с обложкой", {
            focus.clearFocus()
            keyboard?.hide()
            expanded = true
        }, Modifier.padding(bottom = Space.xs).testTag("cover-menu")) {
            LineIcon("Действия книги")
        }
        // Let the button settle in the available window before measuring the popup.
        DropdownMenu(expanded = expanded && !WindowInsets.isImeVisible, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Заменить обложку") }, onClick = {
                expanded = false
                onReplace()
            })
            DropdownMenuItem(text = { Text("Удалить обложку", color = LocalJournalColors.current.error) }, onClick = {
                expanded = false
                onRemove()
            })
        }
    }
}
