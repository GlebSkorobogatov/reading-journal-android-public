package ru.gleb.readingjournal.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import ru.gleb.readingjournal.ui.designsystem.coverPainter
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.overview.BookId
import kotlin.math.roundToInt

private const val BookKey = "library-book-"
private const val HeaderCount = 3

@Composable
internal fun LibraryScreen(
    state: LibraryState,
    scroll: LazyGridState,
    onAction: (LibraryAction) -> Unit,
    onOpenBook: (BookId) -> Unit,
    onAdd: () -> Unit,
    onManageTags: () -> Unit,
    onSearchNotes: (() -> Unit)? = null,
) {
    val colors = LocalJournalColors.current
    val chrome = LocalChromeObstruction.current
    val focus = LocalFocusManager.current
    val accessibility = LocalAccessibilityManager.current
    val undo = state.undoOrder
    LaunchedEffect(undo, accessibility) {
        if (undo != null) {
            val timeout = accessibility?.calculateRecommendedTimeoutMillis(
                5_000L, containsText = true, containsControls = true,
            ) ?: 5_000L
            delay(timeout)
            onAction(LibraryAction.DismissUndo)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("library-screen")) {
        val popupSpace = LibraryPopupSpace(maxWidth, maxHeight)
        val fontScale = LocalDensity.current.fontScale
        val grid = state.layout == LibraryLayout.GRID
        val columnWidth = (if (fontScale > 1.3f) 128.dp * fontScale else 134.dp)
        val columns = if (grid) {
            ((maxWidth - Space.lg * 2 + Space.md) / (columnWidth + Space.md)).toInt().coerceIn(1, 6)
        } else 1
        val books = state.visibleBooks
        val bookLookup = remember(books) { books.associateBy { bookKey(it.id) } }
        val latestAction by rememberUpdatedState(onAction)
        val latestBooks by rememberUpdatedState(bookLookup)
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val edge = with(LocalDensity.current) { 72.dp.toPx() }
        var drag by remember { mutableStateOf<LibraryDrag?>(null) }
        val draggingKey = drag?.id
        LaunchedEffect(draggingKey, scroll) {
            if (draggingKey == null) return@LaunchedEffect
            scroll.scroll(MutatePriority.UserInput) {
                var previous = withFrameNanos { it }
                while (true) {
                    val time = withFrameNanos { it }
                    val current = drag ?: break
                    val height = scroll.layoutInfo.viewportSize.height.toFloat()
                    val fromStart = ((edge - current.pointer.y) / edge).coerceIn(0f, 1f)
                    val fromEnd = ((current.pointer.y - height + edge) / edge).coerceIn(0f, 1f)
                    val seconds = ((time - previous) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    previous = time
                    if (fromStart > 0f || fromEnd > 0f) {
                        scrollBy((fromEnd - fromStart) * edge * 16 * seconds)
                    }
                    val landed = targetAt(scroll, current.pointer, rtl)
                    if (landed != null && landed != current.target) drag = current.copy(target = landed)
                }
            }
        }
        val reorderModifier = if (state.canReorder) Modifier.pointerInput(scroll, rtl, state.scrollReset) {
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val item = scroll.layoutInfo.visibleItemsInfo.firstOrNull {
                        it.key in latestBooks && itemBounds(scroll, it, rtl).contains(down.position)
                    } ?: return@awaitEachGesture
                    val book = latestBooks[item.key] ?: return@awaitEachGesture
                    val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                    val bounds = itemBounds(scroll, item, rtl)
                    drag = LibraryDrag(book.id, held.position, held.position - bounds.topLeft,
                        item.size.width, item.key as String)
                    // Once the long press is recognized, own the movement before the
                    // vertical grid or the horizontal pager can claim either axis.
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes
                            .firstOrNull { it.id == held.id } ?: break
                        if (change.isConsumed) break
                        val current = drag ?: break
                        if (change.changedToUp()) {
                            change.consume()
                            val destination = latestBooks[current.target]?.id
                            if (destination != null) latestAction(LibraryAction.Move(current.id, destination))
                            break
                        }
                        if (change.position != change.previousPosition) {
                            change.consume()
                            val pointer = change.position
                            drag = current.copy(pointer = pointer,
                                target = targetAt(scroll, pointer, rtl) ?: current.target)
                        }
                    }
                    drag = null
                }
            } finally {
                drag = null
            }
        } else Modifier

        CompositionLocalProvider(LocalLibraryPopupSpace provides popupSpace) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = scroll,
                modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = Space.lg)
                    .then(reorderModifier).chromeScroll().testTag("library-scroll"),
                contentPadding = PaddingValues(bottom = chrome.bottom + Space.lg),
                horizontalArrangement = Arrangement.spacedBy(Space.md),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                item(key = "library-header-search", span = { GridItemSpan(maxLineSpan) }) {
                    key(state.searchReset) {
                        LibrarySearch(state.filters.query, { onAction(LibraryAction.Search(it)) },
                            { focus.clearFocus(); onAdd() }, Modifier.fillMaxWidth().padding(top = chrome.top + Space.lg))
                    }
                }
                item(key = "library-header-status", span = { GridItemSpan(maxLineSpan) }) {
                    LibraryStatuses(state.filters.status, { onAction(LibraryAction.Status(it)) })
                }
                item(key = "library-header-toolbar", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (onSearchNotes != null) JournalButton("Поиск по записям", {
                            focus.clearFocus()
                            onSearchNotes()
                        }, Modifier.testTag("library-search-notes"), kind = ButtonKind.SECONDARY)
                        LibraryToolbar(state, onAction, onLayout = { layout ->
                            if (layout != state.layout) {
                                val first = scroll.firstVisibleItemIndex
                                if (first < HeaderCount) {
                                    // The headers are shared by both layouts. Keeping the partly visible
                                    // header keeps the first book in view without moving the toolbar.
                                    scroll.requestScrollToItem(first, scroll.firstVisibleItemScrollOffset)
                                } else {
                                    val firstBook = scroll.layoutInfo.visibleItemsInfo.firstOrNull {
                                        it.key in bookLookup && it.offset.y + it.size.height > 0
                                    }
                                    val index = books.indexOfFirst { bookKey(it.id) == firstBook?.key }
                                    if (index >= 0) scroll.requestScrollToItem(HeaderCount + index)
                                }
                                onAction(LibraryAction.Layout(layout))
                            }
                        }, onManageTags = {
                            onAction(LibraryAction.CloseMenu)
                            focus.clearFocus()
                            onManageTags()
                        })
                    }
                }
                if (books.isEmpty()) {
                    item(key = "library-empty", span = { GridItemSpan(maxLineSpan) }) {
                        EmptyLibrary(state.books.isEmpty(), onAdd, { onAction(LibraryAction.ResetAll) })
                    }
                }
                items(books, key = { bookKey(it.id) }) { book ->
                    val index = if (state.canReorder) books.indexOf(book) else -1
                    val moveActions = if (index < 0) emptyList() else buildList {
                        listOf(-1 to "Переместить раньше", 1 to "Переместить позже").forEach { (offset, label) ->
                            val target = books.getOrNull(index + offset)?.id
                            if (target != null) add(CustomAccessibilityAction(label) {
                                onAction(LibraryAction.Move(book.id, target))
                                true
                            })
                        }
                    }
                    LibraryCard(book, grid, fontScale <= 1.3f, draggingKey == book.id,
                        drag?.target == bookKey(book.id), moveActions,
                        onOpen = {
                            if (drag == null) {
                                focus.clearFocus()
                                onOpenBook(book.id)
                            }
                        })
                }
            }
        }
        val dragged = drag
        val draggedBook = dragged?.let { bookLookup[bookKey(it.id)] }
        if (dragged != null && draggedBook != null) {
            val width = with(LocalDensity.current) { dragged.width.toDp() }
            Box(Modifier.absoluteOffset {
                val held = dragged.pointer - dragged.grabOffset
                IntOffset(held.x.roundToInt() + Space.lg.roundToPx(), held.y.roundToInt())
            }.width(width).zIndex(1f).clearAndSetSemantics {}) {
                LibraryCard(draggedBook, grid, fontScale <= 1.3f, dragging = false, target = true,
                    moveActions = emptyList())
            }
        }
        if (undo != null) {
            Surface(Modifier.align(Alignment.BottomCenter).padding(horizontal = Space.lg)
                .padding(bottom = chrome.bottom + Space.sm).imePadding()
                .testTag("library-undo").zIndex(1f),
                shape = JournalShape.control, color = colors.surface, shadowElevation = Space.sm,
                border = BorderStroke(Metric.border, colors.outline)) {
                FlowRow(Modifier.padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text("Порядок изменён", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = JournalType.secondary)
                    JournalButton("Отменить", { onAction(LibraryAction.Undo) }, kind = ButtonKind.TEXT)
                }
            }
        }
    }
}

