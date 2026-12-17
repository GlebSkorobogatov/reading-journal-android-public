package ru.gleb.readingjournal.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.gleb.readingjournal.domain.model.CatalogCycle
import ru.gleb.readingjournal.domain.model.PageChange
import ru.gleb.readingjournal.domain.model.PageCommand
import ru.gleb.readingjournal.ui.book.ReadingRecordForm
import ru.gleb.readingjournal.ui.book.ReadingRecordInput
import ru.gleb.readingjournal.ui.overview.CycleId
import java.util.UUID

internal fun LocalEdition.sourceCycle(id: CycleId) = source.cycles.singleOrNull { it.cycle.id.toString() == id.value }

// The history row key is the immutable saved order. Never select a fact by its date or list index.
private fun CatalogCycle.recordId(order: Long) = records.singleOrNull { it.record.savedOrder == order }?.input?.id

internal fun CatalogCycle.saveCommand(
    id: UUID, order: Long?, expectedRevision: Long, range: Boolean, input: ReadingRecordInput,
): PageCommand? {
    val change = when {
        order != null -> PageChange.Edit(recordId(order) ?: return null, expectedRevision, input.range, input.date)
        range -> PageChange.Range(input.range, input.date)
        // Only the end is supplied. The transaction resolves the anchor against all live confirmations.
        else -> PageChange.Position(input.range.last, input.date)
    }
    return PageCommand(id, cycle.bookId, cycle.id, change)
}

internal fun CatalogCycle.deleteCommand(order: Long): PageCommand? {
    val target = recordId(order) ?: return null
    return PageCommand(UUID.randomUUID(), cycle.bookId, cycle.id, PageChange.Delete(target, revision))
}

// Scoped to the editor's navigation entry. A rotation cannot launch another write or lose its result.
internal class RecordSubmission(private val handle: SavedStateHandle) : ViewModel() {
    var saving by mutableStateOf(false)
    var saved by mutableStateOf(false)

    val commandId: UUID
        get() = handle.get<UUID>("commandId") ?: UUID.randomUUID().also { handle["commandId"] = it }

    // A covered range consumes its receipt in F-04. A corrected draft needs a new command ID.
    fun releaseReceipt() { handle.remove<UUID>("commandId") }
}

@Composable
internal fun LocalRecordEditor(form: RecordEditor, source: CatalogCycle, model: CatalogViewModel) {
    val (book, cycle) = form.target
    val submission = viewModel<RecordSubmission>()
    val revision = rememberSaveable { source.revision }
    val busy = submission.saving || submission.saved
    BackHandler(enabled = busy) { }
    LaunchedEffect(submission.saved) {
        if (submission.saved) form.close()
    }
    ReadingRecordForm(book, cycle, form.range, form.original, model::today,
        onClose = { if (!submission.saving && !submission.saved) form.close() },
        saving = busy, onSave = save@{ draft, day ->
            if (!form.isCurrent()) return@save false
            val input = draft.validate(day, cycle, form.range, form.original).input ?: return@save false
            val command = source.saveCommand(submission.commandId, form.original?.id, revision, form.range, input)
                ?: return@save false
            model.saveRecord(submission, command)
            true
        })
}
