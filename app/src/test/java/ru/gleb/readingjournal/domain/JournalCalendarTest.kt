package ru.gleb.readingjournal.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gleb.readingjournal.data.local.JournalConverters
import ru.gleb.readingjournal.domain.model.DateValue
import ru.gleb.readingjournal.domain.model.DateWindow
import ru.gleb.readingjournal.domain.model.DayBounds
import ru.gleb.readingjournal.domain.model.JournalCalendar
import ru.gleb.readingjournal.domain.model.JournalPeriod
import ru.gleb.readingjournal.domain.model.RecordInput
import ru.gleb.readingjournal.domain.model.RecordOrigin
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.UUID

class JournalCalendarTest {
    private val utc = ZoneId.of("UTC")
    private val berlin = ZoneId.of("Europe/Berlin")
    private val urals = ZoneId.of("Asia/Yekaterinburg")

    private fun at(instant: String, zone: ZoneId) =
        JournalCalendar(Clock.fixed(Instant.parse(instant), ZoneId.of("America/New_York")), zone)

    @Test fun midnightUsesTheJournalZoneAndOneExactDay() {
        val before = at("2024-02-28T18:59:59.999999999Z", urals)
        val after = at("2024-02-28T19:00:00Z", urals)
        val leap = LocalDate.of(2024, 2, 29)
        assertEquals(LocalDate.of(2024, 2, 28), before.today)
        assertEquals(leap, after.today)
        assertEquals(LocalDate.of(2024, 2, 28), at("2024-02-28T19:00:00Z", utc).today)
        assertThrows(IllegalArgumentException::class.java) { before.requireReadingDay(leap) }
        after.requireReadingDay(leap)
        after.requireReadingDay(LocalDate.of(1999, 12, 31))
    }

    @Test fun berlinSpringGapAndAutumnOverlapUseTwoLocalMidnights() {
        val calendar = at("2026-03-29T01:00:00Z", berlin)
        val spring = calendar.dayBounds(LocalDate.of(2026, 3, 29))
        val autumn = calendar.dayBounds(LocalDate.of(2026, 10, 25))
        assertEquals(DayBounds(Instant.parse("2026-03-28T23:00:00Z"), Instant.parse("2026-03-29T22:00:00Z")), spring)
        assertEquals(DayBounds(Instant.parse("2026-10-24T22:00:00Z"), Instant.parse("2026-10-25T23:00:00Z")), autumn)
        assertEquals(23L, Duration.between(spring.startInclusive, spring.endExclusive).toHours())
        assertEquals(25L, Duration.between(autumn.startInclusive, autumn.endExclusive).toHours())
        assertEquals(LocalDate.of(2026, 3, 30), at("2026-03-29T22:00:00Z", berlin).today)
        assertEquals(LocalDate.of(2026, 10, 25), at("2026-10-25T22:59:59Z", berlin).today)
    }

    @Test fun allSixWindowsEndTodayEvenAcrossDstOrNewYear() {
        val calendar = at("2026-03-29T21:59:59Z", berlin)
        val end = LocalDate.of(2026, 3, 29)
        val starts = listOf("2026-03-29", "2026-03-23", "2026-02-28", "2025-12-30", "2026-01-01", null)
        assertEquals(
            starts.map { DateWindow(it?.let(LocalDate::parse), end) },
            JournalPeriod.entries.map(calendar::window),
        )
        val january = at("2025-12-31T23:00:00Z", berlin)
        assertEquals(DateWindow(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1)), january.window(JournalPeriod.YEAR))
    }

    @Test fun calendarWeekMonthAndFullYearAreDifferentFromRollingWindows() {
        val calendar = at("2024-02-29T12:00:00Z", utc)
        val week = DateWindow(LocalDate.of(2025, 12, 29), LocalDate.of(2026, 1, 4))
        assertEquals(week, calendar.weekOf(LocalDate.of(2026, 1, 4)))
        assertEquals(week, calendar.weekOf(LocalDate.of(2025, 12, 29)))
        assertEquals(DateWindow(LocalDate.of(2024, 2, 1), LocalDate.of(2024, 2, 29)), calendar.monthOf(calendar.today))
        assertEquals(DateWindow(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)), calendar.yearOf(calendar.today))
    }

    @Test fun unavailableZoneOrRawOffsetCannotSilentlyReplaceTheJournalZone() {
        val codecs = JournalConverters()
        assertThrows(IllegalArgumentException::class.java) { codecs.readZone("Mars/Olympus") }
        assertThrows(IllegalArgumentException::class.java) { codecs.readZone("+05:00") }
        assertThrows(IllegalArgumentException::class.java) { at("2024-01-01T00:00:00Z", ZoneOffset.UTC) }
        assertEquals(urals, codecs.readZone("Asia/Yekaterinburg"))
    }

    @Test fun historicalPrecisionRoundTripsWithoutAnInventedDay() {
        val codecs = JournalConverters()
        val day = DateValue.Day(LocalDate.of(2024, 2, 29))
        val month = DateValue.Month(YearMonth.of(2024, 2))
        val year = DateValue.YearOnly(Year.of(2024))
        val history = listOf(day, month, year, DateValue.Unknown)
        val encoded = listOf("DAY:2024-02-29", "MONTH:2024-02", "YEAR:2024", "UNKNOWN")
        assertEquals(encoded, history.map(codecs::cycleDate))
        assertEquals(history, encoded.map(codecs::readCycleDate))
        assertFalse(day.laterThan(month))
        assertFalse(month.laterThan(year))
        assertFalse(year.laterThan(DateValue.Unknown))
        assertTrue(day.laterThan(DateValue.Month(YearMonth.of(2024, 1))))
        assertThrows(DateTimeParseException::class.java) { codecs.readCycleDate("DAY:2025-02-29") }
        assertThrows(IllegalArgumentException::class.java) { codecs.readCycleDate("APPROX:2024") }
        assertThrows(IllegalArgumentException::class.java) { codecs.readCycleDate("YEAR:0") }
    }

    @Test fun invalidInclusiveIntervalsAreRejectedBeforeWriting() {
        val id = UUID(0, 1)
        val leap = LocalDate.of(2024, 2, 29)
        fun input(first: Int, last: Int) = RecordInput(id, id, id, leap, first, last, RecordOrigin.RANGE)
        assertThrows(IllegalArgumentException::class.java) { input(0, 10) }
        assertThrows(IllegalArgumentException::class.java) { input(20, 19) }
        assertEquals(1, input(1, 1).rangeEnd)
    }
}