private fun bookKey(id: BookId) = BookKey + id.value

private data class LibraryDrag(
    val id: BookId,
    val pointer: Offset,
    val grabOffset: Offset,
    val width: Int,
    val target: String,
)

private fun itemBounds(scroll: LazyGridState, item: LazyGridItemInfo, rtl: Boolean): Rect {
    val offset = item.offset
    val x = if (rtl) scroll.layoutInfo.viewportSize.width - offset.x - item.size.width else offset.x
    return Rect(Offset(x.toFloat(), offset.y.toFloat()), Size(item.size.width.toFloat(), item.size.height.toFloat()))
}

private fun targetAt(scroll: LazyGridState, pointer: Offset, rtl: Boolean): String? {
    val layout = scroll.layoutInfo
    val items = layout.visibleItemsInfo.filter { (it.key as? String)?.startsWith(BookKey) == true }
    val direct = items.firstOrNull { itemBounds(scroll, it, rtl).contains(pointer) }
    if (direct != null) return direct.key as String
    // Allow a drop in the 12 dp space between cards and during the edge scroll.
    if (items.isEmpty() || pointer.y < itemBounds(scroll, items.first(), rtl).top && !scroll.canScrollBackward) return null
    return items.minByOrNull {
        val area = itemBounds(scroll, it, rtl)
        val x = pointer.x - pointer.x.coerceIn(area.left, area.right)
        val y = pointer.y - pointer.y.coerceIn(area.top, area.bottom)
        x * x + y * y
    }?.key as? String
}

