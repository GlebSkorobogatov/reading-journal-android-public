package ru.gleb.readingjournal.ui.overview

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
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
import ru.gleb.readingjournal.ui.designsystem.coverPainter
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.R
import ru.gleb.readingjournal.ui.designsystem.*

const val ReadingSubtitle = "Не количество страниц, а глубина понимания."

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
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
    val bottomObstruction = with(LocalDensity.current) { chrome.bottom.roundToPx() }
    val defaultFocusScroll = LocalBringIntoViewSpec.current
    val focusScroll = remember(defaultFocusScroll, bottomObstruction) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                defaultFocusScroll.calculateScrollDistance(
                    offset, size, (containerSize - bottomObstruction).coerceAtLeast(0f),
                )
        }
    }
    val scope = rememberCoroutineScope()
    val lastBookKey = state.books.lastOrNull()?.id?.value
    val canReorder = state.pins.size > 1
    var editingOrder by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(canReorder) { if (!canReorder) editingOrder = false }
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
        LazyColumn(
            Modifier.chromeScroll().fillMaxSize().testTag("reading-feed").semantics {
                // Show-on-screen can request zero movement when the target is behind the island.
                scrollBy { _, delta ->
                    val canScroll = when {
                        delta > 0f -> scroll.canScrollForward
                        delta < 0f -> scroll.canScrollBackward
                        else -> scroll.lastCardRevealOffset(lastBookKey) > 0f
                    }
                    if (canScroll) {
                        scope.launch {
                            if (delta != 0f) scroll.animateScrollBy(delta)
                            if (delta >= 0f) {
                                val remaining = scroll.lastCardRevealOffset(lastBookKey)
                                if (remaining > 0f) scroll.animateScrollBy(remaining)
                            }
                        }
                    }
                    canScroll
                }
            },
            state = scroll,
            contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = chrome.top, bottom = chrome.bottom),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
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
                // The card's popup menu scrolls in its own window.
                CompositionLocalProvider(LocalBringIntoViewSpec provides defaultFocusScroll) {
                    ReadingCard(book, state.pins.indexOf(book.id), state.pins.lastIndex, canReorder && editingOrder,
                        onOpenBook = { onOpenBook(book.id) },
                        onRecord = { onRecord(book.id, book.cycleId) },
                        onTogglePin = { onTogglePin(book.id) },
                        onMovePin = { direction -> onMovePin(book.id, direction) })
                }
            }
        }
    }
}

private fun LazyListState.lastCardRevealOffset(lastBookKey: String?): Float {
    val layout = layoutInfo
    val card = layout.visibleItemsInfo.lastOrNull() ?: return 0f
    // A tall card cannot fit between the islands. Once its lower actions have entered the
    // viewport, reveal those actions too, without jumping over the body of a very long card.
    val clearEnd = layout.viewportEndOffset - layout.afterContentPadding
    if (card.key != lastBookKey || card.offset + card.size / 2 > clearEnd ||
        card.offset + card.size > layout.viewportEndOffset + layout.afterContentPadding
    ) return 0f
    return (card.offset + card.size - clearEnd).coerceAtLeast(0).toFloat()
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
                        painter = coverPainter(book.cover, book.coverKey))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(book.title, Modifier.semantics { heading() }, style = JournalType.card)
                        Text(book.author, style = JournalType.secondary, color = colors.textSecondary)
                        JournalStatus(book.status)
                    }
                }
            }
            ReadingPinMenu(book, pinned, onTogglePin, Modifier.align(Alignment.TopEnd))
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
    Box(modifier) {
        // The bottom padding reserves a gap for the menu while the button keeps its own touch target.
        JournalIconButton("Действия книги «${book.title}»", { expanded = true },
            Modifier.padding(bottom = Space.xs).testTag("pin-menu-${book.id.value}")) {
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
