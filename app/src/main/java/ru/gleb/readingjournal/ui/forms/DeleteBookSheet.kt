package ru.gleb.readingjournal.ui.forms

import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.notes.NoteKind

internal fun BookDetails.deletionSummary(cycles: List<BookReadingCycle>): List<String> {
    return listOf(
        "Циклы — ${cycles.size}",
        "Записи чтения — ${cycles.sumOf { it.history.size }}",
        "Цитаты — ${excerpts.count { it.type == NoteKind.QUOTE }}",
        "Заметки — ${excerpts.count { it.type == NoteKind.NOTE }}",
        "Отзывы — ${cycles.count { it.review != null }}",
        "Оценки — ${cycles.count { it.noteRating != null || it.rating != null }}",
    )
}
