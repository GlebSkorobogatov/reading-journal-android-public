package ru.gleb.readingjournal.ui.book

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import java.time.LocalDate
import ru.gleb.readingjournal.ui.notes.ratingLabel
import ru.gleb.readingjournal.ui.analytics.Caption
import ru.gleb.readingjournal.ui.analytics.EntrySheet
import ru.gleb.readingjournal.ui.analytics.PageDynamics
import ru.gleb.readingjournal.ui.analytics.YearActivityGrid
import ru.gleb.readingjournal.ui.designsystem.JournalCard
import ru.gleb.readingjournal.ui.designsystem.JournalChip
import ru.gleb.readingjournal.ui.designsystem.JournalProgressTrack
import ru.gleb.readingjournal.ui.designsystem.JournalType
import ru.gleb.readingjournal.ui.designsystem.LocalJournalColors
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.designsystem.Space
import ru.gleb.readingjournal.ui.forms.DatePrecision
import ru.gleb.readingjournal.ui.forms.HistoricalDate
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.overview.formatCount

internal fun LazyListScope.bookStatistics(
    data: BookStatisticsUi,
    onAll: () -> Unit,
    onOne: () -> Unit,
) {
    item("book-statistics-scope") {
        FlowRow(Modifier.fillMaxWidth().selectableGroup().testTag("book-statistics-scope"),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            JournalChip("Все циклы", data.selected == null, onAll,
                Modifier.testTag("book-statistics-all"), role = Role.RadioButton)
            JournalChip("Один цикл", data.selected != null, onOne, Modifier.testTag("book-statistics-one"),
                enabled = data.cycles.isNotEmpty(), role = Role.RadioButton)
        }
    }
    item("book-statistics-summary") { BookStatisticsSummary(data) }
    item("book-statistics-dynamics") {
        key(data.selected?.id?.value) {
            val windows = remember(data) { data::windows }
            PageDynamics(windows, data.emptyMessage) { bar, close ->
                EntrySheet(bar.description, bar.entries, close)
            }
        }
    }
    item("book-statistics-activity") {
        key(data.selected?.id?.value) { BookStatisticsActivity(data) }
    }
    item("book-statistics-map-heading") { StatisticsHeading("Карта прочтения", "book-statistics-map") }
    if (data.visibleCycles.isEmpty()) item("book-statistics-map-empty") { Caption(data.emptyMessage) }
    items(data.visibleCycles, key = { "statistics-map-${it.id.value}" }) { cycle ->
        BookStatisticsMap(cycle, showCycle = data.selected == null)
    }
    item("book-statistics-cycles-heading") { StatisticsHeading("Итоги циклов", "book-statistics-cycles") }
    if (data.visibleCycles.isEmpty()) item("book-statistics-cycles-empty") { Caption(data.emptyMessage) }
    items(data.visibleCycles, key = { "statistics-cycle-${it.id.value}" }) { cycle -> CycleStatistics(cycle) }
    item("book-statistics-coverage") { BookStatisticsCoverage(data) }
}

@Composable
private fun BookStatisticsSummary(data: BookStatisticsUi) {
    JournalCard(Modifier.fillMaxWidth().testTag("book-statistics-summary")) {
        data.selected?.let {
            Text("${it.label} · ${it.statisticsStatus}", Modifier.testTag("book-statistics-selection"),
                style = JournalType.card)
        }
        StatisticsValue("Подтверждённые страницы", data.pages.label(" стр."), "book-statistics-pages")
        StatisticsValue("Записи чтения", data.records.label(), "book-statistics-records")
        if (data.selected == null && data.visibleCycles.isNotEmpty()) {
            StatisticsValue("Завершённые прочтения", formatCount(data.completedCycles), "book-statistics-completed")
        }
        data.progressCycle?.let { cycle ->
            val progress = cycle.statisticsProgress
            val title = if (data.selected == null && data.visibleCycles.size > 1) {
                "Достигнутый рубеж · цикл ${cycle.number}"
            } else "Достигнутый рубеж"
            StatisticsValue(title, if (progress.reached == null) "— · рубеж неизвестен" else progress.label,
                "book-statistics-progress")
            JournalProgressTrack(progress.fraction, title)
        }
    }
}

