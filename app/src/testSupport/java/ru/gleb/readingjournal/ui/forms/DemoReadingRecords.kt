package ru.gleb.readingjournal.ui.forms

import java.time.LocalDate
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.ReadingRecordDraft
import ru.gleb.readingjournal.ui.book.confirmedSpans
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.QuantityUi

internal fun DemoEdition.saveReadingRecord(
    cycleId: CycleId,
    recordId: Long?,
    draft: ReadingRecordDraft,
    rangeInput: Boolean,
    today: LocalDate,
): DemoEdition? {
    val cycle = readingCycles().find { it.id == cycleId } ?: return null
    val original = recordId?.let { id -> cycle.history.find { it.id == id } ?: return null }
    if (original == null && (cycle.id != details.cycleId || cycle.status != ReadingStatus.READING)) return null
    val input = draft.validate(today, cycle, rangeInput = rangeInput || original != null, original).input ?: return null
    val neighbors = cycle.history.filter { it.id != recordId }
    val record = BookReadingSample(input.date, input.range, pageCount = when {
        original?.range == input.range -> original.pageCount
        neighbors.any { input.range.overlaps(it.range) } -> null
        cycle.confirmed.value == null || cycle.confirmed.explanation != null -> null
        else -> input.range.last - input.range.first + 1
    }, id = original?.id ?: nextRecordId)
    val history = if (original == null) cycle.history + record else cycle.history.map { entry ->
        when {
            entry.id == original.id -> record
            original.range != record.range && (entry.range.overlaps(original.range) || entry.range.overlaps(record.range)) ->
                entry.copy(pageCount = null)
            else -> entry
        }
    }
    return updateRecordHistory(cycle, history, input.range.last)
        .copy(nextRecordId = if (original == null) nextRecordId - 1 else nextRecordId)
}

internal fun DemoEdition.deleteReadingRecord(cycleId: CycleId, recordId: Long): DemoEdition? {
    val cycle = readingCycles().find { it.id == cycleId } ?: return null
    val original = cycle.history.find { it.id == recordId } ?: return null
    val history = cycle.history.filter { it.id != recordId }.map { entry ->
        if (entry.range.overlaps(original.range)) entry.copy(pageCount = null) else entry
    }
    return updateRecordHistory(cycle, history)
}

private fun IntRange.overlaps(other: IntRange) = first <= other.last && other.first <= last

private fun DemoEdition.updateRecordHistory(
    cycle: BookReadingCycle,
    history: List<BookReadingSample>,
    reachedByRecord: Int? = null,
): DemoEdition {
    val reached = cycle.progress.reached
    val progress = if (reachedByRecord != null && (reached == null || reachedByRecord > reached)) {
        cycle.progress.copy(reached = reachedByRecord)
    } else cycle.progress
    // Only refresh the visible sample total when the map accounts for the fixture's entire count.
    // Overlap attribution is intentionally unavailable for changed confirmations.
    val before = confirmedSpans(cycle.history)
    val after = confirmedSpans(history)
    val confirmed = when {
        before == after -> cycle.confirmed
        cycle.confirmed.explanation == null && cycle.confirmed.value == before.sumOf { it.last - it.first + 1 } ->
            QuantityUi(after.sumOf { it.last - it.first + 1 })
        else -> QuantityUi(null, "Полный объём подтверждений недоступен в демонстрации")
    }
    return if (cycle.id == details.cycleId) {
        copy(details = details.copy(history = history, progress = progress, confirmed = confirmed))
    } else {
        copy(earlierCycles = earlierCycles.map {
            if (it.id == cycle.id) it.copy(history = history, progress = progress, confirmed = confirmed) else it
        })
    }
}
