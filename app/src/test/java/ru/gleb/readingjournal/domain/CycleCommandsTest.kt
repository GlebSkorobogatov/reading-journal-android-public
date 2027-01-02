package ru.gleb.readingjournal.domain

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.domain.model.*
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.util.UUID

class CycleCommandsTest {
    private val today = LocalDate.of(2026, 11, 12)
    private val wanted = ReadingCycle(UUID(0, 1), UUID(0, 2), 1, CycleStatus.WANTED,
        initialAnchor = 70, reachedMax = 100)
    private val commandId = UUID(0, 3)

    @Test fun transitionsPreserveCycleIdentityAndNeverDeriveCompletionFromProgress() {
        val reading = wanted.transition(CycleTransition.START, today, commandId)
        assertEquals(wanted.copy(status = CycleStatus.READING, startedOn = DateValue.Day(today)), reading)
        val deferred = reading.transition(CycleTransition.DEFER, today, commandId)
        assertEquals(reading, deferred.transition(CycleTransition.RESUME, today.plusDays(1), commandId))
        assertEquals(CycleProblem.STALE, assertThrows(CycleConflict::class.java) {
            deferred.transition(CycleTransition.COMPLETE, today, commandId)
        }.problem)
        val completed = reading.transition(CycleTransition.COMPLETE, today, commandId)
        assertEquals(DateValue.Day(today), completed.endedOn)
        assertEquals(reading, completed.transition(CycleTransition.REVOKE, today, commandId))
        val reread = completed.transition(CycleTransition.REREAD, today.plusDays(1), commandId)
        assertEquals(ReadingCycle(commandId, wanted.bookId, 2, CycleStatus.READING,
            startedOn = DateValue.Day(today.plusDays(1)), reachedMax = 0), reread)
    }

    @Test fun dateValidationUsesOnlyKnownPrecisionAndRefusesImpossibleOrder() {
        val started = DateValue.Month(YearMonth.of(2026, 11))
        val completed = wanted.copy(status = CycleStatus.COMPLETE, startedOn = started,
            endedOn = DateValue.YearOnly(Year.of(2026)))
        completed.checkDates(today, today.minusDays(7), today)
        assertThrows(CycleConflict::class.java) {
            completed.checkDates(today, today.minusMonths(1), today)
        }
        assertThrows(CycleConflict::class.java) {
            completed.copy(endedOn = DateValue.Day(today.plusDays(1))).checkDates(today, null, null)
        }
        assertThrows(CycleConflict::class.java) {
            completed.copy(endedOn = DateValue.YearOnly(Year.of(2025))).checkDates(today, null, null)
        }
        completed.copy(startedOn = DateValue.Unknown, endedOn = DateValue.Unknown).checkDates(today, today, today)
    }
}
