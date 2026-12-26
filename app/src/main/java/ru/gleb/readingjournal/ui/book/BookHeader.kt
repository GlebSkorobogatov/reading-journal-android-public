package ru.gleb.readingjournal.ui.book

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import ru.gleb.readingjournal.ui.designsystem.coverPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.floor
import kotlin.math.roundToInt
import ru.gleb.readingjournal.ui.designsystem.*

internal class BookHeaderScroll(initialPosition: Float = 0f) {
    private var requestedPosition by mutableFloatStateOf(initialPosition)
    var maximum by mutableIntStateOf(0)
    val position: Float get() = requestedPosition.coerceAtMost(maximum.toFloat())
    val state = ScrollableState { delta ->
        val before = position
        val after = (before + delta).coerceIn(0f, maximum.toFloat())
        if (after != before) requestedPosition = after
        after - before
    }

    companion object {
        val Saver: Saver<BookHeaderScroll, Float> = Saver(
            save = { it.requestedPosition },
            restore = { BookHeaderScroll(it) },
        )
    }
}

private fun Modifier.headerViewport(scroll: BookHeaderScroll) = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
    val height = content.height.coerceAtMost(constraints.maxHeight)
    // A compact animation frame can temporarily have no overflow. Clamp placement while
    // leaving the requested position available when this tab's header expands again.
    scroll.maximum = content.height - height
    layout(content.width, height) {
        content.placeRelative(0, -scroll.position.roundToInt())
    }
}

@Composable
internal fun BookIslands(
    offset: Float,
    onBack: () -> Unit,
    onInformation: () -> Unit,
) {
    val visible = offset < .999f
    Row(Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
        val full = measurable.measure(constraints.copy(minHeight = 0))
        val hidden = (full.height * offset).roundToInt()
        layout(full.width, full.height - hidden) {
            full.placeRelativeWithLayer(0, -hidden) { alpha = islandAlpha(offset) }
        }
    }.padding(start = Space.lg, end = Space.lg, top = Space.sm),
        horizontalArrangement = Arrangement.SpaceBetween) {
        JournalIslandAction("Назад", onBack, Modifier.testTag("book-back"), shown = visible)
        JournalIslandAction("Информация о книге", onInformation, Modifier.testTag("book-information"), shown = visible)
    }
}

/**
 * One cover, title and progress track throughout the transformation. In portrait the title moves
 * across to the right before it rises alongside the cover, so the two never cross each other.
 */
