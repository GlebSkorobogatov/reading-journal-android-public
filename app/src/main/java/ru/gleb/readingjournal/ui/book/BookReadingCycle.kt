package ru.gleb.readingjournal.ui.book

import java.time.LocalDate
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.DatePrecision
import ru.gleb.readingjournal.ui.forms.FormField
import ru.gleb.readingjournal.ui.forms.HistoricalDate
import ru.gleb.readingjournal.ui.forms.dateErrors
import ru.gleb.readingjournal.ui.notes.NoteKind
import ru.gleb.readingjournal.ui.notes.NoteRating
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.QuantityUi

/** Presentation snapshot for one reading cycle. */
internal data class BookReadingCycle(
    val id: CycleId,
    val number: Int,
    val status: ReadingStatus,
    val progress: ReachedProgress,
    val history: List<BookReadingSample>,
    val confirmed: QuantityUi,
    val start: HistoricalDate = HistoricalDate(),
    val end: HistoricalDate = HistoricalDate(),
    val initial: Int = 0,
    val rating: Double? = null,
    val review: BookExcerpt? = null,
    val historical: Boolean = false,
    val noteRating: NoteRating? = null,
    val canRevoke: Boolean = false,
    val recordsUnavailable: Boolean = false,
    val confirmedRanges: List<IntRange>? = null,
    val recordingAnchor: Int? = null,
) {
    val label get() = "Цикл $number"

    fun dateIssues(start: HistoricalDate, end: HistoricalDate, today: LocalDate): Map<FormField, String> =
        buildMap {
            putAll(dateErrors(start, end, today))
            if (FormField.START !in this && history.any { start.compareKnown(it.date) > 0 }) {
                put(FormField.START, "Начало позже даты записи чтения")
            }
            if (FormField.END !in this && history.any { end.compareKnown(it.date) < 0 }) {
                put(FormField.END, "Завершение раньше даты записи чтения")
            }
        }
}

internal enum class ReadingCycleAction(
    val label: String,
    val requiredStatus: ReadingStatus,
    val confirmation: String,
) {
    COMPLETE("Завершить прочтение", ReadingStatus.READING, "Подтверждённые страницы и записи останутся в этом цикле."),
    POSTPONE("Отложить", ReadingStatus.READING, "Рубеж и история сохранятся. Позже можно продолжить этот цикл."),
    CONTINUE("Продолжить", ReadingStatus.DEFERRED, "Чтение продолжится в том же цикле."),
    REREAD("Перечитать", ReadingStatus.COMPLETE, "Новый цикл начнётся с нулевого рубежа. Прежняя история сохранится."),
    START("Начать читать", ReadingStatus.WANTED, "Начнётся чтение этой книги. Начальная позиция сохранится."),
    REVOKE("Отменить завершение", ReadingStatus.COMPLETE, "Цикл снова будет открыт. Рубеж и записи сохранятся."),
}

internal fun LocalDate.toHistoricalDate() = HistoricalDate(DatePrecision.DAY, day = this)

internal fun BookDetails.readingCycle(
    start: HistoricalDate = history.minOfOrNull { it.date }?.toHistoricalDate() ?: HistoricalDate(),
    end: HistoricalDate = HistoricalDate(),
    initial: Int = 0,
    rating: Double? = null,
    historical: Boolean = false,
    noteRating: NoteRating? = null,
) = BookReadingCycle(cycleId, cycleNumber, status, progress, history, confirmed, start, end, initial, rating,
    excerpts.firstOrNull { it.type == NoteKind.REVIEW }, historical, noteRating)
