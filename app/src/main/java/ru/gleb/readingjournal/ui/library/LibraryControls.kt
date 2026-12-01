package ru.gleb.readingjournal.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.abs
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun LibrarySearch(
    query: String,
    onSearch: (String) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
        LibraryField(query, onSearch, "Название или автор", "library-search", Modifier.weight(1f),
            canClear = true)
        val colors = LocalJournalColors.current
        Surface(color = colors.surface, shape = JournalShape.control, border = BorderStroke(Metric.border, colors.outline)) {
            JournalIconButton("Добавить книгу", onAdd) { LibraryIcon(LibraryGlyph.ADD) }
        }
    }
}

@Composable
private fun LibraryField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    canClear: Boolean = false,
) {
    val editor = remember { TextFieldState(value) }
    val onEdit by rememberUpdatedState(onChange)
    LaunchedEffect(editor) {
        snapshotFlow { editor.text.toString() }.collect { onEdit(it) }
    }
    val colors = LocalJournalColors.current
    OutlinedTextField(
        state = editor,
        modifier = modifier.testTag(tag).heightIn(min = Metric.touch),
        label = { Text(label, style = JournalType.secondary) },
        shape = JournalShape.control,
        textStyle = JournalType.body,
        lineLimits = TextFieldLineLimits.SingleLine,
        // State-based fields can restore focus without starting a software keyboard.
        keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
        trailingIcon = if (canClear && editor.text.isNotEmpty()) {
            {
                JournalIconButton("Очистить поиск", { editor.setTextAndPlaceCursorAtEnd("") }) {
                    LibraryIcon(LibraryGlyph.CLEAR)
                }
            }
        } else null,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.accent, unfocusedBorderColor = colors.outlineStrong,
            focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface,
        ),
    )
}

@Composable
internal fun LibraryStatuses(status: ReadingStatus?, onStatus: (ReadingStatus?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("library-statuses").keepStatusSwipes()
            .horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        (listOf(null) + ReadingStatus.entries).forEach { option ->
            JournalChip(option?.label ?: "Все", status == option, { onStatus(option) },
                Modifier.testTag("library-status-${option?.name ?: "ALL"}"))
        }
    }
}

private val statusScrollBoundary = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(available.x, 0f)
}

/** The strip owns horizontal swipes even when it has reached either end. */
private fun Modifier.keepStatusSwipes() = nestedScroll(statusScrollBoundary).pointerInput(Unit) {
    awaitEachGesture {
        val start = awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == start.id }
                ?: return@awaitEachGesture
            if (!change.pressed || change.isConsumed) return@awaitEachGesture
            val delta = change.position - start.position
            if (maxOf(abs(delta.x), abs(delta.y)) <= viewConfiguration.touchSlop) continue
            if (abs(delta.x) <= abs(delta.y)) return@awaitEachGesture
            // The scrollable child gets the Main pass first. At an edge its unused drag
            // would otherwise reach the horizontal root pager further up the same pass.
            change.consume()
            while (true) {
                val next = awaitPointerEvent().changes.firstOrNull { it.id == start.id }
                    ?: return@awaitEachGesture
                if (!next.pressed) return@awaitEachGesture
                next.consume()
            }
        }
    }
}

