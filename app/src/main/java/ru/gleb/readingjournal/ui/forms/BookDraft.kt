package ru.gleb.readingjournal.ui.forms

import ru.gleb.readingjournal.ui.library.LibraryTag
import java.time.LocalDate
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus

internal enum class BookFormat(val label: String) {
    PAPER("Бумажная"), DIGITAL("Электронная"), BOTH("Оба формата"), UNSPECIFIED("Не указан"),
}

internal class CoverSelection(val bytes: ByteArray, val preview: androidx.compose.ui.graphics.ImageBitmap)

/** The selected original stays in memory until the form is saved or discarded. */
internal data class BookDraft(
    val title: String = "",
    val author: String = "",
    val pages: String = "",
    val initial: String = "0",
    val status: ReadingStatus? = null,
    val cover: Int? = null,
    val format: BookFormat = BookFormat.UNSPECIFIED,
    val publisher: String = "",
    val publicationYear: String = "",
    val translator: String = "",
    val isbn: String = "",
    val edition: String = "",
    val start: HistoricalDate = HistoricalDate(),
    val end: HistoricalDate = HistoricalDate(),
    val previousCompletion: Boolean = false,
    val tags: Set<LibraryTag> = emptySet(),
    val coverKey: String? = null,
    val selectedCover: CoverSelection? = null,
) {
    val historical: Boolean get() = status == ReadingStatus.COMPLETE ||
        (status == ReadingStatus.WANTED && previousCompletion)
    val hasExtras: Boolean get() = format != BookFormat.UNSPECIFIED ||
        listOf(publisher, publicationYear, translator, isbn, edition).any { it.isNotBlank() }

    // Changing the selected status and back must not lose entered dates. Drop inactive
    // controls only at the commit boundary, so they cannot become cycle facts.
    fun forDisplay(): BookDraft = copy(
        title = title.trim(), author = author.trim(), pages = pages.trim(), initial = initial.trim(),
        start = if (historical) start else HistoricalDate(),
        end = if (historical) end else HistoricalDate(),
    )
}

internal enum class FormField { TITLE, AUTHOR, PAGES, INITIAL, STATUS, START, END }

internal fun validateDraft(draft: BookDraft, today: LocalDate, storedInitial: Int? = null): Map<FormField, String> = buildMap {
    if (draft.title.isBlank()) put(FormField.TITLE, "Введите название книги")
    if (draft.author.isBlank()) put(FormField.AUTHOR, "Укажите автора")
    val total = draft.pages.trim().toIntOrNull()
    val initial = draft.initial.trim().toIntOrNull()
    if (total == null || total <= 0) put(FormField.PAGES, "Введите целое число больше нуля")
    when {
        initial == null || initial < 0 -> put(FormField.INITIAL, "Введите целое число от нуля")
        total != null && total > 0 && initial > total && initial != storedInitial -> put(FormField.INITIAL, "Укажите страницу от 0 до $total")
    }
    if (draft.status == null) put(FormField.STATUS, "Выберите статус книги")
    if (draft.historical) putAll(dateErrors(draft.start, draft.end, today))
}