@Composable
private fun LibraryCard(
    book: LibraryBook,
    grid: Boolean,
    compactText: Boolean,
    dragging: Boolean,
    target: Boolean,
    moveActions: List<CustomAccessibilityAction>,
    onOpen: (() -> Unit)? = null,
) {
    val colors = LocalJournalColors.current
    Surface(
        modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (dragging) 0.45f else 1f }
            .then(if (onOpen == null) Modifier else Modifier.clip(JournalShape.card)
                .testTag(bookKey(book.id)).semantics {
                    customActions = moveActions
                    if (dragging) stateDescription = "Перемещается"
                    else if (target) stateDescription = "Место вставки"
                }.clickable(role = Role.Button, onClickLabel = "Открыть книгу", onClick = onOpen)),
        shape = JournalShape.card,
        color = if (target && !dragging) colors.accentSoft else colors.surface,
        border = BorderStroke(Metric.border, if (target || dragging) colors.accent else colors.outline),
    ) {
        if (grid) {
            Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm),
                horizontalAlignment = Alignment.CenterHorizontally) {
                LibraryCover(book, Modifier.widthIn(max = 216.dp).fillMaxWidth())
                BookDetails(book, fixedLines = compactText, modifier = Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                LibraryCover(book, Modifier.width(60.dp))
                BookDetails(book, fixedLines = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LibraryCover(book: LibraryBook, modifier: Modifier) {
    JournalCover(book.title, book.author, book.id.value, modifier,
        painter = coverPainter(book.cover, book.coverKey))
}

@Composable
private fun BookDetails(book: LibraryBook, fixedLines: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalJournalColors.current
    val regularScale = LocalDensity.current.fontScale <= 1.3f
    val rating = book.rating?.let {
        val formatter = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("ru-RU")) }
        "☆ ${formatter.format(it)}"
    } ?: "Без оценки"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(book.title, style = JournalType.card, minLines = if (fixedLines) 3 else 1,
            maxLines = if (regularScale) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        Text(book.author, color = colors.textSecondary, style = JournalType.secondary,
            minLines = if (fixedLines) 2 else 1, maxLines = if (regularScale) 2 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis)
        JournalStatus(book.status)
        val progress = book.progress
        if (progress == null) {
            Text(book.reachedProgress.label, style = JournalType.secondary, color = colors.textSecondary)
        } else {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${book.reached} / ${book.pages}", style = JournalType.secondary, color = colors.textSecondary)
                Text("${book.percent}%", style = JournalType.secondary, color = colors.textSecondary)
            }
            Box(Modifier.fillMaxWidth().height(Metric.progress).clip(JournalShape.capsule)
                .background(colors.progressTrack).semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                    stateDescription = "Достигнутый рубеж ${book.percent}%"
                }) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.accent))
            }
        }
        Text(rating, Modifier.semantics {
            if (book.rating != null) contentDescription = "Оценка ${rating.removePrefix("☆ ")}"
        }, style = JournalType.secondary, color = colors.textSecondary)
    }
}

@Composable
private fun EmptyLibrary(empty: Boolean, onAdd: () -> Unit, onReset: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = Space.xl),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (empty) EmptyBooksIllustration() else LibraryIcon(LibraryGlyph.SEARCH)
        JournalEmpty(if (empty) "Библиотека пуста" else "Книги не найдены",
            if (empty) "Добавь свою первую книгу" else "Попробуй изменить запрос или фильтры", centered = true)
        JournalButton(if (empty) "Добавить книгу" else "Сбросить всё", if (empty) onAdd else onReset)
    }
}

@Composable
private fun EmptyBooksIllustration() {
    val colors = LocalJournalColors.current
    Canvas(Modifier.size(116.dp, 80.dp)) {
        val unit = size.width / 116f
        fun book(left: Int, top: Int, width: Int, height: Int, spine: androidx.compose.ui.graphics.Color) {
            drawRoundRect(spine, Offset(left * unit, top * unit), Size(width * unit, height * unit),
                CornerRadius(4 * unit))
            drawRoundRect(colors.surface, Offset((left + 9) * unit, (top + 4) * unit),
                Size((width - 13) * unit, (height - 8) * unit), CornerRadius(2 * unit))
            for (y in listOf(top + 7, top + 10)) {
                drawLine(colors.outline, Offset((left + 13) * unit, y * unit),
                    Offset((left + width - 8) * unit, y * unit), strokeWidth = unit)
            }
        }
        drawOval(colors.surfaceMuted, Offset(3 * unit, 61 * unit), Size(110 * unit, 13 * unit))
        book(10, 48, 88, 18, colors.accent)
        book(26, 31, 76, 17, colors.outlineStrong)
        book(17, 15, 69, 16, colors.onAccentSoft)
    }
}
