package ru.gleb.readingjournal.domain.model

import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Precision of a cycle's historical dates only. Never used as a reading day. */
internal sealed interface DateValue {
    data class Day(val value: LocalDate) : DateValue {
        init { require(value.year > 0) }
    }
    data class Month(val value: YearMonth) : DateValue {
        init { require(value.year > 0) }
    }
    data class YearOnly(val value: Year) : DateValue {
        init { require(value.value > 0) }
    }
    data object Unknown : DateValue

    /** Compare at the coarser known precision, without inventing a day. */
    fun laterThan(other: DateValue): Boolean = when (this) {
        Unknown -> false
        is Day -> when (other) {
            Unknown -> false
            is Day -> value > other.value
            is Month -> YearMonth.from(value) > other.value
            is YearOnly -> value.year > other.value.value
        }
        is Month -> when (other) {
            Unknown -> false
            is Day -> value > YearMonth.from(other.value)
            is Month -> value > other.value
            is YearOnly -> value.year > other.value.value
        }
        is YearOnly -> when (other) {
            Unknown -> false
            is Day -> value.value > other.value.year
            is Month -> value.value > other.value.year
            is YearOnly -> value > other.value
        }
    }
}

internal fun ZoneId.requireNamed() {
    require(id in ZoneId.getAvailableZoneIds()) { "Expected a named journal zone" }
}

internal enum class JournalPeriod { TODAY, DAYS_7, DAYS_30, DAYS_90, YEAR, ALL }

internal data class DateWindow(val firstInclusive: LocalDate?, val lastInclusive: LocalDate) {
    operator fun contains(day: LocalDate) = day <= lastInclusive && (firstInclusive == null || day >= firstInclusive)
}

internal data class DayBounds(val startInclusive: Instant, val endExclusive: Instant)

/** A single clock sample, shared by validation and technical timestamps within a transaction. */
internal class JournalCalendar(clock: Clock, val zone: ZoneId) {
    val now: Instant = clock.instant()
    val today: LocalDate = now.atZone(zone).toLocalDate()

    init {
        zone.requireNamed()
    }

    fun requireReadingDay(date: LocalDate) {
        require(date.year > 0 && date <= today) { "Future reading day" }
    }

    fun dayBounds(day: LocalDate) = DayBounds(
        day.atStartOfDay(zone).toInstant(),
        day.plusDays(1).atStartOfDay(zone).toInstant(),
    )

    fun window(period: JournalPeriod) = period.endingOn(today)

    fun weekOf(day: LocalDate): DateWindow {
        val monday = CalendarUnit.WEEK.start(day)
        return DateWindow(monday, monday.plusDays(6))
    }

    fun monthOf(day: LocalDate): DateWindow {
        val month = YearMonth.from(day)
        return DateWindow(month.atDay(1), month.atEndOfMonth())
    }

    fun yearOf(day: LocalDate) = DateWindow(day.withDayOfYear(1), day.withDayOfYear(day.lengthOfYear()))
}

internal fun JournalPeriod.endingOn(today: LocalDate): DateWindow {
    val first = when (this) {
        JournalPeriod.TODAY -> today
        JournalPeriod.DAYS_7 -> today.minusDays(6)
        JournalPeriod.DAYS_30 -> today.minusDays(29)
        JournalPeriod.DAYS_90 -> today.minusDays(89)
        JournalPeriod.YEAR -> today.withDayOfYear(1)
        JournalPeriod.ALL -> null
    }
    return DateWindow(first, today)
}

/** Latest window first. Only materialize the requested bars, even for a centuries-old first entry. */
internal enum class CalendarUnit(private val unit: ChronoUnit) {
    DAY(ChronoUnit.DAYS), WEEK(ChronoUnit.WEEKS), MONTH(ChronoUnit.MONTHS);

    fun start(date: LocalDate): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        MONTH -> date.withDayOfMonth(1)
    }

    fun <T> windows(
        first: LocalDate,
        last: LocalDate,
        sizePerWindow: Int,
        bar: (LocalDate, LocalDate) -> T,
    ): List<List<T>> {
        require(first <= last && sizePerWindow > 0)
        val end = start(last)
        val count = unit.between(start(first), end) + 1
        return object : AbstractList<List<T>>() {
            override val size = Math.toIntExact((count + sizePerWindow - 1) / sizePerWindow)
            override fun get(index: Int): List<T> {
                require(index in indices)
                val offset = index.toLong() * sizePerWindow
                return (offset until minOf(count, offset + sizePerWindow)).reversed().map { i ->
                    val base = end.minus(i, unit)
                    bar(maxOf(base, first), minOf(base.plus(1, unit).minusDays(1), last))
                }
            }
        }
    }
}
