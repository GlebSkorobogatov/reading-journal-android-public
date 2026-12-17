@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package ru.gleb.readingjournal.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

@Serializable
internal data class BackupEnvelope(
    val format: String,
    val formatVersion: Int,
    val schemaVersion: Int,
    val exportId: String,
    val createdAt: String,
    val payloadSha256: String,
    val payload: BackupPayload,
) {
    val fileName: String get() = "reading-journal-${createdAt.take(10)}-$exportId.md"
}

internal fun sha256() = MessageDigest.getInstance("SHA-256")

/** Fixed v1 encoding. The human section contains no interpolated user text or Markdown. */
internal object MarkdownBackup {
    private const val FORMAT = "reading-journal-backup"
    private const val OPEN = "```json\n"
    private const val CLOSE = "\n```\n"
    private val discard = object : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    fun envelope(payload: BackupPayload, now: Instant, id: UUID): BackupEnvelope {
        payload.validate(now)
        return BackupEnvelope(FORMAT, 1, 1, id.toString(), now.toString(), payloadHash(payload), payload)
    }

    fun payloadHash(payload: BackupPayload): String {
        val digest = sha256()
        Json.encodeToStream(payload, DigestOutputStream(discard, digest))
        return digest.digest().toHexString()
    }

    /** Streams directly to the private stage and returns a second digest over the entire document. */
    fun write(backup: BackupEnvelope, output: OutputStream): ByteArray {
        val digest = sha256()
        val stream = DigestOutputStream(output, digest)
        val summary = with(backup.payload) {
            "# Читательский дневник\n\nРезервная копия от ${backup.createdAt}. " +
                "Книг — ${books.size}, записей чтения — ${records.size}.\n\n" +
                "Файл без обложек и пароля. Изменение текста нарушит проверку копии.\n\n"
        }
        stream.write((summary + OPEN).toByteArray())
        Json.encodeToStream(backup, stream)
        stream.write(CLOSE.toByteArray())
        stream.flush()
        return digest.digest()
    }

    /** Contract check for v1 bytes in memory. No document picker, database or restore operation. */
    fun checkedPayload(bytes: ByteArray): BackupPayload {
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        require(text.endsWith(CLOSE))
        val body = text.substringAfter(OPEN, "").removeSuffix(CLOSE)
        body.checkJsonBudget()
        val document = Json.decodeFromString<BackupEnvelope>(body)
        require(document.format == FORMAT)
        if (document.formatVersion != 1 || document.schemaVersion != 1) throw BackupVersionUnsupported()
        document.exportId.checkUuid()
        val expected = envelope(document.payload, Instant.parse(document.createdAt), UUID.fromString(document.exportId))
        require(document == expected)
        // Canonical bytes also reject duplicate fields, coercion, reordering and extra Markdown.
        require(write(expected, discard).contentEquals(sha256().digest(bytes)))
        return document.payload
    }
}
