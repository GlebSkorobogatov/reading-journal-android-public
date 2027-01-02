package ru.gleb.readingjournal.domain.model

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** The same fact can own several disjoint ranges, or none after a correction. */
internal data class ActivityEntry(
    val record: ReadingRecord,
    val cycleNumber: Int,
    val pages: Int,
    val owned: List<IntRange>,
)

internal class ActivityDay(val entries: List<ActivityEntry>) {
    val pages = entries.sumOf { it.pages.toLong() }
}

internal fun heatmapLevel(pages: Long): Int {
    require(pages >= 0)
    return when {
        pages == 0L -> 0
        pages < 10 -> 1
        pages < 25 -> 2
        pages < 50 -> 3
        else -> 4
    }
}

internal data class Streaks(val current: Int, val best: Int)
/** Positive contribution days in ascending calendar order, shared with XP-26. */
internal class ReadingStreak {
    private var last: LocalDate? = null
    private var run = 0
    var best = 0
        private set

    fun add(date: LocalDate) {
        run = if (last == date.minusDays(1)) run + 1 else 1
        best = maxOf(best, run)
        last = date
    }

    fun at(today: LocalDate) = Streaks(if (last == today || last == today.minusDays(1)) run else 0, best)
}

internal data class PeriodActivity(
    val window: DateWindow,
    val pages: Long,
    val completions: Int,
    val limitedPrecision: Boolean,
    val hasEntries: Boolean,
)

internal data class PageRecord<T>(val subject: T, val pages: Long)

internal data class ReadingBests(
    val day: PageRecord<LocalDate>,
    val month: PageRecord<YearMonth>,
    val book: PageRecord<UUID>,
    val streak: Int,
)

/** One sparse index for the entire library. Ownership is resolved *before* any date filtering. */
internal class ReadingActivity(books: List<CatalogEntry>, val personal: PersonalCollection = PersonalCollection()) {
    private val cycles = books.flatMap { it.cycles }
    private val finishes = cycles.filter { it.cycle.status == CycleStatus.COMPLETE }.map { it.cycle.endedOn }
    val missingHistory = cycles.any { it.cycle.historical && !it.hasRecords }
    val days = cycles.flatMap { cycle ->
        val owners = cycle.pages.owners.groupBy({ it.recordId }, { it.pages })
        cycle.records.map { fact ->
            val id = fact.input.id
            ActivityEntry(fact.record, cycle.cycle.ordinal, cycle.pages.contributions.getValue(id), owners[id].orEmpty())
        }
    }.groupBy { it.record.input.readingDate }.toSortedMap().mapValues { (_, entries) ->
        ActivityDay(entries.sortedBy { it.record.savedOrder })
    }

    val experience = Experience(days, cycles.filter { it.activeCompletion }.map { checkNotNull(it.completion) }, personal.grants)

    fun streaks(today: LocalDate): Streaks = streaks(JournalPeriod.ALL.endingOn(today))

    private fun streaks(window: DateWindow): Streaks {
        val streak = ReadingStreak()
        for ((date, day) in inWindow(window)) {
            if (day.pages > 0L) streak.add(date)
        }
        return streak.at(window.lastInclusive)
    }

    fun best(window: DateWindow): ReadingBests? {
        val months = mutableMapOf<YearMonth, Long>()
        val books = mutableMapOf<UUID, Long>()
        var bestDay: PageRecord<LocalDate>? = null
        for ((date, day) in inWindow(window)) {
            if (day.pages == 0L) continue
            if (day.pages > (bestDay?.pages ?: 0L)) bestDay = PageRecord(date, day.pages)
            val month = YearMonth.from(date)
            months[month] = months.getOrDefault(month, 0L) + day.pages
            for (entry in day.entries) {
                val id = entry.record.input.bookId
                books[id] = books.getOrDefault(id, 0L) + entry.pages
            }
        }
        return ReadingBests(bestDay ?: return null, months.bestBy { it }, books.bestBy(UUID::toString),
            streaks(window).best)
    }

    private fun <K, T : Comparable<T>> Map<K, Long>.bestBy(tieBreaker: (K) -> T): PageRecord<K> {
        val winner = entries.minWith(compareByDescending<Map.Entry<K, Long>> { it.value }.thenBy { tieBreaker(it.key) })
        return PageRecord(winner.key, winner.value)
    }

    private fun inWindow(window: DateWindow) =
        days.asSequence().takeWhile { it.key <= window.lastInclusive }
            .dropWhile { window.firstInclusive?.let { first -> it.key < first } == true }

    fun period(calendar: JournalCalendar, period: JournalPeriod): PeriodActivity {
        val window = calendar.window(period)
        val today = calendar.today
        // XP-16 describes date precision. A rolling window always has day precision.
        val limited = when (period) {
            JournalPeriod.ALL -> false
            JournalPeriod.YEAR -> DateValue.Unknown in finishes
            else -> finishes.any { it !is DateValue.Day }
        }
        val completed = finishes.count { end ->
            when (end) {
                is DateValue.Day -> end.value in window
                is DateValue.Month -> period == JournalPeriod.ALL || (period == JournalPeriod.YEAR &&
                    end.value.year == today.year && end.value.monthValue <= today.monthValue)
                is DateValue.YearOnly -> period == JournalPeriod.ALL ||
                    (period == JournalPeriod.YEAR && end.value.value == today.year)
                DateValue.Unknown -> period == JournalPeriod.ALL
            }
        }
        var pages = 0L
        var hasEntries = false
        for ((_, day) in inWindow(window)) {
            pages += day.pages
            hasEntries = true
        }
        return PeriodActivity(window, pages, completed, limited, hasEntries)
    }
}