@Composable
internal fun LibraryToolbar(
    state: LibraryState,
    onAction: (LibraryAction) -> Unit,
    onLayout: (LibraryLayout) -> Unit,
    onManageTags: () -> Unit,
) {
    val colors = LocalJournalColors.current
    val tags = state.filters.tags
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val count = if (state.filters.active) filteredBooksCount(state.visibleBooks.size, state.books.size)
                else booksCount(state.books.size)
            Text(count, Modifier.testTag("library-count").padding(vertical = Space.sm),
                color = colors.textSecondary, style = JournalType.secondary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    JournalIconButton("Теги", { onAction(LibraryAction.OpenTags) }, Modifier.semantics {
                        stateDescription = when {
                            tags.withoutTags -> "Активен фильтр «Без тегов»"
                            tags.activeCount > 0 -> "Выбрано тегов: ${tags.activeCount}"
                            else -> "Фильтр не выбран"
                        }
                    }) {
                        Box {
                            LibraryIcon(LibraryGlyph.TAG, tags.activeCount > 0)
                            if (tags.activeCount > 0) {
                                Text(tags.activeCount.toString(), Modifier.align(Alignment.TopEnd)
                                    .offset(x = Space.md, y = -Space.sm)
                                    .background(colors.accentSoft, JournalShape.capsule)
                                    .padding(horizontal = Space.xs).testTag("library-tag-count"),
                                    color = colors.onAccentSoft, style = JournalType.caption)
                            }
                        }
                    }
                    val menu = state.menu as? LibraryMenu.Tags
                    if (menu != null) LibraryPopup("Фильтр по тегам", { onAction(LibraryAction.CloseMenu) },
                        confirmation = "Показать ${booksCount(filterBooks(state.books, state.filters.copy(tags = menu.draft)).size, accusative = true)}",
                        onApply = { onAction(LibraryAction.ApplyMenu) }) {
                        LibraryField(menu.query, { onAction(LibraryAction.SearchTags(it)) },
                            "Поиск тегов", "library-tag-search", Modifier.fillMaxWidth())
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            JournalChip("Без тегов", menu.draft.withoutTags, { onAction(LibraryAction.ToggleWithoutTags) })
                            LibraryFixtures.tags.filter { it.label.contains(menu.query.trim(), ignoreCase = true) }
                                .forEach { tag ->
                                    JournalChip(tag.label, tag.id in menu.draft.ids, { onAction(LibraryAction.ToggleTag(tag.id)) })
                                }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            TagMatch.entries.forEach { option ->
                                JournalChip(option.label, menu.draft.match == option,
                                    { onAction(LibraryAction.MatchTags(option)) }, enabled = !menu.draft.withoutTags)
                            }
                        }
                        FlowRow {
                            JournalButton("Сбросить выбор", { onAction(LibraryAction.ResetTags) }, kind = ButtonKind.TEXT)
                            JournalButton("Управление тегами", onManageTags, kind = ButtonKind.TEXT)
                        }
                    }
                }
                Box {
                    JournalIconButton("Сортировка", { onAction(LibraryAction.OpenSort) },
                        Modifier.semantics { stateDescription = state.sort.key.label }) { LibraryIcon(LibraryGlyph.SORT) }
                    val menu = state.menu as? LibraryMenu.Sort
                    if (menu != null) LibraryPopup("Сортировка книг", { onAction(LibraryAction.CloseMenu) },
                        confirmation = "Применить", onApply = { onAction(LibraryAction.ApplyMenu) }) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            LibrarySortKey.entries.forEach { key ->
                                JournalChip(key.label, menu.draft.key == key, { onAction(LibraryAction.SortBy(key)) })
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            SortDirection.entries.forEach { direction ->
                                JournalChip(direction.label, menu.draft.direction == direction,
                                    { onAction(LibraryAction.Direction(direction)) },
                                    enabled = menu.draft.key != LibrarySortKey.MANUAL)
                            }
                        }
                    }
                }
                LibraryLayout.entries.forEach { layout ->
                    val selected = layout == state.layout
                    JournalIconButton(layout.label, { onLayout(layout) }, Modifier.semantics { this.selected = selected }) {
                        LibraryIcon(if (layout == LibraryLayout.GRID) LibraryGlyph.GRID else LibraryGlyph.LIST, selected)
                    }
                }
            }
        }
        if (state.sort.key == LibrarySortKey.MANUAL && state.filters.active) {
            Text("Для перестановки сбрось поиск и фильтры", style = JournalType.caption, color = colors.textSecondary)
        }
        if (state.filters.active && (state.books.isEmpty() || state.visibleBooks.isNotEmpty())) {
            JournalButton("Сбросить всё", { onAction(LibraryAction.ResetAll) }, kind = ButtonKind.TEXT)
        }
    }
}

internal data class LibraryPopupSpace(val width: androidx.compose.ui.unit.Dp, val height: androidx.compose.ui.unit.Dp)
internal val LocalLibraryPopupSpace = androidx.compose.runtime.staticCompositionLocalOf {
    LibraryPopupSpace(320.dp, 400.dp)
}

