package ru.gleb.readingjournal.domain.model

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Ordinary confirmation only. A historical completion is represented by the historical cycle. */
internal data class CompletionFact(
    val cycleId: UUID,
    val confirmedAt: Instant,
    val confirmedOn: LocalDate,
    val active: Boolean,
)

internal sealed interface CycleChange {
    data class Dates(val start: DateValue, val end: DateValue) : CycleChange
}

internal enum class CycleTransition(val from: CycleStatus) : CycleChange {
    START(CycleStatus.WANTED),
    DEFER(CycleStatus.READING),
    RESUME(CycleStatus.DEFERRED),
    COMPLETE(CycleStatus.READING),
    REREAD(CycleStatus.COMPLETE),
    REVOKE(CycleStatus.COMPLETE),
}

internal data class CycleCommand(
    val id: UUID,
    val bookId: UUID,
    val cycleId: UUID,
    val expectedRevision: Long,
    val change: CycleChange,
)

internal enum class CycleProblem { STALE, OPEN_CYCLE, DATES }

internal class CycleConflict(val problem: CycleProblem) : IllegalStateException(problem.name)

internal fun ReadingCycle.transition(action: CycleTransition, today: LocalDate, commandId: UUID): ReadingCycle {
    if (status != action.from) throw CycleConflict(CycleProblem.STALE)
    return when (action) {
        CycleTransition.START -> copy(status = CycleStatus.READING, startedOn = DateValue.Day(today))
        CycleTransition.DEFER -> copy(status = CycleStatus.DEFERRED)
        CycleTransition.RESUME -> copy(status = CycleStatus.READING)
        CycleTransition.COMPLETE -> copy(status = CycleStatus.COMPLETE, endedOn = DateValue.Day(today))
        CycleTransition.REREAD -> ReadingCycle(commandId, bookId, Math.addExact(ordinal, 1), CycleStatus.READING,
            startedOn = DateValue.Day(today), reachedMax = 0)
        CycleTransition.REVOKE -> copy(status = CycleStatus.READING, endedOn = DateValue.Unknown)
    }
}

internal fun ReadingCycle.checkDates(today: LocalDate, firstReading: LocalDate?, lastReading: LocalDate?) {
    val currentDay = DateValue.Day(today)
    if (startedOn.laterThan(currentDay) || endedOn.laterThan(currentDay) || startedOn.laterThan(endedOn) ||
        (firstReading != null && startedOn.laterThan(DateValue.Day(firstReading))) ||
        (lastReading != null && DateValue.Day(lastReading).laterThan(endedOn))) {
        throw CycleConflict(CycleProblem.DATES)
    }
}
