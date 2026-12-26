package ru.gleb.readingjournal.ui.notes

import java.text.NumberFormat
import java.time.Instant
import java.util.Locale
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookExcerpt
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.forms.pageWithin
import ru.gleb.readingjournal.ui.overview.BookId

internal enum class NoteKind(val label: String, val plural: String) {
    NOTE("Заметка", "Заметки"), QUOTE("Цитата", "Цитаты"), REVIEW("Отзыв", "Отзывы"),
}

/** A review target is a cycle ID. A note or quote target is an entry ID, or null when creating. */
internal data class NoteTarget(val kind: NoteKind, val id: String? = null)

internal data class NoteRating(val points: Int, val recordedAt: Instant?) {
    init { require(points in 1..10) }
    val stars get() = points / 2.0
}

internal fun BookReadingCycle.ratingLabel(): String? = noteRating?.let { "${it.points} из 10" }
    ?: rating?.let { NumberFormat.getNumberInstance(Locale.forLanguageTag("ru-RU")).format(it) }

internal data class NoteRow(
    val bookId: BookId,
    val bookTitle: String,
    val bookAuthor: String,
    val target: NoteTarget,
    val excerpt: BookExcerpt?,
    val cycle: BookReadingCycle? = null,
) {
    val key = "${bookId.value}:${target.kind.name}:${target.id}"
    val date = excerpt?.createdAt ?: cycle?.noteRating?.recordedAt ?: Instant.EPOCH
}

internal fun noteRows(
    bookId: BookId,
    title: String,
    author: String,
    excerpts: List<BookExcerpt>,
    cycles: List<BookReadingCycle>,
): List<NoteRow> = excerpts.filter { it.type != NoteKind.REVIEW }.map {
    NoteRow(bookId, title, author, NoteTarget(it.type, it.id), it)
} + cycles.filter { it.review != null || it.ratingLabel() != null }.map {
    NoteRow(bookId, title, author, NoteTarget(NoteKind.REVIEW, it.id.value), it.review, it)
}

internal fun filterNotes(rows: List<NoteRow>, query: String, kind: NoteKind?, oldestFirst: Boolean): List<NoteRow> {
    val text = query.trim()
    val chronological = compareBy(NoteRow::date, NoteRow::key)
    return rows.filter {
        (kind == null || it.target.kind == kind) &&
            (text.isEmpty() || it.excerpt?.text?.contains(text, ignoreCase = true) == true)
    }.sortedWith(if (oldestFirst) chronological else chronological.reversed())
}

internal data class NoteDraft(
    val text: String = "",
    val page: String = "",
    val points: Int? = null,
    val keepFixtureRating: Boolean = false,
)

internal data class NoteSource(val excerpt: BookExcerpt?, val cycle: BookReadingCycle?, val pageLimit: Int?) {
    val initial = NoteDraft(excerpt?.text.orEmpty(), excerpt?.page?.toString().orEmpty(),
        cycle?.noteRating?.points, keepFixtureRating = cycle?.rating != null)

    fun pageError(draft: NoteDraft): String? =
        if (cycle != null || draft.page.isEmpty() || draft.page.pageWithin(1, pageLimit ?: Int.MAX_VALUE) != null) null
        else pageLimit?.let { "Укажите целую страницу от 1 до $it" } ?: "Укажите положительный целый номер страницы"

    fun canSave(draft: NoteDraft): Boolean {
        if (pageError(draft) != null || draft.points?.let { it !in 1..10 } == true) return false
        if (cycle == null) return draft.points == null && !draft.keepFixtureRating && draft.text.isNotBlank()
        if (draft.keepFixtureRating && (cycle.rating == null || draft.points != null)) return false
        return draft.text.isNotBlank() || (excerpt == null &&
            (draft.points != null || initial.points != null || initial.keepFixtureRating))
    }
}

internal fun noteSource(
    details: BookDetails, cycles: List<BookReadingCycle>, target: NoteTarget,
): NoteSource? {
    if (target.kind == NoteKind.REVIEW) {
        val cycle = cycles.firstOrNull { it.id.value == target.id } ?: return null
        return NoteSource(cycle.review, cycle, null)
    }
    val excerpt = target.id?.let { entryId ->
        details.excerpts.firstOrNull { it.type == target.kind && it.id == entryId } ?: return null
    }
    return NoteSource(excerpt, null, details.progress.pages)
}
