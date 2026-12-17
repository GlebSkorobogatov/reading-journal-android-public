package ru.gleb.readingjournal.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import ru.gleb.readingjournal.data.backup.*
import ru.gleb.readingjournal.data.local.LibraryVersion
import java.io.InputStream
import java.time.Clock

internal enum class RestoreUi {
    IDLE, PREPARING, CHOOSE, PICKING, CHECKING, CONFIRM, APPLYING,
    CANCELLED, UNSUPPORTED, TOO_LARGE, INVALID, CHANGED, FAILED, RESTORED, CLEANUP_PENDING,
}

/** One request per ViewModel. Neither a pending picker nor a process restart can confer consent. */
internal class RestoreController(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val begin: suspend () -> LibraryVersion,
    private val replace: suspend (RestoreStage, LibraryVersion) -> Boolean,
) {
    private val mutable = MutableStateFlow(RestoreUi.IDLE)
    val state = mutable.asStateFlow()
    private var version: LibraryVersion? = null
    private var stage: RestoreStage? = null
    private var checking: Job? = null

    fun start() {
        if (mutable.value != RestoreUi.IDLE) return
        mutable.value = RestoreUi.PREPARING
        scope.launch {
            try {
                version = begin()
                mutable.value = RestoreUi.CHOOSE
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: LibraryChanged) {
                finish(RestoreUi.CHANGED)
            } catch (_: Exception) {
                finish(RestoreUi.FAILED)
            }
        }
    }

    fun launchPicker(open: () -> Unit) {
        if (mutable.value != RestoreUi.CHOOSE) return
        mutable.value = RestoreUi.PICKING
        try {
            open()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            finish(RestoreUi.INVALID)
        }
    }

    fun selected(open: (() -> InputStream)?) {
        if (mutable.value != RestoreUi.PICKING) return
        if (open == null) return finish(RestoreUi.CANCELLED)
        mutable.value = RestoreUi.CHECKING
        checking = scope.launch {
            try {
                stage = RestoreStage.read(clock, open)
                mutable.value = RestoreUi.CONFIRM
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: BackupVersionUnsupported) {
                ensureActive()
                finish(RestoreUi.UNSUPPORTED)
            } catch (_: BackupTooLarge) {
                ensureActive()
                finish(RestoreUi.TOO_LARGE)
            } catch (_: Exception) {
                ensureActive()
                finish(RestoreUi.INVALID)
            }
        }
    }

    fun cancel() {
        if (mutable.value == RestoreUi.CHECKING || mutable.value == RestoreUi.CONFIRM) {
            checking?.cancel()
            finish(RestoreUi.CANCELLED)
        }
    }

    fun confirm() {
        if (mutable.value != RestoreUi.CONFIRM) return
        val checked = checkNotNull(stage)
        val expected = checkNotNull(version)
        mutable.value = RestoreUi.APPLYING
        scope.launch {
            try {
                val complete = replace(checked, expected)
                finish(if (complete) RestoreUi.RESTORED else RestoreUi.CLEANUP_PENDING)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: LibraryChanged) {
                finish(RestoreUi.CHANGED)
            } catch (_: Exception) {
                finish(RestoreUi.FAILED)
            }
        }
    }

    private fun finish(result: RestoreUi) {
        stage = null
        version = null
        checking = null
        mutable.value = result
    }

    fun dismiss() {
        if (mutable.value.message() != null) mutable.value = RestoreUi.IDLE
    }
}
