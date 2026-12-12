package ru.gleb.readingjournal.ui.overview

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import ru.gleb.readingjournal.R
import ru.gleb.readingjournal.ui.designsystem.*

const val ReadingSubtitle = "Не количество страниц, а глубина понимания."

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CurrentlyReading(
    state: CurrentlyReadingUi,
    scroll: LazyListState,
    onOpenBook: (BookId) -> Unit,
    onRecord: (BookId, CycleId) -> Unit,
    onTogglePin: (BookId) -> Unit,
    onMovePin: (BookId, Direction) -> Unit,
) {
    val chrome = LocalChromeObstruction.current
    val canReorder = state.pins.size > 1
    var editingOrder by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(canReorder) { if (!canReorder) editingOrder = false }
    LazyColumn(Modifier.chromeScroll().fillMaxSize().testTag("reading-feed"), state = scroll,
        contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = chrome.top, bottom = chrome.bottom),
        verticalArrangement = Arrangement.spacedBy(Space.md)) {
        item(key = "subtitle") {
            Text(ReadingSubtitle, Modifier.testTag("reading-subtitle"), style = JournalType.secondary,
                color = LocalJournalColors.current.textSecondary)
            if (canReorder) {
                JournalButton(if (editingOrder) "Готово" else "Изменить порядок",
                    { editingOrder = !editingOrder }, Modifier.testTag("pin-order-toggle"), kind = ButtonKind.TEXT)
            }
        }
        if (state.books.isEmpty()) {
            item(key = "empty") {
                JournalEmpty("Нет активных книг", "Здесь появятся книги со статусом «Читаю».",
                    Modifier.fillMaxWidth().testTag("reading-empty"))
            }
        }
        items(state.books, key = { it.id.value }) { book ->
            ReadingCard(book, state.pins.indexOf(book.id), state.pins.lastIndex, canReorder && editingOrder,
                onOpenBook = { onOpenBook(book.id) },
                onRecord = { onRecord(book.id, book.cycleId) },
                onTogglePin = { onTogglePin(book.id) },
                onMovePin = { direction -> onMovePin(book.id, direction) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadingCard(
    book: ReadingBook,
    pinIndex: Int,
    lastPin: Int,
    editingOrder: Boolean,
    onOpenBook: () -> Unit,
    onRecord: () -> Unit,
    onTogglePin: () -> Unit,
    onMovePin: (Direction) -> Unit,
) {
    val colors = LocalJournalColors.current
    val id = book.id.value
    val pinned = pinIndex >= 0
    JournalCard(Modifier.fillMaxWidth().testTag("book-$id")) {
        Box {
            Column(Modifier.fillMaxWidth().padding(end = Metric.touch),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (pinned) Text("Закреплена · ${pinIndex + 1}", Modifier.testTag("pin-position-$id"),
                    style = JournalType.caption, color = colors.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    JournalCover(book.title, book.author, id, Modifier.width(72.dp).testTag("cover-$id"),
                        painter = book.cover?.let { painterResource(it) })
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(book.title, Modifier.semantics { heading() }, style = JournalType.card)
                        Text(book.author, style = JournalType.secondary, color = colors.textSecondary)
                        JournalStatus(book.status)
                    }
                }
            }
            ReadingPinMenu(book, pinned, onTogglePin, Modifier.matchParentSize())
        }
        val progress = ReachedProgress(book.reachedPage, book.totalPages)
        JournalProgress(
            progress.fraction,
            progress.percent,
            if (progress.percent != null) "Рубеж ${progress.reached} / ${progress.pages} стр." else "Достигнутый рубеж",
            Modifier.testTag("reached-$id"),
        )
        ConfirmedPagesIndicator(book.confirmedPages, Modifier.testTag("confirmed-$id"))
        JournalButton("Записать чтение", onRecord, Modifier.fillMaxWidth().testTag("record-$id"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            JournalButton("Открыть книгу", onOpenBook, Modifier.testTag("open-$id"), kind = ButtonKind.TEXT)
            if (pinned && editingOrder) {
                JournalButton("Выше", { onMovePin(Direction.PREVIOUS) }, Modifier.testTag("pin-up-$id"),
                    enabled = pinIndex > 0, kind = ButtonKind.TEXT)
                JournalButton("Ниже", { onMovePin(Direction.NEXT) }, Modifier.testTag("pin-down-$id"),
                    enabled = pinIndex < lastPin, kind = ButtonKind.TEXT)
            }
        }
    }
}

@Composable
private fun ReadingPinMenu(book: ReadingBook, pinned: Boolean, onTogglePin: () -> Unit, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.TopEnd) {
        // Use the full header height as the menu anchor so a wrapped title stays clear.
        Box(Modifier.width(Metric.touch).fillMaxHeight()) {
            JournalIconButton("Действия книги «${book.title}»", { expanded = true },
                Modifier.testTag("pin-menu-${book.id.value}")) {
                LineIcon("Действия книги")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(if (pinned) "Открепить книгу" else "Закрепить книгу") },
                    onClick = {
                        expanded = false
                        onTogglePin()
                    },
                )
            }
        }
    }
}

@Composable
internal fun ConfirmedPagesIndicator(quantity: QuantityUi, modifier: Modifier = Modifier) {
    val colors = LocalJournalColors.current
    val count = quantity.value
    val minimum = count != null && quantity.explanation != null
    val value = count?.let(::formatCount) ?: "—"
    val spoken = if (count == null) "значение неизвестно" else {
        val unit = plural(count, "страница", "страницы", "страниц")
        (if (minimum) "не менее " else "") + "$value $unit"
    }
    val caption = if (minimum) "Подтверждённые страницы · минимум" else "Подтверждённые страницы"
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val valueWidth = measurer.measure(value, style = JournalType.number).size.width
    val captionWidth = measurer.measure(caption, style = JournalType.caption).size.width
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = listOfNotNull("Подтверждённые страницы текущего цикла, $spoken",
            quantity.explanation).joinToString(". ")
    }) {
        val inline = with(density) {
            Metric.compactIcon.roundToPx() + Space.xs.roundToPx() + valueWidth + Space.sm.roundToPx() +
                captionWidth <= constraints.maxWidth
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            val captionText: @Composable (Modifier) -> Unit = {
                Text(caption, it, style = JournalType.caption, color = colors.textSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_closed_book), contentDescription = null,
                    modifier = Modifier.size(Metric.compactIcon), tint = colors.accent)
                Spacer(Modifier.width(Space.xs))
                // Use the same width for drawing and Compose's semantic text remeasurement.
                val valueSize = if (inline) Modifier.width(with(density) { valueWidth.toDp() }) else Modifier.weight(1f)
                Text(value, valueSize, style = JournalType.number, color = colors.accent)
                if (inline) {
                    Spacer(Modifier.width(Space.sm))
                    captionText(Modifier.weight(1f))
                }
            }
            if (!inline) captionText(Modifier.fillMaxWidth())
            quantity.explanation?.let {
                Text(it, style = JournalType.caption, color = colors.textSecondary)
            }
        }
    }
}
