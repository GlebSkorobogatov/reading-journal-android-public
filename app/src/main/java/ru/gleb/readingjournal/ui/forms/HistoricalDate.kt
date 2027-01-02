package ru.gleb.readingjournal.ui.forms

import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal enum class DatePrecision(val label: String) {
    DAY("Точная дата"), MONTH("Месяц и год"), YEAR("Только год"), UNKNOWN("Неизвестна"),
}

private val russian = Locale.forLanguageTag("ru-RU")
private val exactFormat = DateTimeFormatter.ofPattern("d MMMM u 'г.'", russian)

internal fun LocalDate.dateLabel(): String = format(exactFormat)

internal fun Month.russianName(): String =
    getDisplayName(TextStyle.FULL_STANDALONE, russian).replaceFirstChar { it.titlecase(russian) }

/** The editor can contain an incomplete year. Only a selected calendar day is a LocalDate. */
internal data class HistoricalDate(
    val precision: DatePrecision = DatePrecision.UNKNOWN,
    val year: String = "",
    val month: Int? = null,
    val day: LocalDate? = null,
) {
    private val knownYear: Int? get() = when (precision) {
        DatePrecision.UNKNOWN -> null
        DatePrecision.DAY -> day?.year
        DatePrecision.YEAR, DatePrecision.MONTH -> year.trim().toIntOrNull()?.takeIf { it > 0 }
    }
    private val knownMonth: Int? get() = when (precision) {
        DatePrecision.UNKNOWN, DatePrecision.YEAR -> null
        DatePrecision.DAY -> day?.monthValue
        DatePrecision.MONTH -> month?.takeIf { it in 1..12 }
    }

    val monthLabel: String get() = knownMonth?.let { Month.of(it).russianName() } ?: "Выбрать месяц"

    val label: String get() = when (precision) {
        DatePrecision.UNKNOWN -> precision.label
        DatePrecision.DAY -> day?.dateLabel() ?: "Выбрать дату"
        DatePrecision.MONTH -> if (knownMonth != null && knownYear != null) "$monthLabel $knownYear г." else monthLabel
        DatePrecision.YEAR -> knownYear?.let { "$it г." } ?: "Укажите год"
    }

    fun withPrecision(next: DatePrecision): HistoricalDate {
        if (next == precision) return this
        val yearText = if (precision == DatePrecision.DAY) day?.year?.toString().orEmpty() else year
        return when (next) {
            DatePrecision.UNKNOWN, DatePrecision.DAY -> HistoricalDate(next)
            DatePrecision.YEAR -> HistoricalDate(next, yearText)
            DatePrecision.MONTH -> HistoricalDate(next, yearText, knownMonth)
        }
    }

    // Compare at the coarser of the two precisions. Overlapping periods have no forced order.
    fun compareKnown(other: HistoricalDate): Int {
        val years = (knownYear ?: return 0).compareTo(other.knownYear ?: return 0)
        if (years != 0) return years
        val months = (knownMonth ?: return 0).compareTo(other.knownMonth ?: return 0)
        if (months != 0) return months
        return if (precision == DatePrecision.DAY && other.precision == DatePrecision.DAY) {
            (day ?: return 0).compareTo(other.day ?: return 0)
        } else 0
    }

    fun compareKnown(other: LocalDate): Int = compareKnown(HistoricalDate(DatePrecision.DAY, day = other))

    fun error(today: LocalDate): String? = when {
        precision == DatePrecision.UNKNOWN -> null
        precision == DatePrecision.DAY && day == null -> "Выберите день в календаре"
        knownYear == null -> "Введите год целым положительным числом"
        precision == DatePrecision.MONTH && knownMonth == null -> "Выберите месяц"
        compareKnown(today) > 0 -> "Дата чтения не может быть в будущем"
        else -> null
    }
}

internal fun dateErrors(start: HistoricalDate, end: HistoricalDate, today: LocalDate): Map<FormField, String> =
    buildMap {
        start.error(today)?.let { put(FormField.START, it) }
        end.error(today)?.let { put(FormField.END, it) }
        if (isEmpty() && start.compareKnown(end) > 0) {
            put(FormField.END, "Завершение не может быть раньше начала чтения")
        }
    }