@Composable
private fun BookStatisticsActivity(data: BookStatisticsUi) {
    var selectedDay by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    JournalCard(Modifier.fillMaxWidth().testTag("book-statistics-activity")) {
        Text("Календарь активности", Modifier.semantics { heading() }, style = JournalType.card)
        val first = data.earliestDay
        val last = data.latestDay
        if (first != null && last != null) {
            YearActivityGrid(last, first.year..last.year, data.days, "есть подтверждённые страницы") {
                selectedDay = it
            }
        } else Caption(data.emptyMessage)
    }
    selectedDay?.let { date -> EntrySheet(date.dateLabel(), data.days[date].orEmpty(), { selectedDay = null }) }
}

@Composable
private fun BookStatisticsMap(cycle: BookReadingCycle, showCycle: Boolean) {
    val confirmed = cycle.confirmedRanges ?: remember(cycle.history) { confirmedSpans(cycle.history) }
    val total = cycle.progress.pages
    val spans = remember(confirmed, total) { readingMapSpans(confirmed, total) }
    JournalCard(Modifier.fillMaxWidth().testTag("book-statistics-map-${cycle.number}")) {
        if (showCycle) Text(cycle.label, Modifier.semantics { heading() }, style = JournalType.card)
        val mappedCount = confirmed.sumOf { it.last.toLong() - it.first + 1 }
        val mapped = if (confirmed.isEmpty() && cycle.statisticsPages.value != 0L) "— · нет сведений о диапазонах"
            else "${formatCount(mappedCount)} стр."
        Text("Подтверждено по карте · $mapped", style = JournalType.secondary)
        if (total != null) ReadingMapTrack(spans, LocalJournalColors.current.progressTrack)
        else Caption("Объём книги неизвестен.")
        spans.forEach { ReadingMapRange(it) }
    }
}

@Composable
private fun CycleStatistics(cycle: BookReadingCycle) {
    Column(Modifier.fillMaxWidth().testTag("book-statistics-cycle-${cycle.number}"),
        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text("${cycle.label} · ${cycle.statisticsStatus}", Modifier.semantics { heading() }, style = JournalType.card)
        StatisticsValue("Подтверждённые страницы", cycle.statisticsPages.label(" стр."))
        StatisticsValue("Записи чтения", cycle.statisticsRecords.label())
        StatisticsValue("Начало", cycle.start.statisticsLabel())
        StatisticsValue("Завершение", if (cycle.status == ReadingStatus.COMPLETE) cycle.end.statisticsLabel()
            else "Цикл ещё открыт")
        val rating = cycle.ratingLabel()
        StatisticsValue("Оценка", rating ?: "— · нет оценки")
        StatisticsValue("Отзыв", cycle.review?.text ?: "— · нет отзыва")
    }
}

@Composable
private fun BookStatisticsCoverage(data: BookStatisticsUi) {
    JournalCard(Modifier.fillMaxWidth().testTag("book-statistics-coverage")) {
        Text("Охват истории", Modifier.semantics { heading() }, style = JournalType.card)
        if (data.visibleCycles.isEmpty()) Caption(data.emptyMessage)
        else {
            Text("Циклы с записями чтения · ${formatCount(data.cyclesWithRecords)} из " +
                formatCount(data.visibleCycles.size), style = JournalType.body)
            if (data.incomplete) Caption("Часть сведений о чтении отсутствует. " +
                "Графики и карта показывают только данные сохранившихся записей.")
            else Caption("В графиках и на карте отражено чтение, подтверждённое записями.")
        }
    }
}

@Composable
private fun StatisticsHeading(label: String, tag: String) {
    Text(label, Modifier.testTag(tag).semantics { heading() }, style = JournalType.section)
}

@Composable
private fun StatisticsValue(label: String, value: String, tag: String? = null) {
    val modifier = if (tag != null) Modifier.testTag(tag) else Modifier
    Text("$label · $value", modifier, style = JournalType.body)
}

private fun HistoricalDate.statisticsLabel() = if (precision == DatePrecision.UNKNOWN) "— · дата неизвестна" else label

private val BookReadingCycle.statisticsStatus
    get() = if (historical) "Историческое завершение" else status.label
