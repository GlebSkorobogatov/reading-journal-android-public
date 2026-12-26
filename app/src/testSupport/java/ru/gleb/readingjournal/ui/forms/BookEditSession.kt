package ru.gleb.readingjournal.ui.forms

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import java.time.LocalDate
import ru.gleb.readingjournal.ui.overview.BookId

/** Owned by the AddBook or EditBook entry. Leaving that entry destroys all tentative changes. */
internal class BookFormViewModel : ViewModel() {
    var session: BookEditSession? = null
        private set

    fun open(id: BookId, source: DemoEdition?) =
        session ?: BookEditSession(id, source).also { session = it }
}

internal class BookEditSession(val id: BookId, val source: DemoEdition?) {
    val original = source?.draft ?: BookDraft()
    var draft by mutableStateOf(original)
        private set
    var plan by mutableStateOf<ConflictPlan?>(null)
        private set
    var answers by mutableStateOf(emptyMap<String, ConflictAnswer>())

    fun change(value: BookDraft) {
        if (value == draft) return
        draft = if (source == null) value else value.copy(status = original.status)
        plan = null
        answers = emptyMap()
    }

    fun prepare() {
        plan = source?.let { conflictPlan(it.details, original, draft.forDisplay(), it.corrections, it.earlierCycles) }
    }

    /** Recheck at confirmation, without relying on the enabled state of the last button. */
    fun confirmed(today: LocalDate): DemoEdition? {
        if (validateDraft(draft, today).isNotEmpty()) return null
        if (source == null) return newEdition(id, draft, today)
        val pending = conflictPlan(source.details, original, draft.forDisplay(), source.corrections, source.earlierCycles)
        if (pending != null && (plan == null || !pending.valid(answers))) return null
        return source.edit(draft, pending?.resolve(answers))
    }
}
