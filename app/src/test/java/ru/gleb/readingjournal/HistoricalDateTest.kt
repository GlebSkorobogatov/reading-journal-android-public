package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.ui.forms.*

class HistoricalDateTest {
    private val today = LocalDate.of(2026, 6, 15)
    private val unknown = HistoricalDate()
    private fun year(value: String) = HistoricalDate(DatePrecision.YEAR, value)
    private fun month(value: Int, year: String = "2026") = HistoricalDate(DatePrecision.MONTH, year, value)
    private fun exact(value: LocalDate) = HistoricalDate(DatePrecision.DAY, day = value)

    @Test fun precisionDescribesOnlyWhatWasEntered() {
        val leapDay = exact(LocalDate.of(2024, 2, 29))
        val february = leapDay.withPrecision(DatePrecision.MONTH)
        val wholeYear = february.withPrecision(DatePrecision.YEAR)
        assertEquals(month(2, "2024"), february)
        assertEquals(year("2024"), wholeYear)
        assertEquals(unknown, wholeYear.withPrecision(DatePrecision.UNKNOWN))
        assertEquals("29 февраля 2024 г.", leapDay.label)
        assertEquals("Февраль 2024 г.", february.label)
        assertEquals("2024 г.", wholeYear.label)
        assertEquals("Неизвестна", unknown.label)
        assertNull(wholeYear.withPrecision(DatePrecision.MONTH).month)
        assertNull(february.withPrecision(DatePrecision.DAY).day)
    }

    @Test fun invalidYearAndMissingPartsAreErrorsOnlyForSelectedPrecision() {
        listOf("", " ", "-1", "0", "2.5", "2147483648", "неизвестно").forEach {
            assertEquals(setOf(FormField.START), dateErrors(year(it), unknown, today).keys)
        }
        listOf(month(0), month(13), month(2, ""), HistoricalDate(DatePrecision.MONTH, "2020")).forEach {
            assertEquals(setOf(FormField.END), dateErrors(unknown, it, today).keys)
        }
        assertEquals(listOf(FormField.START, FormField.END),
            dateErrors(HistoricalDate(DatePrecision.DAY), year(""), today).keys.toList())
        assertTrue(dateErrors(unknown, unknown, today).isEmpty())
    }

    @Test fun calendarAcceptsPastAndTodayAndRejectsFutureAtEachPrecision() {
        listOf(exact(today.plusDays(1)), month(7), year("2027")).forEach {
            assertEquals(setOf(FormField.START), dateErrors(it, unknown, today).keys)
        }
        listOf(exact(today), month(6), year("2026"), exact(LocalDate.of(1899, 1, 1)), year("1")).forEach {
            assertTrue(dateErrors(it, unknown, today).isEmpty())
        }
    }

    @Test fun overlappingPeriodsDoNotImplyOrder() {
        val candidates = listOf(unknown, year("2026"), month(6), exact(today))
        for (start in candidates) {
            for (end in candidates) {
                assertTrue(dateErrors(start, end, today).isEmpty())
                assertEquals(0, end.compareKnown(today))
            }
        }
    }

    @Test fun completionBeforeStartIsRejectedAtFinestSharedPrecision() {
        val pairs = listOf(
            exact(today) to exact(today.minusDays(1)),
            exact(today) to month(5),
            month(6) to exact(today.minusMonths(1)),
            month(1) to year("2025"),
            year("2026") to month(12, "2025"),
        )
        for ((start, end) in pairs) {
            assertEquals(setOf(FormField.END), dateErrors(start, end, today).keys)
            assertTrue(dateErrors(end, start, today).isEmpty())
        }
    }
}
