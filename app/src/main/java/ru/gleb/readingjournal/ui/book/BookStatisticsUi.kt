package ru.gleb.readingjournal.ui.book

import ru.gleb.readingjournal.ui.analytics.ChartBar
import ru.gleb.readingjournal.ui.analytics.EntryUi
import ru.gleb.readingjournal.ui.analytics.Grouping
import ru.gleb.readingjournal.ui.analytics.chartWindows
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.formatCount

/** Projection of supplied cycle totals and already attributed reading samples. */
internal class BookStatisticsUi(
    bookId: BookId,
    title: String,
    val cycles: List<BookReadingCycle>,
    selectedId: CycleId?,
    attributed: List<EntryUi>? = null,
) {
    val selected = cycles.firstOrNull { it.id == selectedId }
    val visibleCycles = selected?.let(::listOf) ?: cycles
    val progressCycle = visibleCycles.firstOrNull()
    val completedCycles = visibleCycles.count { it.status == ReadingStatus.COMPLETE }
    val cyclesWithRecords = visibleCycles.count { it.history.isNotEmpty() }
    val pages = visibleCycles.map { it.statisticsPages }.total()
    val records = visibleCycles.map { it.statisticsRecords }.total()
    val incomplete = visibleCycles.any {
        it.statisticsPages.incomplete || it.statisticsRecords.incomplete || it.history.any { sample -> sample.pageCount == null }
    }

    private val entries = attributed?.filter { selected == null || it.cycleId == selected.id }
        ?: visibleCycles.flatMap { cycle ->
            cycle.history.map { EntryUi(bookId, title, cycle.id, cycle.label, it) }
        }.sortedByDescending { it.sample.date }
    val days = entries.groupBy { it.sample.date }
    val earliestDay = entries.lastOrNull()?.sample?.date
    val latestDay = entries.firstOrNull()?.sample?.date

    val emptyMessage = when {
        visibleCycles.isEmpty() -> "У книги пока нет циклов чтения."
        incomplete -> "Нет сохранившихся записей с точной датой."
        else -> "Записей чтения пока нет."
    }

    fun windows(grouping: Grouping): List<List<ChartBar>> {
        val first = earliestDay ?: return emptyList()
        val last = latestDay ?: return emptyList()
        return chartWindows(grouping, first, last, days)
    }
}

internal data class BookStatisticCount(val value: Long?, val minimum: Boolean = false) {
    val incomplete get() = value == null || minimum
    fun label(unit: String = ""): String {
        val count = value ?: return "— · нет сведений"
        val prefix = if (minimum) "Не менее " else ""
        return prefix + formatCount(count) + unit
    }
}

internal val BookReadingCycle.statisticsPages: BookStatisticCount
    get() {
        val known = confirmed.value?.toLong()
        val partial = historical || confirmed.explanation != null
        return when {
            known == null || (known == 0L && partial) -> BookStatisticCount(null)
            else -> BookStatisticCount(known, minimum = partial)
        }
    }

internal val BookReadingCycle.statisticsRecords: BookStatisticCount
    get() {
        val missing = historical || (history.isEmpty() && statisticsPages.value != 0L)
        return if (history.isEmpty() && missing) BookStatisticCount(null)
        else BookStatisticCount(history.size.toLong(), minimum = missing)
    }

internal val BookReadingCycle.statisticsProgress
    get() = if (historical && history.isEmpty() && progress.reached == 0) progress.copy(reached = null) else progress

private fun List<BookStatisticCount>.total(): BookStatisticCount {
    if (isEmpty()) return BookStatisticCount(null)
    val known = mapNotNull { it.value }.sum()
    val partial = any { it.incomplete }
    return if (known == 0L && partial) BookStatisticCount(null)
    else BookStatisticCount(known, minimum = partial)
}
