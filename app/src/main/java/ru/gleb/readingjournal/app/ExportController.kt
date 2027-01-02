package ru.gleb.readingjournal.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.gleb.readingjournal.data.backup.CreatedDocument
import ru.gleb.readingjournal.data.backup.ExportResult
import ru.gleb.readingjournal.data.backup.ManualExport

internal sealed interface ExportUi {
    data object Idle : ExportUi
    data object Working : ExportUi
    data class Choose(val name: String) : ExportUi
    data class Done(val result: ExportResult) : ExportUi
}

/** Main-thread events. The ViewModel owns a single request across Activity recreation. */
internal class ExportController(private val scope: CoroutineScope, private val export: ManualExport) {
    private val mutable = MutableStateFlow<ExportUi>(ExportUi.Idle)
    val state = mutable.asStateFlow()
    private var waiting: CompletableDeferred<CreatedDocument?>? = null

    fun start() {
        if (mutable.value != ExportUi.Idle) return
        mutable.value = ExportUi.Working
        scope.launch {
            val result = try {
                export.run { name ->
                    withContext(Dispatchers.Main.immediate) {
                        val answer = CompletableDeferred<CreatedDocument?>()
                        waiting = answer
                        mutable.value = ExportUi.Choose(name)
                        try {
                            answer.await()
                        } finally {
                            waiting = null
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ExportResult.FAILED
            }
            mutable.value = ExportUi.Done(result)
        }
    }

    fun launch(request: ExportUi.Choose, open: (String) -> Unit) {
        if (mutable.value != request) return
        mutable.value = ExportUi.Working
        try {
            open(request.name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            waiting?.completeExceptionally(failure)
        }
    }

    fun selected(document: CreatedDocument?) {
        val pending = waiting
        if (pending != null) pending.complete(document)
        else if (mutable.value == ExportUi.Idle && document != null) {
            // A process restart can deliver a result without its private stage. Never take a new snapshot.
            mutable.value = ExportUi.Done(ExportResult.UNCONFIRMED)
        }
    }

    fun dismiss() {
        if (mutable.value is ExportUi.Done) mutable.value = ExportUi.Idle
    }
}