@Composable
private fun LibraryPopup(
    title: String,
    onDismiss: () -> Unit,
    confirmation: String,
    onApply: () -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val space = LocalLibraryPopupSpace.current
    val top = WindowInsets.safeDrawing.getTop(density)
    val keyboard = WindowInsets.ime.getBottom(density)
    val navigation = WindowInsets.navigationBars.getBottom(density)
    // JournalChrome already applies IME padding to the viewport containing this anchor.
    val bottom = with(density) { space.height.roundToPx() } - (navigation - keyboard).coerceAtLeast(0)
    val margin = with(density) { Space.sm.roundToPx() }
    val positioner = remember(top, bottom, margin) { LibraryPopupPosition(top, bottom, margin) }
    val colors = LocalJournalColors.current
    val usableHeight = with(density) { (bottom - top - 2 * margin).toDp() }.coerceAtLeast(Metric.touch)
    Popup(positioner, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val keyboard = LocalSoftwareKeyboardController.current
        Surface(
            modifier = Modifier.width(minOf(380.dp, (space.width - Space.lg).coerceAtLeast(1.dp)))
                .heightIn(max = minOf(520.dp, usableHeight)).testTag("library-popup"),
            shape = JournalShape.control,
            color = colors.surface,
            border = BorderStroke(Metric.border, colors.outline),
            shadowElevation = Space.sm,
        ) {
            Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                val scroll = rememberScrollState()
                // The body can scroll independently of the confirmation, including with the IME open.
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    Text(title, Modifier.semantics { heading() }, style = JournalType.section)
                    body()
                }
                JournalButton(confirmation, { keyboard?.hide(); onApply() }, Modifier.fillMaxWidth())
            }
        }
    }
}

private class LibraryPopupPosition(val top: Int, val bottom: Int, val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val width = popupContentSize.width
        val height = popupContentSize.height
        val maxX = (windowSize.width - width - margin).coerceAtLeast(margin)
        val maxY = (minOf(windowSize.height, bottom) - height - margin).coerceAtLeast(top + margin)
        val end = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - width else anchorBounds.left
        val below = anchorBounds.bottom + margin
        val above = anchorBounds.top - height - margin
        val y = when {
            below <= maxY -> below
            above >= top + margin -> above
            else -> anchorBounds.top
        }.coerceIn(top + margin, maxY)
        return IntOffset(end.coerceIn(margin, maxX), y)
    }
}

internal enum class LibraryGlyph { ADD, CLEAR, TAG, SORT, GRID, LIST, SEARCH }

@Composable
internal fun LibraryIcon(glyph: LibraryGlyph, active: Boolean = false) {
    val color = if (active) LocalJournalColors.current.accent else LocalContentColor.current
    Canvas(Modifier.size(Metric.icon)) {
        val unit = size.width / 24f
        val outline = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(unit, unit, pivot = Offset.Zero) {
            val path = Path()
            fun line(x: Float, y: Float, a: Float, b: Float) {
                path.moveTo(x, y)
                path.lineTo(a, b)
            }
            when (glyph) {
                LibraryGlyph.ADD -> { line(5f, 12f, 19f, 12f); line(12f, 5f, 12f, 19f) }
                LibraryGlyph.CLEAR -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
                LibraryGlyph.SEARCH -> {
                    drawCircle(color, 6f, Offset(10f, 10f), style = outline)
                    line(14.5f, 14.5f, 20f, 20f)
                }
                LibraryGlyph.TAG -> {
                    path.moveTo(4f, 4f); path.lineTo(11f, 4f); path.lineTo(21f, 14f)
                    path.lineTo(14f, 21f); path.lineTo(4f, 11f); path.close()
                    drawCircle(color, 1f, Offset(8f, 8f), style = outline)
                }
                LibraryGlyph.SORT -> {
                    line(4f, 6f, 19f, 6f); line(4f, 12f, 14f, 12f); line(4f, 18f, 9f, 18f)
                }
                LibraryGlyph.GRID -> {
                    for (y in listOf(4f, 14f)) for (x in listOf(4f, 14f)) {
                        path.addRect(androidx.compose.ui.geometry.Rect(x, y, x + 6f, y + 6f))
                    }
                }
                LibraryGlyph.LIST -> {
                    for (y in listOf(5f, 12f, 19f)) {
                        drawCircle(color, 1f, Offset(4.5f, y))
                        line(9f, y, 20f, y)
                    }
                }
            }
            drawPath(path, color, style = outline)
        }
    }
}
