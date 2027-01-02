package ru.gleb.readingjournal.domain.model

import java.time.Instant
import java.util.UUID

internal enum class BookNoteKind { NOTE, QUOTE }

internal data class BookNote(
    val id: UUID,
    val bookId: UUID,
    val kind: BookNoteKind,
    val text: String,
    val page: Int?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val revision: Long = 0,
) {
    init {
        require(text.isNotBlank() && (page == null || page > 0) && revision >= 0)
    }

    fun revise(body: String, reference: Int?, now: Instant) = copy(
        text = body, page = reference, updatedAt = now, revision = Math.addExact(revision, 1L),
    )
}

internal data class CycleReview(
    val cycleId: UUID,
    val text: String,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init { require(text.isNotBlank()) }
}

internal data class NoteCommand(val id: UUID, val bookId: UUID, val change: NoteChange)

internal sealed interface NoteChange {
    // The creation command ID is also the new note ID. Existing IDs always require a revision.
    data class Write(
        val kind: BookNoteKind, val text: String, val page: Int?,
        val noteId: UUID? = null, val revision: Long? = null,
    ) : NoteChange {
        init {
            require((noteId == null) == (revision == null))
            require(text.isNotBlank() && (page == null || page > 0))
        }
    }

    data class Remove(val noteId: UUID, val revision: Long) : NoteChange

    /** Text and rating are independent. Removing review text retains the rating. */
    data class Review(val cycleId: UUID, val revision: Long, val text: String?, val points: Int?) : NoteChange {
        init {
            require(text == null || text.isNotBlank())
            require(points == null || points in 1..10)
        }
    }
}

internal class NoteConflict : IllegalStateException()
