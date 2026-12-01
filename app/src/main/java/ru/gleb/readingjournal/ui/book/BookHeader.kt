package ru.gleb.readingjournal.ui.book

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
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
) {
    val fontScale = LocalDensity.current.fontScale
    val cover = book.cover?.let { painterResource(it) }
    val colors = LocalJournalColors.current
    val detailsRight = if (wideAndShort) 1f else (fraction * 2f).coerceAtMost(1f)
    val moveUp = if (wideAndShort) 1f else (fraction * 2f - 1f).coerceIn(0f, 1f)
    val metaVisibility = (1f - fraction * 2f).coerceIn(0f, 1f)
    val centered = !wideAndShort && detailsRight < .65f
    val compact = fraction >= .92f
    val compactTitle = JournalType.book.copy(fontSize = JournalType.card.fontSize, lineHeight = JournalType.card.lineHeight)
    val titleStyle = lerp(JournalType.book, compactTitle, fraction)
    Layout(
        modifier = modifier.fillMaxWidth().heightIn(max = maximumHeight).clipToBounds()
            .padding(horizontal = Space.lg).testTag("book-header"),
        content = {
            JournalCover(book.title, book.author, book.id.value, Modifier.testTag("book-cover"), cover,
                initialStyle = lerp(JournalType.book, compactTitle, fraction))
            Text(book.title, Modifier.testTag("book-title").semantics { heading() },
                style = titleStyle, maxLines = if (compact) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis, textAlign = if (centered) TextAlign.Center else TextAlign.Start)
            Column(
                Modifier.drawWithContent {
                    if (metaVisibility > 0f) clipRect(bottom = size.height * metaVisibility) {
                        this@drawWithContent.drawContent()
                    }
                }.then(if (metaVisibility == 0f) Modifier.clearAndSetSemantics {} else Modifier)
                    .testTag("book-metadata"),
                horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                if (metaVisibility > 0f) {
                    Text(book.author, style = JournalType.secondary, color = colors.textSecondary,
                        textAlign = if (centered) TextAlign.Center else TextAlign.Start)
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
        val height = constraints.maxHeight
        if (width <= 1 || height == 0) return@Layout layout(width, height) {}
        val gap = Space.md.roundToPx()
        val smallGap = Space.xs.roundToPx()
        val capByHeight = (height * when {
            wideAndShort -> 1f
            fontScale >= 1.5f -> .33f
            else -> .48f
        } * Metric.coverRatio).roundToInt()
        val largeCover = minOf(160.dp.roundToPx(), capByHeight, (width * .48f).toInt()).coerceAtLeast(1)
        val tinyCover = minOf(largeCover, (if (stackCompactProgress) 32.dp else 40.dp).roundToPx())
        val coverWidth = lerp(largeCover, tinyCover, fraction)
        val coverHeight = (coverWidth / Metric.coverRatio).roundToInt()
        val coverX = if (wideAndShort) 0 else lerp((width - coverWidth) / 2, 0, detailsRight)
        val coverPlaceable = coverSlot.measure(Constraints.fixed(coverWidth, coverHeight))
        val titleRegionX = lerp(0, coverWidth + gap, detailsRight).coerceAtMost(width - 1)
        val detailsWidth = width - titleRegionX

        val progressX = when {
            stackCompactProgress -> lerp(if (wideAndShort) coverWidth + gap else 0, 0, fraction)
            wideAndShort -> titleRegionX
            else -> lerp(0, titleRegionX, moveUp)
        }.coerceAtMost(width - 1)
        val progressWidth = width - progressX
        val progress = progressSlot.measure(Constraints.fixedWidth(progressWidth))
        val detailsTop = if (wideAndShort) smallGap else lerp(coverHeight + gap, smallGap, moveUp)
        val linePair = (2 * titleStyle.lineHeight.toPx()).roundToInt()
        val titleLimit = (height - detailsTop - progress.height - gap).coerceAtLeast(linePair)
        val title = titleSlot.measure(Constraints(maxWidth = detailsWidth, maxHeight = titleLimit))
        val authorTop = detailsTop + title.height + smallGap
        val metaLimit = (height - authorTop - progress.height - gap).coerceAtLeast(0)
        val meta = metaSlot.measure(Constraints(maxWidth = detailsWidth, maxHeight = metaLimit))
        val metaBottom = detailsTop + title.height + ((meta.height + smallGap) * metaVisibility).roundToInt()
        val preferredProgressTop = if (stackCompactProgress) {
            lerp(metaBottom + gap, maxOf(metaBottom, coverHeight) + smallGap, moveUp)
        } else metaBottom + lerp(gap, smallGap, fraction)
        val progressTop = if (progressX < coverX + coverWidth) {
            maxOf(preferredProgressTop, coverHeight + smallGap)
        } else preferredProgressTop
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
        }.coerceIn(1.dp, sector)
        Box(Modifier.align(Alignment.BottomStart).offset(x = sector * (p + .5f) - width / 2)
            .size(width, Metric.indicatorHeight).background(colors.accent).testTag("book-tab-indicator"))
    }
}
