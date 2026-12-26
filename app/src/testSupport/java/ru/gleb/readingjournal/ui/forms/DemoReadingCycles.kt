package ru.gleb.readingjournal.ui.forms

import java.time.LocalDate
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.ReadingCycleAction
import ru.gleb.readingjournal.ui.book.readingCycle
import ru.gleb.readingjournal.ui.book.toHistoricalDate
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.CycleRating
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.QuantityUi

internal fun DemoEdition.readingCycles(): List<BookReadingCycle> = buildList {
    if (details.status != ReadingStatus.WANTED || draft.historical) {
        add(details.readingCycle(draft.start, draft.end, draft.initial.toIntOrNull() ?: 0,
            cycleRating, historicalCycle, cycleNoteRating)
            .let { if (it.status == ReadingStatus.WANTED) it.copy(status = ReadingStatus.COMPLETE) else it })
    }
    addAll(earlierCycles)
}

internal fun DemoEdition.applyCycleAction(
    cycleId: CycleId,
    action: ReadingCycleAction,
    today: LocalDate,
): DemoEdition? {
    if (details.cycleId != cycleId || details.status != action.requiredStatus) return null
    val date = today.toHistoricalDate()
    return when (action) {
        ReadingCycleAction.COMPLETE -> {
            // Fixed demo records can be dated after the device's current day.
            val latest = details.history.maxOfOrNull { it.date }
            if ((latest != null && latest > today) || draft.start.compareKnown(today) > 0) return null
            copy(details = details.copy(status = ReadingStatus.COMPLETE),
                draft = draft.copy(status = ReadingStatus.COMPLETE, end = date), changedCycle = true)
        }
        ReadingCycleAction.POSTPONE -> copy(details = details.copy(status = ReadingStatus.DEFERRED),
            draft = draft.copy(status = ReadingStatus.DEFERRED), changedCycle = true)
        ReadingCycleAction.CONTINUE -> copy(details = details.copy(status = ReadingStatus.READING),
            draft = draft.copy(status = ReadingStatus.READING), changedCycle = true)
        ReadingCycleAction.REREAD -> {
            val current = readingCycles().first()
            val number = maxOf(current.number, earlierCycles.maxOfOrNull { it.number } ?: 0) + 1
            copy(
                details = details.copy(status = ReadingStatus.READING,
                    cycleId = CycleId("${id.value}-$number"), cycleNumber = number,
                    progress = ReachedProgress(0, details.progress.pages), confirmed = QuantityUi(0),
                    history = emptyList(), excerpts = details.excerpts.filterNot { it == current.review }),
                draft = draft.copy(status = ReadingStatus.READING, initial = "0", start = date, end = HistoricalDate(),
                    previousCompletion = true),
                earlierCycles = listOf(current) + earlierCycles,
                historicalCycle = false,
                cycleRating = null,
                cycleNoteRating = null,
                changedCycle = true,
                corrections = corrections.filterKeys { it != "current" && !it.startsWith("entry-") },
            )
        }
        ReadingCycleAction.START, ReadingCycleAction.REVOKE -> null
    }
}

internal fun DemoEdition.correctCycleDates(
    id: CycleId,
    start: HistoricalDate,
    end: HistoricalDate,
    today: LocalDate,
): DemoEdition? {
    val cycle = readingCycles().firstOrNull { it.id == id } ?: return null
    if (cycle.status != ReadingStatus.COMPLETE && end.precision != DatePrecision.UNKNOWN) return null
    if (cycle.dateIssues(start, end, today).isNotEmpty()) return null
    return if (id == details.cycleId) copy(draft = draft.copy(start = start, end = end))
    else copy(earlierCycles = earlierCycles.map { if (it.id == id) it.copy(start = start, end = end) else it })
}

internal fun DemoEdition.withEarlierFixtures(fixtures: List<CycleRating>): DemoEdition {
    val previous = fixtures.filter { it.ordinal < details.cycleNumber }.sortedByDescending { it.ordinal }
    val start = details.history.minOfOrNull { it.date }?.toHistoricalDate() ?: draft.start
    return copy(
        draft = draft.copy(start = start),
        cycleRating = fixtures.find { it.ordinal == details.cycleNumber }?.rating,
        earlierCycles = if (id.value == "atlas") listOf(
            earlierFixture(1, null).copy(end = HistoricalDate(DatePrecision.YEAR, "2025"))
        ) else previous.map { earlierFixture(it.ordinal, it.rating) },
    )
}

private fun DemoEdition.earlierFixture(number: Int, rating: Double?): BookReadingCycle {
    val atlas = id.value == "library-1"
    val reached = if (atlas) if (number == 1) 480 else 460 else null
    val sample = if (atlas && number == 2) {
        listOf(BookReadingSample(LocalDate.of(2025, 11, 12), 446..460, 15))
    } else emptyList()
    return BookReadingCycle(
        CycleId("${id.value}-$number"), number, ReadingStatus.COMPLETE,
        ReachedProgress(reached, details.progress.pages), sample,
        sample.singleOrNull()?.let { QuantityUi(it.pageCount) }
            ?: QuantityUi(null, "Сведения о подтверждённых страницах не сохранились"),
        end = if (sample.isEmpty()) HistoricalDate() else HistoricalDate(DatePrecision.MONTH, "2025", 11),
        initial = if (atlas && number == 1) 420 else 0,
        rating = rating,
        historical = true,
    )
}

internal fun DemoEdition.correctEarlierPages(pages: Int, answers: Map<String, ConflictAnswer>): List<BookReadingCycle> =
    earlierCycles.map { cycle ->
        val refs = ArchivePages(cycle)
        val atlasFixture = id.value == "library-1" && cycle.number <= 2
        val initialId = if (atlasFixture && cycle.number == 1) "anchor" else refs.initialId
        val reachedId = if (atlasFixture) if (cycle.number == 1) "first" else "second" else refs.reachedId
        val history = cycle.history.mapIndexed { index, sample ->
            val rangeId = if (atlasFixture) "range" else refs.rangeId(index)
            val answer = answers[rangeId] ?: return@mapIndexed sample
            sample.copy(range = answer.value.toInt()..answer.end.toInt())
        }
        cycle.copy(
            initial = answers[initialId]?.value?.toInt() ?: cycle.initial,
            progress = ReachedProgress(answers[reachedId]?.value?.toInt() ?: cycle.progress.reached, pages),
            history = history,
            confirmed = if (history == cycle.history) cycle.confirmed
                else QuantityUi(null, "Пересчёт подтверждений недоступен в демонстрации"),
        )
    }
