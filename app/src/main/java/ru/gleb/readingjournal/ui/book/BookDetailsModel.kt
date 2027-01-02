package ru.gleb.readingjournal.ui.book

import java.time.Instant
import java.time.LocalDate
import ru.gleb.readingjournal.ui.notes.NoteKind
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.QuantityUi

internal enum class BookTab(val label: String) {
    READING("Чтение"), STATISTICS("Статистика"), NOTES("Записи");
}

/** The saved range and its known contribution are independent. */
internal data class BookReadingSample(
    val date: LocalDate,
    val range: IntRange,
    val pageCount: Int?,
    val id: Long = 0,
)

internal data class BookExcerpt(
    val id: String,
    val type: NoteKind,
    val text: String,
    val page: Int? = null,
    val createdAt: Instant = Instant.EPOCH,
)

internal data class BookDetails(
    val id: BookId,
    val title: String,
    val author: String,
    val status: ReadingStatus,
    val cover: Int?,
    val progress: ReachedProgress,
    val history: List<BookReadingSample>,
    val excerpts: List<BookExcerpt>,
    val confirmed: QuantityUi,
    val cycleNumber: Int = 1,
    val cycleId: CycleId = CycleId("${id.value}-$cycleNumber"),
    val coverKey: String? = null,
    val historyTitle: String = "История чтения",
    val unknownContribution: String = "Вклад записи неизвестен",
)
