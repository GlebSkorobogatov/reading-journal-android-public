package ru.gleb.readingjournal.ui.analytics

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import ru.gleb.readingjournal.domain.model.CalendarUnit
import ru.gleb.readingjournal.domain.model.heatmapLevel
import java.util.Locale
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.overview.*

internal enum class Grouping(val label: String, val windowSize: Int, val calendarUnit: CalendarUnit) {
    DAY("День", 7, CalendarUnit.DAY), WEEK("Неделя", 4, CalendarUnit.WEEK), MONTH("Месяц", 4, CalendarUnit.MONTH)
}

internal data class EntryUi(
    val bookId: BookId,
    val title: String,
    val cycleId: CycleId,
    val cycle: String,
    val sample: BookReadingSample,
    val owned: List<IntRange>? = null,
    val author: String? = null,
)

internal data class BestResults(
    val day: String, val dayPages: Long,
    val month: String, val monthPages: Long,
    val streak: Int,
    val book: String, val bookPages: Long,
)

internal data class RecordsUi(
    val all: BestResults?,
    val selected: BestResults?,
    val partialMonth: Boolean,
    val coverage: String,
)

internal val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))

internal data class ChartBar(val first: LocalDate, val last: LocalDate, val entries: List<EntryUi>) {
    val pages = entries.totalPages()
    val label = if (first == last) first.format(shortDate)
        else if (first.month == last.month) "${first.dayOfMonth}–${last.format(shortDate)}"
        else "${first.format(shortDate)} – ${last.format(shortDate)}"
    val description get() = if (first == last) first.dateLabel() else "${first.dateLabel()} – ${last.dateLabel()}"
}

internal data class ComparisonUi(val book: ReadingBook, val entries: List<EntryUi>) {
    val pages = entries.totalPages()
}

internal fun compareReadingBooks(active: List<ReadingBook>, selected: List<EntryUi>): List<ComparisonUi> {
    val byBook = selected.groupBy { it.bookId }
    return active.map { book -> ComparisonUi(book, byBook[book.id].orEmpty()) }
        .sortedWith(compareByDescending<ComparisonUi> { it.pages }.thenBy { it.book.id.value })
}

internal fun List<EntryUi>.totalPages(): Long? {
    var total = 0L
    for (entry in this) total += entry.sample.pageCount ?: return null
    return total
}

internal fun List<EntryUi>.contribution(): Int? = totalPages()?.let(Math::toIntExact)

internal fun heatLevel(pages: Int) = heatmapLevel(pages.toLong())

internal interface ActivityUi {
    val notice: String? get() = null
    val today: LocalDate
    val statistics: StatisticsUi
    val period get() = statistics.period
    val historical: Boolean
    val days: Map<LocalDate, List<EntryUi>>
    val earliestYear: Int
    val comparison: List<ComparisonUi>
    val completions: List<String>
    val recordResults: RecordsUi
    fun windows(grouping: Grouping): List<List<ChartBar>>
}

// Latest window first. Calendar weeks run Monday–Sunday, clipped at either period edge.
internal fun chartWindows(
    grouping: Grouping,
    first: LocalDate,
    last: LocalDate,
    entries: List<EntryUi>,
): List<List<ChartBar>> {
    if (entries.isEmpty()) return emptyList()
    return chartWindows(grouping, first, last, entries.groupBy { it.sample.date })
}

internal fun chartWindows(
    grouping: Grouping,
    first: LocalDate,
    last: LocalDate,
    days: Map<LocalDate, List<EntryUi>>,
) = grouping.calendarUnit.windows(first, last, grouping.windowSize) { from, to ->
    val entries = buildList {
        var day = to
        while (day >= from) {
            addAll(days[day].orEmpty())
            day = day.minusDays(1)
        }
    }
    ChartBar(from, to, entries)
}