@Composable
internal fun BookHeader(
    book: BookDetails,
    fraction: Float,
    maximumHeight: Dp,
    wideAndShort: Boolean,
    stackCompactProgress: Boolean,
    modifier: Modifier = Modifier,
    overflow: BookHeaderScroll? = null,
) {
    val fontScale = LocalDensity.current.fontScale
    val cover = coverPainter(book.cover, book.coverKey)
    val colors = LocalJournalColors.current
    val detailsRight = if (wideAndShort) 1f else (fraction * 2f).coerceAtMost(1f)
    val moveUp = if (wideAndShort) 1f else (fraction * 2f - 1f).coerceIn(0f, 1f)
    val metaVisibility = (1f - fraction * 2f).coerceIn(0f, 1f)
    val compactTitle = JournalType.book.copy(fontSize = JournalType.card.fontSize, lineHeight = JournalType.card.lineHeight)
    val titleStyle = lerp(JournalType.book, compactTitle, fraction)
    val titleMeasurer = rememberTextMeasurer()
    // The parent coordinates drags and flings with collapse and the current tab.
    val overflowViewport = if (overflow == null) Modifier else Modifier.headerViewport(overflow)
    Layout(
        modifier = modifier.fillMaxWidth().heightIn(max = maximumHeight).clipToBounds()
            .then(overflowViewport)
            .padding(horizontal = Space.lg).testTag("book-header"),
        content = {
            JournalCover(book.title, book.author, book.id.value, Modifier.testTag("book-cover"), cover,
                initialStyle = lerp(JournalType.book, compactTitle, fraction))
            Text(book.title, Modifier.testTag("book-title").semantics { heading() },
                style = titleStyle, maxLines = if (fraction == 1f) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start)
            Column(
                Modifier.drawWithContent {
                    if (metaVisibility > 0f) clipRect(bottom = size.height * metaVisibility) {
                        this@drawWithContent.drawContent()
                    }
                }.then(if (metaVisibility == 0f) Modifier.clearAndSetSemantics {} else Modifier)
                    .testTag("book-metadata"),
                horizontalAlignment = if (wideAndShort) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                if (metaVisibility > 0f) {
                    Text(book.author, style = JournalType.secondary, color = colors.textSecondary,
                        textAlign = if (wideAndShort) TextAlign.Start else TextAlign.Center)
                    JournalStatus(book.status)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(book.progress.label, Modifier.testTag("book-progress-label"),
                    color = colors.textPrimary, style = JournalType.secondary)
                JournalProgressTrack(book.progress.fraction, "Достигнутый рубеж",
                    Modifier.testTag("book-progress-track"), thickness = Metric.progress * (1f - fraction / 4))
            }
        },
    ) { slots, constraints ->
        val (coverSlot, titleSlot, metaSlot, progressSlot) = slots
        val width = constraints.maxWidth
        val height = minOf(constraints.maxHeight, maximumHeight.roundToPx())
        if (width <= 1 || height == 0) return@Layout layout(width, height) {}
        val gap = Space.md.roundToPx()
        val smallGap = Space.xs.roundToPx()
        val spaceForPortraitCover = if (wideAndShort) height else {
            // Reserve the expanded text before choosing the cover, especially for large fonts.
            val textConstraints = Constraints(maxWidth = width)
            val titleHeight = titleMeasurer.measure(book.title, style = JournalType.book,
                constraints = textConstraints).size.height
            val authorHeight = titleMeasurer.measure(book.author, style = JournalType.secondary,
                constraints = textConstraints).size.height
            val statusHeight = titleMeasurer.measure(book.status.label, style = JournalType.caption,
                constraints = Constraints(maxWidth = (width - gap * 2).coerceAtLeast(1))).size.height
            val progressHeight = titleMeasurer.measure(book.progress.label, style = JournalType.secondary,
                constraints = textConstraints).size.height + Metric.progress.roundToPx()
            (height - titleHeight - authorHeight - statusHeight - progressHeight - gap * 2 - smallGap * 7)
                .coerceAtLeast(48.dp.roundToPx())
        }
        val capByHeight = (height * when {
            wideAndShort -> 1f
            fontScale >= 1.5f -> .33f
            else -> .48f
        } * Metric.coverRatio).roundToInt()
        val screenCoverWidth = if (wideAndShort && fontScale >= 1.5f) 96.dp else 160.dp
        val largeCover = minOf(screenCoverWidth.roundToPx(), capByHeight, (width * .48f).toInt(),
            (spaceForPortraitCover * Metric.coverRatio).roundToInt()).coerceAtLeast(1)
        val tinyCover = minOf(largeCover, (if (stackCompactProgress) 32.dp else 40.dp).roundToPx())
        val coverWidth = lerp(largeCover, tinyCover, fraction)
        val coverHeight = (coverWidth / Metric.coverRatio).roundToInt()
        val coverX = if (wideAndShort) 0 else lerp((width - coverWidth) / 2, 0, detailsRight)
        val coverPlaceable = coverSlot.measure(Constraints.fixed(coverWidth, coverHeight))
        val titleRegionX = lerp(0, coverWidth + gap, detailsRight).coerceAtMost(width - 1)
        val detailsWidth = width - titleRegionX
        // The progress follows the title across before either rises in portrait. In a short
        // window a stacked track first drops below the cover, then widens to the left.
        val widen = (fraction * 2f - 1f).coerceIn(0f, 1f)
        val progressX = if (stackCompactProgress) {
            if (wideAndShort) lerp(titleRegionX, 0, widen) else 0
        } else titleRegionX
        val progressWidth = width - progressX
        val progress = progressSlot.measure(Constraints.fixedWidth(progressWidth))
        val detailsTop = if (wideAndShort) smallGap else lerp(coverHeight + gap, smallGap, moveUp)
        val expandedTitleWidth = if (wideAndShort) width - largeCover - gap else width
        val compactTitleWidth = width - tinyCover - gap
        val expandedTitleHeight = titleMeasurer.measure(book.title, style = JournalType.book,
            constraints = Constraints(maxWidth = expandedTitleWidth.coerceAtLeast(1))).size.height
        val compactTitleHeight = titleMeasurer.measure(book.title, style = compactTitle, maxLines = 2,
            constraints = Constraints(maxWidth = compactTitleWidth.coerceAtLeast(1))).size.height
        // Only the glyphs reflow. The band used to place the following content stays continuous.
        val titleBand = lerp(expandedTitleHeight, compactTitleHeight, fraction)
        val canOverflow = overflow != null && fraction < 1f
        val titleHeight = if (canOverflow) titleBand else
            minOf(titleBand, (height - detailsTop - progress.height - gap).coerceAtLeast(0))
        val title = titleSlot.measure(Constraints(maxWidth = detailsWidth, maxHeight = titleHeight))
        val authorTop = detailsTop + titleHeight + smallGap
        val metaLimit = if (canOverflow) Constraints.Infinity
            else (height - authorTop - progress.height - gap).coerceAtLeast(0)
        val meta = metaSlot.measure(Constraints(maxWidth = detailsWidth, maxHeight = metaLimit))
        val metaBottom = detailsTop + titleHeight + ((meta.height + smallGap) * metaVisibility).roundToInt()
        val preferredProgressTop = metaBottom + lerp(gap, smallGap, fraction)
        val progressTop = when {
            !stackCompactProgress -> preferredProgressTop
            !wideAndShort -> maxOf(preferredProgressTop, coverHeight + smallGap)
            else -> lerp(preferredProgressTop, maxOf(preferredProgressTop, coverHeight + smallGap),
                (fraction * 2f).coerceAtMost(1f))
        }
        val contentHeight = maxOf(coverHeight, progressTop + progress.height) + smallGap
        val titleX = titleRegionX + ((detailsWidth - title.width) * (1f - detailsRight) / 2).roundToInt()
        val metaX = titleRegionX + ((detailsWidth - meta.width) * (1f - detailsRight) / 2).roundToInt()
        layout(width, constraints.constrainHeight(contentHeight)) {
            coverPlaceable.placeRelative(coverX, 0)
            title.placeRelative(titleX, detailsTop)
            if (metaVisibility > 0f) meta.placeRelativeWithLayer(metaX, authorTop) { alpha = metaVisibility }
            progress.placeRelative(progressX, progressTop)
        }
    }
}

@Composable
internal fun BookTabs(position: () -> Float, selected: Int, onSelect: (Int) -> Unit) {
    val colors = LocalJournalColors.current
    val labelWidths = remember { BookTab.entries.map { mutableIntStateOf(0) } }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("book-tabs")) {
        val sector = maxWidth / BookTab.entries.size
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup()) {
            BookTab.entries.forEachIndexed { index, tab ->
                val active = selected == index
                Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = Metric.touch)
                    .testTag("book-tab-${tab.name.lowercase()}")
                    .selectable(active, role = Role.Tab, onClick = { onSelect(index) }),
                    contentAlignment = Alignment.Center) {
                    Text(tab.label, Modifier.padding(vertical = Space.sm), style = JournalType.button,
                        color = if (active) colors.accent else colors.textSecondary,
                        textAlign = TextAlign.Center, onTextLayout = {
                            labelWidths[index].intValue = (0 until it.lineCount).maxOfOrNull { line ->
                                (it.getLineRight(line) - it.getLineLeft(line)).roundToInt()
                            } ?: 0
                        })
                }
            }
        }
        val p = position().coerceIn(0f, BookTab.entries.lastIndex.toFloat())
        val from = floor(p).toInt()
        val to = (from + 1).coerceAtMost(BookTab.entries.lastIndex)
        val width = with(LocalDensity.current) {
            lerp(labelWidths[from].intValue, labelWidths[to].intValue, p - from).toDp()
        }.coerceAtLeast(1.dp).coerceAtMost(sector)
        Box(Modifier.align(Alignment.BottomStart).offset(x = sector * (p + .5f) - width / 2)
            .size(width, Metric.indicatorHeight).background(colors.accent).testTag("book-tab-indicator"))
    }
}
