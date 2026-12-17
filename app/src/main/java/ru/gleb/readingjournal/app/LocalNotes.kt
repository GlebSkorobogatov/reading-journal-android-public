package ru.gleb.readingjournal.app

import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.forms.pageWithin
import ru.gleb.readingjournal.ui.notes.NoteDraft
import ru.gleb.readingjournal.ui.notes.NoteKind
import ru.gleb.readingjournal.ui.notes.NoteTarget
import java.util.UUID

/** The editor uses the revision it opened with, even after a catalog refresh. */
internal fun CatalogEntry.noteCommand(target: NoteTarget, draft: NoteDraft?): NoteCommand? {
    if (draft?.keepFixtureRating == true || draft?.points?.let { it !in 1..10 } == true) return null
    val change = if (target.kind == NoteKind.REVIEW) {
        val snapshot = cycles.firstOrNull { it.cycle.id.toString() == target.id } ?: return null
        val cycle = snapshot.cycle
        if (draft == null) {
            if (snapshot.review == null && cycle.rating == null) return null
            NoteChange.Review(cycle.id, snapshot.revision, null, cycle.rating.takeIf { snapshot.review != null })
        } else {
            val text = draft.text.takeIf(String::isNotBlank)
            if (draft.page.isNotEmpty() || (text == null && snapshot.review != null)) return null
            NoteChange.Review(cycle.id, snapshot.revision, text, draft.points)
        }
    } else {
        val kind = BookNoteKind.valueOf(target.kind.name)
        val old = target.id?.let { id ->
            notes.firstOrNull { it.id.toString() == id && it.kind == kind } ?: return null
        }
        if (draft == null) {
            if (old == null) return null
            NoteChange.Remove(old.id, old.revision)
        } else {
            if (draft.points != null || draft.text.isBlank()) return null
            val page = if (draft.page.isEmpty()) null else draft.page.pageWithin(1, book.pageCount) ?: return null
            NoteChange.Write(kind, draft.text, page, old?.id, old?.revision)
        }
    }
    return NoteCommand(UUID.randomUUID(), book.id, change)
}

internal fun LocalEdition.noteBook(model: CatalogViewModel) = NoteBook(
    details, cycles,
    save = { target, draft -> model.changeNote(source, target, draft) },
    delete = { target -> model.changeNote(source, target, null) },
)
