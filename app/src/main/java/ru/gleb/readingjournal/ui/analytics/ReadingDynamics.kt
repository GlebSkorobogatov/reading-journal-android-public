package ru.gleb.readingjournal.ui.analytics

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.dateLabel
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import ru.gleb.readingjournal.ui.overview.*

@Composable
internal fun ReadingDynamics(data: ActivityUi, onBook: ((BookId) -> Unit)?) {
    var comparisonId by rememberSaveable { mutableStateOf<String?>(null) }
    val chartWindows = remember(data) { data::windows }
    PageDynamics(chartWindows,
        data.statistics.snapshot.pages.explanation ?: "Нет записей чтения за этот период") { bar, close ->
        EntrySheet(bar.description, bar.entries, close, onBook = onBook?.let { open ->
            { id -> close(); open(id) }
        })
    }
    Text("Книги в чтении", Modifier.semantics { heading() }, style = JournalType.section)
    Caption("Новые страницы · ${data.period.label}")
    if (data.comparison.isEmpty()) Text("Нет книг со статусом «Читаю»", style = JournalType.secondary)
    val maximum = data.comparison.firstOrNull()?.pages?.coerceAtLeast(1L) ?: 1L
    data.comparison.forEach { item ->
        val book = item.book
        Column(Modifier.fillMaxWidth().heightIn(min = Metric.touch).testTag("comparison-${book.id.value}")
            .clickable(role = Role.Button, onClickLabel = "Открыть подробности") { comparisonId = book.id.value }
            .semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(book.title, style = JournalType.card)
            Text("${book.author} · ${pageCount(item.pages)}", style = JournalType.secondary)
            // Scale each bar against the largest contribution among active books.
            Box(Modifier.fillMaxWidth().height(Metric.progress)
                .background(LocalJournalColors.current.progressTrack, JournalShape.capsule)) {
                val pages = item.pages
                if (pages != null && pages > 0) Box(Modifier.fillMaxWidth(pages.toFloat() / maximum)
                    .fillMaxHeight().background(LocalJournalColors.current.accent, JournalShape.capsule))
            }
        }
    }
    Text("Завершённые прочтения", Modifier.semantics { heading() }.testTag("completions"), style = JournalType.section)
    if (data.completions.isEmpty()) Text("Пока нет завершённых прочтений", style = JournalType.secondary)
    else {
        Caption("Все циклы · если число страниц неизвестно, указано «—».")
        data.completions.forEach { Text(it, style = JournalType.secondary) }
    }

    data.comparison.find { it.book.id.value == comparisonId }?.let { item ->
        EntrySheet(item.book.title, item.entries, { comparisonId = null }, onBook = onBook?.let { open ->
            { id ->
                comparisonId = null
                open(id)
            }
        }, comparison = item.book)
    }
}

@Composable
internal fun PageDynamics(
    chartWindows: (Grouping) -> List<List<ChartBar>>,
    emptyMessage: String,
    details: @Composable (ChartBar, () -> Unit) -> Unit,
) {
    var grouping by rememberSaveable { mutableStateOf(Grouping.DAY) }
    var interval by rememberSaveable { mutableIntStateOf(0) }
    var barIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    val windows = remember(chartWindows, grouping) { chartWindows(grouping) }
    val current = interval.coerceAtMost(windows.lastIndex)
    val bars = remember(chartWindows, grouping, current) { windows.getOrNull(current).orEmpty() }
    JournalCard(Modifier.fillMaxWidth()) {
        Text("Новые подтверждённые страницы", Modifier.semantics { heading() }, style = JournalType.card)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Grouping.entries.forEach { option ->
                JournalChip(option.label, grouping == option, {
                    if (option != grouping) {
                        grouping = option
                        interval = 0
                    }
                }, Modifier.testTag("group-${option.name}"), role = Role.RadioButton)
            }
        }
        if (bars.isEmpty()) {
            Text(emptyMessage,
                Modifier.testTag("chart-empty"), style = JournalType.secondary)
        } else {
            val first = bars.first().first
            val last = bars.last().last
            val label = when {
                first == last -> first.dateLabel()
                first.month == last.month -> "${first.dayOfMonth}–${last.dateLabel()}"
                first.year == last.year -> "${first.format(shortDate)} – ${last.dateLabel()}"
                else -> "${first.dateLabel()} – ${last.dateLabel()}"
            }
            IntervalArrows(label,
                "Предыдущий интервал", "Следующий интервал", "chart",
                (current < windows.lastIndex), (current > 0)) { interval = current - it }
            key(grouping, current) { Chart(bars) { barIndex = it } }
        }
    }
    barIndex?.let(bars::getOrNull)?.let { bar -> details(bar) { barIndex = null } }
}

// PR #4 HomeAnalytics geometry. Only the visible interval determines the height scale.
@Composable
private fun Chart(bars: List<ChartBar>, onSelect: (Int) -> Unit) {
    val colors = LocalJournalColors.current
    val maximum = bars.mapNotNull { it.pages }.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val scroll = rememberScrollState()
    val measure = rememberTextMeasurer()
    val width = with(LocalDensity.current) {
        maxOf(80.dp, measure.measure(maximum.toString(), style = JournalType.card).size.width.toDp())
    }
    Row(Modifier.fillMaxWidth().testTag("reading-chart").horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.Top) {
        bars.forEachIndexed { index, bar ->
            val pages = bar.pages
            Column(Modifier.width(width).heightIn(min = Metric.touch).testTag("chart-bar-$index")
                .clickable(role = Role.Button, onClickLabel = "Подробности столбца") { onSelect(index) }
                .clearAndSetSemantics {
                    contentDescription = "${bar.description}, новые подтверждённые страницы · ${pageCount(pages)}"
                }, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(pages?.toString() ?: "—", style = JournalType.card)
                Box(Modifier.fillMaxWidth().height(128.dp).testTag("plot-area-$index"),
                    contentAlignment = Alignment.BottomCenter) {
                    if (pages != null && pages > 0) Box(Modifier.width(36.dp)
                        .height((pages.toFloat() / maximum * 120).dp)
                        .clip(JournalShape.control).background(colors.accentSoft)
                        .border(Metric.border, colors.accent, JournalShape.control))
                    Box(Modifier.fillMaxWidth().height(Metric.border).background(colors.outlineStrong))
                }
                Text(bar.label, style = JournalType.caption)
            }
        }
    }
    if (scroll.maxValue in 1 until Int.MAX_VALUE) Caption("Листайте столбцы по горизонтали.")
    if (bars.any { it.pages == null }) Caption("— · вклад записи неизвестен")
}
