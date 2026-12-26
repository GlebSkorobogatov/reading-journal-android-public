package ru.gleb.readingjournal.data.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Clock
import java.util.UUID

internal interface CreatedDocument {
    fun read(): InputStream
    fun write(): OutputStream
    fun delete(): Boolean
}

internal enum class ExportResult { SAVED, CANCELLED, FAILED, UNCONFIRMED, TOO_LARGE }

internal class ManualExport(
    private val cache: File,
    private val clock: Clock,
    private val snapshot: suspend () -> BackupPayload,
) {
    suspend fun run(pick: suspend (String) -> CreatedDocument?): ExportResult = withContext(Dispatchers.IO) {
        val file = File.createTempFile("journal-", ".tmp", cache)
        try {
            file.inputStream().use { stage ->
                val (name, digest) = file.outputStream().buffered().use { output ->
                    // Unlink before writing any private text. Only the open descriptors survive,
                    // even if the process dies while the picker is open.
                    check(file.delete())
                    prepare(output)
                }
                val length = stage.channel.size()
                check(length > 0 && stage.matches(length, digest))
                stage.channel.position(0)
                // Validate the exact staged bytes against the receiving path before creating a document.
                // Keep our descriptor open for delivery. RestoreStage owns only the wrapper.
                try {
                    RestoreStage.read(clock) {
                        object : java.io.FilterInputStream(stage) {
                            override fun close() = Unit
                        }
                    }
                } catch (_: BackupTooLarge) {
                    return@withContext ExportResult.TOO_LARGE
                }
                stage.channel.position(0)
                val document = pick(name) ?: return@withContext ExportResult.CANCELLED
                deliver(document, stage, length, digest)
            }
        } finally {
            if (file.exists()) file.delete()
        }
    }

    private suspend fun prepare(output: OutputStream): Pair<String, ByteArray> {
        val payload = snapshot()
        val backup = MarkdownBackup.envelope(payload, clock.instant(), UUID.randomUUID())
        return backup.fileName to MarkdownBackup.write(backup, output)
    }

    private suspend fun deliver(
        document: CreatedDocument, stage: FileInputStream, length: Long, digest: ByteArray,
    ): ExportResult {
        var empty = false
        try {
            // Refuse an unexpected non-empty or unreadable target. Never truncate it or clean it up.
            empty = document.read().use { it.read() == -1 }
            if (!empty) return ExportResult.UNCONFIRMED
            document.write().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = stage.read(buffer)
                    if (size < 0) break
                    output.write(buffer, 0, size)
                }
                output.flush()
            }
            check(document.read().use { it.matches(length, digest) })
            return ExportResult.SAVED
        } catch (failure: Exception) {
            val cleaned = empty && try {
                document.delete()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (failure is CancellationException) throw failure
            return if (cleaned) ExportResult.FAILED else ExportResult.UNCONFIRMED
        }
    }

    private suspend fun InputStream.matches(length: Long, expected: ByteArray): Boolean {
        val digest = sha256()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0L
        while (count < length) {
            currentCoroutineContext().ensureActive()
            val size = read(buffer)
            if (size <= 0) return false
            count += size
            digest.update(buffer, 0, size)
        }
        return count == length && read() == -1 && digest.digest().contentEquals(expected)
    }
}
