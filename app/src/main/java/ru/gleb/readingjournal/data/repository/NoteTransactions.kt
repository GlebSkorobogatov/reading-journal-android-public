package ru.gleb.readingjournal.data.repository

import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.domain.model.*
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.UUID

private fun NoteCommand.receipt(): NoteReceipt {
    // Text is the last field and nullable review text has a separate presence flag.
    val payload = when (val edit = change) {
        is NoteChange.Write -> "write/${edit.noteId}/${edit.revision}/${edit.kind}/${edit.page}/${edit.text}"
        is NoteChange.Remove -> "remove/${edit.noteId}/${edit.revision}"
        is NoteChange.Review -> "review/${edit.cycleId}/${edit.revision}/${edit.points}/${edit.text != null}/${edit.text.orEmpty()}"
    }
    val digest = MessageDigest.getInstance("SHA-256").digest("$id/$bookId/$payload".toByteArray())
    return NoteReceipt(id, bookId, Base64.getEncoder().encodeToString(digest))
}

/** Execute inside the catalog transaction. Technical timestamps never lock the journal zone. */
internal suspend fun JournalDao.applyNote(command: NoteCommand, now: Instant) {
    val (id, bookId, change) = command
    val token = command.receipt()
    noteReceipt(id)?.let {
        require(it == token)
        return
    }
    val book = book(bookId)?.book ?: throw NoteConflict()
    when (change) {
        is NoteChange.Write -> {
            require(change.page == null || change.page in 1..book.pageCount)
            if (change.noteId == null) {
                insert(BookNoteRow(BookNote(id, bookId, change.kind, change.text, change.page, now, now)))
            } else {
                val old = note(bookId, change.noteId)?.note ?: throw NoteConflict()
                if (old.kind != change.kind || old.revision != change.revision) throw NoteConflict()
                check(update(BookNoteRow(old.revise(change.text, change.page, now))) == 1)
            }
        }
        is NoteChange.Remove -> {
            if (removeNote(bookId, change.noteId, change.revision) != 1) throw NoteConflict()
        }
        is NoteChange.Review -> reviseReview(bookId, change, now)
    }
    insert(token)
}

private suspend fun JournalDao.reviseReview(bookId: UUID, edit: NoteChange.Review, now: Instant) {
    val stored = cycle(bookId, edit.cycleId) ?: throw NoteConflict()
    if (stored.revision != edit.revision) throw NoteConflict()
    val cycle = stored.cycle
    val old = review(cycle.id)?.review
    when {
        edit.text == null && old != null -> {
            require(edit.points == cycle.rating)
            check(removeReview(cycle.id) == 1)
        }
        edit.text == null -> require(edit.points != null || cycle.rating != null)
        old == null -> insert(ReviewRow(CycleReview(cycle.id, edit.text, now, now)))
        old.text != edit.text -> check(update(ReviewRow(old.copy(text = edit.text, updatedAt = now))) == 1)
    }
    val time = when (edit.points) {
        null -> null
        cycle.rating -> cycle.ratedAt
        else -> now
    }
    check(update(stored.copy(cycle = cycle.copy(rating = edit.points, ratedAt = time),
        revision = Math.addExact(stored.revision, 1L))) == 1)
}
