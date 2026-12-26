package ru.gleb.readingjournal.ui.book

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

private val exactDateInput = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

internal fun LocalDate.recordDateInput(): String = format(exactDateInput)

internal data class ReadingRecordDraft(
    val date: String,
    val page: String = "",
    val first: String = "",
    val last: String = "",
) {
    fun exactDate(): LocalDate? = try {
        LocalDate.parse(date.trim(), exactDateInput).takeIf { it.year > 0 }
    } catch (_: DateTimeParseException) {
        null
    }

    fun validate(
        today: LocalDate,
        cycle: BookReadingCycle,
        rangeInput: Boolean,
        original: BookReadingSample?,
    ): ReadingRecordValidation {
        val errors = mutableMapOf<RecordField, String>()
        val exact = exactDate()
        when {
            exact == null -> errors[RecordField.DATE] = "Введите точную дату в формате ДД.ММ.ГГГГ"
            exact > today -> errors[RecordField.DATE] = "Дата чтения не может быть в будущем"
        }
        val limit = cycle.progress.pages
        fun parsePage(text: String, field: RecordField): Int? {
            val number = text.trim().toIntOrNull()
            if (number != null && number > 0 && (limit == null || number <= limit)) return number
            errors[field] = if (limit == null) "Введите целый номер страницы больше нуля"
                else "Введите целый номер страницы от 1 до $limit"
            return null
        }
        val range = if (rangeInput) {
            val start = parsePage(first, RecordField.FIRST)
            val end = parsePage(last, RecordField.LAST)
            when {
                start == null || end == null -> null
                start > end -> {
                    errors[RecordField.LAST] = "Последняя страница должна быть не раньше первой"
                    null
                }
                else -> start..end
            }
        } else {
            val target = parsePage(page, RecordField.PAGE)
            val anchor = cycle.recordingAnchor ?: maxOf(cycle.initial, cycle.history.maxOfOrNull { it.range.last } ?: 0)
            when {
                target == null -> null
                target <= anchor -> {
                    errors[RecordField.PAGE] = "Укажите страницу выше $anchor. Нижний диапазон можно отметить на карте прочтения."
                    null
                }
                else -> (anchor + 1)..target
            }
        }
        if (original == null && range != null && rangeInput &&
            (cycle.confirmedRanges ?: confirmedSpans(cycle.history)).any { range.first >= it.first && range.last <= it.last }
        ) {
            errors[RecordField.LAST] = "Этот диапазон уже подтверждён"
        }
        val input = if (errors.isEmpty() && exact != null && range != null) ReadingRecordInput(exact, range) else null
        return ReadingRecordValidation(input, errors)
    }
}

internal enum class RecordField { PAGE, FIRST, LAST, DATE }

internal data class ReadingRecordInput(val date: LocalDate, val range: IntRange)

internal data class ReadingRecordValidation(
    val input: ReadingRecordInput?,
    val errors: Map<RecordField, String>,
)

/** Contiguous runs for painting the map from visible records. */
internal fun confirmedSpans(history: List<BookReadingSample>): List<IntRange> {
    val sorted = history.map { it.range }.sortedBy { it.first }
    return buildList {
        for (range in sorted) {
            val previous = lastOrNull()
            if (previous != null && range.first.toLong() <= previous.last.toLong() + 1) {
                this[lastIndex] = previous.first..maxOf(previous.last, range.last)
            } else {
                add(range)
            }
        }
    }
}

internal data class ReadingMapSpan(val range: IntRange, val confirmed: Boolean)

internal fun readingMapSpans(confirmed: List<IntRange>, total: Int?): List<ReadingMapSpan> = buildList {
    var next = 1L
    for (span in confirmed) {
        if (next < span.first) add(ReadingMapSpan(next.toInt() until span.first, false))
        add(ReadingMapSpan(span, true))
        next = span.last.toLong() + 1
    }
    if (total != null && next <= total) add(ReadingMapSpan(next.toInt()..total, false))
}
