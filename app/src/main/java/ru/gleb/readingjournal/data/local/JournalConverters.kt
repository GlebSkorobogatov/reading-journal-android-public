package ru.gleb.readingjournal.data.local

import androidx.room.TypeConverter
import ru.gleb.readingjournal.domain.model.DateValue
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId

internal class JournalConverters {
    @TypeConverter fun day(value: LocalDate): Long = value.toEpochDay()
    @TypeConverter fun readDay(value: Long): LocalDate = LocalDate.ofEpochDay(value)

    @TypeConverter fun instant(value: Instant): String = value.toString()
    @TypeConverter fun readInstant(value: String): Instant = Instant.parse(value)

    @TypeConverter fun zone(value: ZoneId): String = value.id
    @TypeConverter fun readZone(value: String): ZoneId {
        require(value in ZoneId.getAvailableZoneIds()) { "Unavailable journal zone" }
        return ZoneId.of(value)
    }

    @TypeConverter fun cycleDate(value: DateValue): String = when (value) {
        is DateValue.Day -> "DAY:${value.value}"
        is DateValue.Month -> "MONTH:${value.value}"
        is DateValue.YearOnly -> "YEAR:${value.value.value}"
        DateValue.Unknown -> "UNKNOWN"
    }

    @TypeConverter fun readCycleDate(value: String): DateValue = when {
        value == "UNKNOWN" -> DateValue.Unknown
        value.startsWith("DAY:") -> DateValue.Day(LocalDate.parse(value.substringAfter(':')))
        value.startsWith("MONTH:") -> DateValue.Month(YearMonth.parse(value.substringAfter(':')))
        value.startsWith("YEAR:") -> DateValue.YearOnly(Year.of(value.substringAfter(':').toInt()))
        else -> throw IllegalArgumentException("Invalid cycle date")
    }
}
