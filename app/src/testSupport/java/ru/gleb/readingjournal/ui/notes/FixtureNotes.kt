package ru.gleb.readingjournal.ui.notes

import java.time.Instant
import ru.gleb.readingjournal.ui.book.BookExcerpt
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.forms.readingCycles
internal fun DemoEdition.noteSource(target: NoteTarget) = noteSource(details, readingCycles(), target)

internal fun DemoEdition.saveNote(target: NoteTarget, draft: NoteDraft, now: Instant): DemoEdition? {
    val source = noteSource(target) ?: return null
    if (!source.canSave(draft)) return null
    if (draft == source.initial) return this
    val cycle = source.cycle
    if (cycle != null) {
        val review = draft.text.takeIf(String::isNotBlank)?.let { text ->
            source.excerpt?.copy(text = text) ?: BookExcerpt("review", NoteKind.REVIEW, text, createdAt = now)
        }
        val score = draft.points?.let { points ->
            cycle.noteRating?.takeIf { it.points == points } ?: NoteRating(points, now)
        }
        return replaceReview(cycle, review, if (draft.keepFixtureRating) cycle.rating else null, score)
    }
    val page = draft.page.toIntOrNull()
    val existing = source.excerpt
    if (existing != null) {
        return copy(details = details.copy(excerpts = details.excerpts.map {
            if (it.id == existing.id) existing.copy(text = draft.text, page = page) else it
        }))
    }
    val excerpt = BookExcerpt("entry-$nextExcerptId", target.kind, draft.text, page, now)
    return copy(details = details.copy(excerpts = details.excerpts + excerpt), nextExcerptId = nextExcerptId + 1)
}

internal fun DemoEdition.deleteNote(target: NoteTarget): DemoEdition? {
    val source = noteSource(target) ?: return null
    val cycle = source.cycle
    if (cycle != null) {
        return if (source.excerpt != null) replaceReview(cycle, null, cycle.rating, cycle.noteRating)
        else if (cycle.ratingLabel() != null) replaceReview(cycle, null, null, null) else null
    }
    val excerpt = source.excerpt ?: return null
    return copy(details = details.copy(excerpts = details.excerpts - excerpt))
}

private fun DemoEdition.replaceReview(
    cycle: BookReadingCycle,
    review: BookExcerpt?,
    fixtureRating: Double?,
    score: NoteRating?,
): DemoEdition = if (cycle.id == details.cycleId) {
    copy(details = details.copy(excerpts = details.excerpts.filterNot { it.type == NoteKind.REVIEW } + listOfNotNull(review)),
        cycleRating = fixtureRating, cycleNoteRating = score)
} else {
    copy(earlierCycles = earlierCycles.map {
        if (it.id == cycle.id) it.copy(review = review, rating = fixtureRating, noteRating = score) else it
    })
}
