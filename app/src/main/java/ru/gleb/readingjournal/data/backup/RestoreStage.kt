package ru.gleb.readingjournal.data.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ru.gleb.readingjournal.data.local.JournalConverters
import ru.gleb.readingjournal.domain.model.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal class BackupVersionUnsupported : IllegalArgumentException()
internal class BackupTooLarge : IllegalArgumentException()

// Limits apply before JSON allocation. See ADR-08 for the memory and CursorWindow budgets.
internal const val MAX_DOCUMENT = 8 * 1024 * 1024
internal const val MAX_OBJECTS = 32_768
internal const val MAX_ROW = 512 * 1024

/** The only input is a single read-only stream. No Uri or grant survives the check. */
internal class RestoreStage private constructor(private val data: BackupPayload, private val hash: String) {
    fun verified(now: Instant): BackupPayload {
        check(MarkdownBackup.payloadHash(data) == hash)
        data.checkForRestore(now)
        return data
    }

    companion object {
        suspend fun read(clock: Clock, open: () -> InputStream): RestoreStage = withContext(Dispatchers.IO) {
            val bytes = open().use { it.readBounded() }
            val payload = MarkdownBackup.checkedPayload(bytes)
            payload.checkForRestore(clock.instant())
            RestoreStage(payload, MarkdownBackup.payloadHash(payload))
        }
    }
}

private suspend fun InputStream.readBounded(): ByteArray {
    val limit = minOf(MAX_DOCUMENT.toLong(), Runtime.getRuntime().maxMemory() / 24).toInt()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        currentCoroutineContext().ensureActive()
        val size = read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
        if (size == -1) return output.toByteArray()
        if (size !in 1..buffer.size || size > limit - output.size()) throw BackupTooLarge()
        output.write(buffer, 0, size)
    }
}

/** v1 has envelope / payload / array / row. Count only structural tokens outside strings. */
internal fun String.checkJsonBudget() {
    val stack = CharArray(4)
    var depth = 0
    var objects = 0
    var start = 0
    var quoted = false
    var escape = false
    for (i in indices) {
        val ch = this[i]
        if (quoted) {
            if (escape) escape = false
            else if (ch == '\\') escape = true
            else if (ch == '"') quoted = false
            continue
        }
        when (ch) {
            '"' -> quoted = true
            '{', '[' -> {
                if (depth == stack.size || ++objects > MAX_OBJECTS) throw BackupTooLarge()
                stack[depth++] = ch
                if (depth == 4 || (depth == 3 && ch == '{')) start = i
            }
            '}', ']' -> {
                require(depth > 0 && stack[depth - 1] == (if (ch == '}') '{' else '['))
                if (depth >= 3 && ch == '}' && i - start + 1 > MAX_ROW) throw BackupTooLarge()
                depth--
            }
        }
    }
    require(depth == 0 && !quoted)
}

internal fun String.uuid() = UUID.fromString(this)

internal fun BackupPayload.checkForRestore(now: Instant) {
    // The author's export clock is untrusted. Use the imported zone, never the phone's zone.
    validate(now)
    val zone = ZoneId.of(settings.zone)
    val today = DateValue.Day(now.atZone(zone).toLocalDate())
    require(settings.lastOrder < Long.MAX_VALUE && settings.lastGoalId < Long.MAX_VALUE)
    books.forEach {
        require(it.manualOrder != Long.MIN_VALUE)
        require(it.publicationYear == null || it.publicationYearText == null)
        Instant.parse(it.addedAt).atZone(zone)
    }
    val dates = JournalConverters()
    val history = records.groupBy { it.cycleId }
    cycles.forEach {
        require(it.ordinal < Int.MAX_VALUE)
        require(!dates.readCycleDate(it.startedOn).laterThan(today))
        val readings = history[it.id].orEmpty()
        require(it.status != CycleStatus.WANTED || readings.isEmpty())
        val reached = listOfNotNull(it.independentReached, it.initialAnchor.takeIf { n -> n > 0 },
            readings.maxOfOrNull { row -> row.rangeEnd }).maxOrNull()
        require(it.reachedMax == reached)
    }
    // The original confirmation can be trimmed or lost. New edges can share one edit number.
    val parts = spans.groupBy { it.recordId }
    records.forEach { record ->
        // Revisions can only trim or add fresh outer edges, never insert priority inside an older span.
        var previous = Long.MAX_VALUE
        var rising = false
        for (part in parts.getValue(record.id)) {
            if (part.confirmationOrder > previous) rising = true
            require(if (rising) part.confirmationOrder > previous else part.confirmationOrder < previous)
            previous = part.confirmationOrder
        }
    }
    // Canonical order from RoomSnapshot, including UUID as SQLite BLOB for notes and partitions.
    require(books == books.sortedBy { it.id.uuid() })
    require(cycles == cycles.sortedWith(compareBy({ it.bookId.uuid() }, { it.ordinal })))
    require(records == records.sortedBy { it.savedOrder })
    require(spans == spans.sortedWith(compareBy({ it.recordId }, { it.rangeStart })))
    require(completions == completions.sortedBy { it.cycleId.uuid() })
    // SQLite BINARY compares UTF-8, whereas String.compareTo compares UTF-16.
    val tagKeys = tags.map { it.label.tagKey().toByteArray().toHexString() }
    require(tagKeys == tagKeys.sorted())
    require(bookTags == bookTags.sortedWith(compareBy({ it.bookId.uuid() }, { it.tagId.uuid() })))
    require(notes == notes.sortedBy { it.id })
    require(reviews == reviews.sortedBy { it.cycleId.uuid() })
    require(goals == goals.sortedBy { it.id } && grants == grants.sortedBy { it.goalId })
}
