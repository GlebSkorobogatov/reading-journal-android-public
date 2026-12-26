package ru.gleb.readingjournal.ui.overview

import androidx.annotation.DrawableRes
import ru.gleb.readingjournal.domain.model.JournalPeriod
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus

@JvmInline value class BookId(val value: String)
@JvmInline value class CycleId(val value: String)

data class ReadingBook(
    val id: BookId,
    val cycleId: CycleId,
    val title: String,
    val author: String,
    val reachedPage: Int?,
    val totalPages: Int?,
    val confirmedPages: QuantityUi,
    val activityOrder: Int,
    @param:DrawableRes val cover: Int? = null,
    val status: ReadingStatus = ReadingStatus.READING,
    val coverKey: String? = null,
)

data class CurrentlyReadingUi(val books: List<ReadingBook>, val pins: List<BookId>)
data class QuantityUi(val value: Int?, val explanation: String? = null) {
    init { require(value != null || !explanation.isNullOrBlank()) }
}

enum class Period(val label: String) {
    TODAY("Сегодня"), WEEK("7 дней"), MONTH("30 дней"), QUARTER("90 дней"), YEAR("Год"), ALL("Всё время");

    fun step(direction: Direction): Period? = entries.getOrNull(ordinal + direction.offset)
}

internal val Period.journal: JournalPeriod
    get() = when (this) {
        Period.TODAY -> JournalPeriod.TODAY
        Period.WEEK -> JournalPeriod.DAYS_7
        Period.MONTH -> JournalPeriod.DAYS_30
        Period.QUARTER -> JournalPeriod.DAYS_90
        Period.YEAR -> JournalPeriod.YEAR
        Period.ALL -> JournalPeriod.ALL
    }

enum class Direction(val offset: Int, val label: String) {
    PREVIOUS(-1, "Предыдущий период"), NEXT(1, "Следующий период")
}

enum class StatisticsDestination(val route: String, val title: String) {
    ACHIEVEMENTS("Achievements", "Достижения"),
    DYNAMICS("ReadingDynamics", "Динамика чтения"),
    CALENDAR("ActivityCalendar", "Календарь активности"),
    RECORDS("ReadingRecords", "Рекорды")
}

data class XpUi(val level: Int, val title: String, val total: Long, val inLevel: Long, val nextCost: Long)
// Individual page positions fit Int. Totals span multiple books and rereads.
data class MetricUi(val value: Long?, val explanation: String? = null) {
    init { require(value != null || !explanation.isNullOrBlank()) }
}

data class PeriodSnapshot(val pages: MetricUi, val completedCycles: MetricUi)
data class StatisticsUi(
    val xp: XpUi,
    val streak: Int,
    val period: Period,
    val snapshot: PeriodSnapshot,
    val recordsAvailable: Boolean = true,
)
