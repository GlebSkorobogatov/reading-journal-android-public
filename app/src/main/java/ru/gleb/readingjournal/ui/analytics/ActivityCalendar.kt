package ru.gleb.readingjournal.ui.analytics

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import ru.gleb.readingjournal.domain.model.CalendarUnit
import ru.gleb.readingjournal.domain.model.heatmapLevel
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.forms.russianName
import ru.gleb.readingjournal.ui.overview.BookId

@Composable
internal fun ActivityCalendar(data: ActivityUi, onBook: ((BookId) -> Unit)?, onEdit: (EntryUi) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val latest = maxOf(data.today.year, data.days.keys.maxOfOrNull { it.year } ?: data.today.year)
    YearActivityGrid(data.today, data.earliestYear..latest, data.days) { chosen = it }
    Caption("✓ День серии — хотя бы одна новая подтверждённая страница.")
    if (data.historical) Caption("Исторические завершения без точных записей не добавляют страниц.")
    chosen?.let { date ->
        EntrySheet(date.dateLabel(), data.days[date].orEmpty(), { chosen = null },
            onBook = onBook?.let { open -> { id -> chosen = null; open(id) } }, onEdit = onEdit)
    }
}

@Composable
internal fun YearActivityGrid(
    anchorDate: LocalDate,
    years: IntRange,
    days: Map<LocalDate, List<EntryUi>>,
    positiveDayDescription: String = "день серии",
    onDay: (LocalDate) -> Unit,
) {
    var storedYear by rememberSaveable { mutableIntStateOf(anchorDate.year) }
    val year = storedYear.coerceIn(years)
    val colors = if (LocalJournalDark.current) DarkHeatmap else LightHeatmap
    IntervalArrows(year.toString(), "Предыдущий год", "Следующий год", "year",
        year > years.first, year < years.last) { storedYear = year + it }
    Caption("Листайте год по горизонтали. Над столбцом — начало недели. Нажмите на день, чтобы увидеть записи.")
    key(year) {
        val first = LocalDate.of(year, 1, 1)
        val start = CalendarUnit.WEEK.start(first)
        val count = (first.lengthOfYear() + first.dayOfWeek.value - 1 + 6) / 7
        val anchor = if (year == anchorDate.year) anchorDate else days.keys.filter { it.year == year }.maxOrNull()
        val initial = if (anchor == null) 0 else ((anchor.toEpochDay() - start.toEpochDay()).toInt() / 7 - 3).coerceAtLeast(0)
        val scroll = rememberLazyListState(initial)
        val visible by remember {
            derivedStateOf {
                val from = maxOf(first, start.plusWeeks(scroll.firstVisibleItemIndex.toLong()))
                val index = scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: scroll.firstVisibleItemIndex
                val to = minOf(first.withDayOfYear(first.lengthOfYear()), start.plusWeeks(index.toLong()).plusDays(6))
                if (from.month == to.month) from.month.russianName()
                else "${from.month.russianName()} – ${to.month.russianName()}"
            }
        }
        Text(visible, Modifier.semantics { heading() }, style = JournalType.card)
        val large = LocalDensity.current.fontScale > 1.35f
        val header = remember(large) { DateTimeFormatter.ofPattern(if (large) "dd\nMM" else "dd.MM") }
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.clearAndSetSemantics {}) {
                listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEach {
                    Box(Modifier.height(Metric.touch).padding(end = Space.sm), contentAlignment = Alignment.Center) {
                        Caption(it)
                    }
                }
            }
            LazyRow(Modifier.weight(1f).testTag("heatmap-scroll"), state = scroll) {
                items(count) { week ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(maxOf(first, start.plusWeeks(week.toLong())).format(header),
                            Modifier.width(Metric.touch).clearAndSetSemantics {}, textAlign = TextAlign.Center,
                            style = JournalType.caption, color = LocalJournalColors.current.textSecondary)
                        repeat(7) { index ->
                            val date = start.plusDays(week * 7L + index)
                            if (date.year != year) Spacer(Modifier.size(Metric.touch))
                            else DayCell(date, days[date].orEmpty().totalPages(), colors, positiveDayDescription) {
                                onDay(date)
                            }
                        }
                    }
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        listOf("0", "1–9", "10–24", "25–49", "50+").forEachIndexed { index, label ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Box(Modifier.size(16.dp).background(colors[index], JournalShape.control))
                Caption("$label стр.")
            }
        }
    }
}

// Keep the original 28 dp mark inside an independent 48 dp touch target.
@Composable
private fun DayCell(
    date: LocalDate, pages: Long?, palette: List<Color>, positiveDayDescription: String, open: () -> Unit,
) {
    val colors = LocalJournalColors.current
    val level = pages?.let(::heatmapLevel)
    val description = "${date.dateLabel()}, ${pageCount(pages)}" + when (level) {
        null -> ""
        0 -> ", уровень 0, нет новых подтверждённых страниц"
        else -> ", уровень $level, $positiveDayDescription"
    }
    Box(Modifier.size(Metric.touch).testTag("heat-$date")
        .clickable(role = Role.Button, onClick = open).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        if (level == null) Text("—", style = JournalType.card, textAlign = TextAlign.Center)
        else Canvas(Modifier.size(28.dp).clip(JournalShape.control).background(palette[level])
            .then(if (level > 0) Modifier.border(Metric.border, colors.accent, JournalShape.control) else Modifier)) {
            if (level > 0) {
                val mark = Path().apply {
                    moveTo(size.width * .24f, size.height * .49f)
                    lineTo(size.width * .43f, size.height * .68f)
                    lineTo(size.width * .76f, size.height * .32f)
                }
                drawPath(mark, if (level >= 3) colors.onAccent else colors.textPrimary, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}
