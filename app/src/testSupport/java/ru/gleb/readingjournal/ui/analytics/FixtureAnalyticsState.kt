package ru.gleb.readingjournal.ui.analytics

import java.time.LocalDate
import ru.gleb.readingjournal.domain.model.endingOn
import ru.gleb.readingjournal.ui.overview.*
/** Group the UI sample rows into chart windows. Never infer pages from ranges or milestones. */
internal class AnalyticsSnapshot(
    override val today: LocalDate,
    override val statistics: StatisticsUi,
    entries: List<EntryUi>,
    active: List<ReadingBook>,
    override val completions: List<String>,
    val records: Map<Period, BestResults>,
    override val historical: Boolean,
    val totalCompletions: Int,
    val edited: Boolean,
) : ActivityUi {
    override val notice = if (edited) "Демоверсия. Обзор и рекорды показывают исходный пример без учёта правок." else null
    override val days = entries.groupBy { it.sample.date }
    override val earliestYear = minOf(2024, days.keys.minOfOrNull { it.year } ?: today.year)
    private val first = period.journal.endingOn(today).firstInclusive ?: minOf(days.keys.minOrNull() ?: today, today)
    private val last = if (period == Period.ALL) maxOf(today, days.keys.maxOrNull() ?: today) else today
    private val selected = entries.filter { it.sample.date in first..last }.sortedByDescending { it.sample.date }
    override val comparison = compareReadingBooks(active, selected)
    override val recordResults: RecordsUi
        get() = RecordsUi(records[Period.ALL], records[period],
            period in listOf(Period.TODAY, Period.WEEK, Period.MONTH), when {
                historical -> "Записи есть у 0 из 2 прочтений. Число страниц неизвестно."
                records[Period.ALL] == null -> "Нет записей чтения. Рекордов пока нет."
                else -> "Записи есть у 5 из $totalCompletions прочтений. Неизвестные страницы не входят в рекорды."
            })

    override fun windows(grouping: Grouping): List<List<ChartBar>> = chartWindows(grouping, first, last, selected)
}
