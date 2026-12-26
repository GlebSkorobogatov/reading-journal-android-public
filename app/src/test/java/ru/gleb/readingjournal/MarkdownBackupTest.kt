package ru.gleb.readingjournal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import ru.gleb.readingjournal.app.RestoreController
import ru.gleb.readingjournal.app.RestoreUi
import ru.gleb.readingjournal.data.local.LibraryVersion
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ru.gleb.readingjournal.data.backup.*
import ru.gleb.readingjournal.data.backup.BackupPayload.*
import ru.gleb.readingjournal.domain.model.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class MarkdownBackupTest {
    @get:Rule val cache = TemporaryFolder()
    private val now = Instant.parse("2026-11-11T19:00:00.123456789Z")
    private val time = now.toString()
    private val day = "2026-11-12"
    private val id = UUID(0, 100)
    private fun key(n: Long) = UUID(0, n).toString()
    private val text = "  Ёж 🦔 и е\u0308\r\n```json\n\"payload\":{}\\\t\n```\n# <текст>  "
    private val data = BackupPayload(
        Settings("Asia/Yekaterinburg", true, Theme.DARK, Layout.LIST, SortKey.MANUAL,
            SortDirection.ASC, JournalPeriod.YEAR, 9, 5),
        listOf(Edition(key(1), "Тест", "Автор", 100, BookFormat.BOTH, "Мир", null, "ок. 1917",
            "Переводчик", "001", "3", -7, 2, time)),
        listOf(
            Cycle(key(2), key(1), 1, CycleStatus.COMPLETE, true, "YEAR:1991", "MONTH:1992-01",
                0, null, null, null, null),
            Cycle(key(3), key(1), 2, CycleStatus.COMPLETE, false, "UNKNOWN", "DAY:2026-11-11",
                8, 40, 40, 9, time),
        ),
        listOf(
            Record(key(4), key(1), key(3), "2026-11-11", 7, 21, RecordOrigin.POSITION, 8, 1, time, time),
            Record(key(5), key(1), key(3), "2026-11-10", 15, 30, RecordOrigin.RANGE, 20, 2, time, time),
        ),
        listOf(Span(key(4), 7, 8, 3), Span(key(4), 9, 20, 1), Span(key(4), 21, 21, 3),
            Span(key(5), 15, 30, 2)),
        listOf(Completion(key(3), time, day, true)),
        listOf(Label(key(6), "Литература"), Label(key(7), "Свободный")),
        listOf(Link(key(1), key(6))),
        listOf(Note(key(8), key(1), BookNoteKind.NOTE, text, null, time, time),
            Note(key(9), key(1), BookNoteKind.QUOTE, text, 10, time, time)),
        listOf(Review(key(3), text, time, time)),
        listOf(Goal(2, "Глава", text, 600, GoalIcon.MOON, GoalAccent.GREEN)),
        listOf(Grant(1, true, key(10), day, 150, true), Grant(2, false, key(11), day, 0, false)),
    )
    private val document = MarkdownBackup.envelope(data, now, id)
    private fun bytes(value: BackupEnvelope = document) = ByteArrayOutputStream().also {
        MarkdownBackup.write(value, it)
    }.toByteArray()

    private fun rejects(value: ByteArray) {
        assertThrows(Exception::class.java) { MarkdownBackup.checkedPayload(value) }
    }

    @Test fun exactPayloadBytesUnicodeAndSplitOwnershipRoundTrip() {
        val encoded = bytes()
        // Golden v1 artifact. A wire change must be deliberate and versioned in ADR-08.
        assertEquals("3313d32cf48dc8ea780810d2c9634ef6d9964f745c52555da5ae307669776180",
            MessageDigest.getInstance("SHA-256").digest(encoded).toHexString())
        val body = encoded.decodeToString()
        assertEquals(1, body.lineSequence().count { it == "```json" })
        assertEquals(1, body.lineSequence().count { it == "```" })
        val raw = body.substringAfter("\"payload\":").substringBeforeLast("}\n```")
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).toHexString()
        assertEquals(document.payloadSha256, hash)
        assertEquals(data, MarkdownBackup.checkedPayload(encoded))
        assertArrayEquals(encoded, bytes(MarkdownBackup.envelope(data, now, id)))
        for (excluded in listOf("coverKey", "content://", "file://", "data:image", "base64", "totalXp")) {
            assertFalse(body.contains(excluded, ignoreCase = true))
        }
    }

    @Test fun unsupportedSchemaDamagedChecksumTruncationInvalidUtf8AndAmbiguousJson() {
        rejects(bytes(document.copy(format = "another")))
        rejects(bytes(document.copy(formatVersion = 2)))
        rejects(bytes(document.copy(schemaVersion = 2)))
        rejects(bytes(document.copy(payloadSha256 = "0".repeat(64))))
        val valid = bytes()
        rejects(valid.copyOf(valid.size - 1))
        rejects(valid.copyOf(valid.size / 2))
        rejects(valid.clone().also { it[1] = 0xFF.toByte() })
        val md = valid.decodeToString()
        for (replacement in listOf("", "\"zone\":false", "\"zone\":\"UTC\",\"zone\":", "\"extra\":1,\"zone\":")) {
            rejects(md.replace("\"zone\":", replacement).toByteArray())
        }
        rejects(md.replace("Автор", "Другой").toByteArray())
        rejects((md + md).toByteArray())
    }

    @Test fun validDigestDoesNotAuthorizeDanglingLinksOrBrokenFacts() {
        val record = data.records.first()
        val goal = data.grants.first()
        val cycle = data.cycles.last()
        val span = data.spans.first()
        val open = cycle.copy(status = CycleStatus.READING, endedOn = "UNKNOWN")
        for (broken in listOf(
            data.copy(books = emptyList()), data.copy(cycles = emptyList()),
            data.copy(tags = emptyList()), data.copy(goals = emptyList()),
            data.copy(bookTags = listOf(Link(key(100), key(6)))),
            data.copy(notes = listOf(data.notes.first().copy(bookId = key(100)))),
            data.copy(reviews = listOf(data.reviews.single().copy(cycleId = key(100)))),
            data.copy(records = data.records.drop(1)), data.copy(spans = data.spans.drop(1)),
            data.copy(records = listOf(record.copy(bookId = key(2)), data.records.last())),
            data.copy(records = listOf(record.copy(readingDate = "2026-11-13"), data.records.last())),
            data.copy(records = listOf(record.copy(savedOrder = 2), data.records.last())),
            data.copy(spans = listOf(span.copy(confirmationOrder = 2)) + data.spans.drop(1)),
            data.copy(spans = listOf(span.copy(rangeEnd = 9)) + data.spans.drop(1)),
            data.copy(books = data.books + data.books),
            data.copy(cycles = listOf(cycle.copy(rating = 0))),
            data.copy(cycles = listOf(open, open.copy(id = key(2), ordinal = 1)), completions = emptyList()),
            data.copy(cycles = listOf(cycle.copy(endedOn = "MONTH:2026-13"))),
            data.copy(settings = data.settings.copy(zoneLocked = false)),
            data.copy(settings = data.settings.copy(lastOrder = 2)),
            data.copy(completions = listOf(data.completions.single().copy(cycleId = key(2)))),
            data.copy(grants = listOf(goal.copy(actualXp = 601))),
            data.copy(grants = listOf(goal.copy(goalDeleted = false))),
            data.copy(grants = listOf(goal.copy(goalId = 2))),
        )) {
            val hash = sha256().digest(Json.encodeToString(broken).toByteArray()).toHexString()
            rejects(bytes(document.copy(payload = broken, payloadSha256 = hash)))
        }
    }

    private enum class Fault { NONE, OPEN, SPACE, CLOSE, SHORT, CORRUPT, DENIED, CANCEL }

    private class Target(private val fault: Fault = Fault.NONE, private val removable: Boolean = true) : CreatedDocument {
        private val sink = ByteArrayOutputStream()
        val bytes get() = sink.toByteArray()
        var deleted = false
        var writes = 0
        override fun read() = when {
            fault == Fault.DENIED && writes > 0 -> throw SecurityException()
            fault == Fault.SHORT && writes > 0 -> bytes.copyOf(bytes.size - 1).inputStream()
            fault == Fault.CORRUPT && writes > 0 -> bytes.also { it[0] = 0 }.inputStream()
            else -> bytes.inputStream()
        }
        override fun write(): OutputStream {
            writes++
            if (fault == Fault.OPEN) throw SecurityException()
            return object : OutputStream() {
                override fun write(b: Int) {
                    if (fault == Fault.CANCEL) throw CancellationException()
                    if (fault == Fault.SPACE && sink.size() > 10) throw IOException()
                    sink.write(b)
                }
                override fun close() { if (fault == Fault.CLOSE) throw IOException() }
            }
        }
        override fun delete(): Boolean {
            if (!removable) throw SecurityException()
            deleted = true
            return true
        }
    }

    private fun export() = ManualExport(cache.root, Clock.fixed(now, ZoneOffset.UTC)) { data }

    @Test fun sameInstantTwoDifferentVerifiedDocumentsAndPickerCancellation() = runBlocking {
        val names = mutableSetOf<String>()
        val first = Target()
        for (out in listOf(first, Target())) {
            assertEquals(ExportResult.SAVED, export().run {
                assertTrue(it.startsWith("reading-journal-2026-11-11-") && it.endsWith(".md"))
                assertTrue(names.add(it))
                assertTrue(cache.root.listFiles().orEmpty().isEmpty())
                out
            })
            assertEquals(data, MarkdownBackup.checkedPayload(out.bytes))
        }
        val previous = first.bytes
        assertEquals(ExportResult.CANCELLED, export().run { null })
        assertEquals(ExportResult.UNCONFIRMED, export().run { first })
        assertArrayEquals(previous, first.bytes)
        assertFalse(first.deleted)
        assertEquals(1, first.writes)
    }

    @Test fun noFalseSuccessOnOpenWriteClosePermissionLossOrSilentTruncation() = runBlocking {
        for (fault in listOf(Fault.OPEN, Fault.SPACE, Fault.CLOSE, Fault.SHORT, Fault.CORRUPT, Fault.DENIED)) {
            val target = Target(fault)
            assertEquals(ExportResult.FAILED, export().run { target })
            assertTrue(target.deleted)
            assertEquals(ExportResult.UNCONFIRMED, export().run { Target(fault, removable = false) })
        }
        val cancelled = Target(Fault.CANCEL)
        assertThrows(CancellationException::class.java) { runBlocking { export().run { cancelled } } }
        assertTrue(cancelled.deleted)
        assertTrue(cache.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun exportEnforcesImportBudgetBeforeOpeningPicker() = runBlocking {
        suspend fun attempt(length: Int, expected: ExportResult, copies: Int = 1) {
            val text = "я".repeat(length)
            val sample = data.copy(notes = List(copies) { i ->
                data.notes.first().copy(id = key(1000L + i), text = text)
            })
            var opened = false
            val result = ManualExport(cache.root, Clock.fixed(now, ZoneOffset.UTC)) { sample }
                .run { opened = true; null }
            assertEquals(expected, result)
            assertEquals(expected == ExportResult.CANCELLED, opened)
            assertTrue(cache.root.listFiles()!!.isEmpty())
        }
        attempt(MAX_ROW, ExportResult.TOO_LARGE)
        // Each row fits individually, but the UTF-8 payload alone exceeds 8 MiB.
        attempt(MAX_ROW / 2, ExportResult.TOO_LARGE, copies = 17)
        attempt(MAX_ROW / 2, ExportResult.CANCELLED)
    }

    @Test fun invalidSnapshotNeverOpensPicker() {
        var opened = false
        val bad = ManualExport(cache.root, Clock.systemUTC()) { data.copy(tags = emptyList()) }
        assertThrows(Exception::class.java) { runBlocking { bad.run { opened = true; Target() } } }
        assertFalse(opened)
        assertTrue(cache.root.listFiles().orEmpty().isEmpty())
    }

    private fun stage(encoded: ByteArray, at: Instant = now) = runBlocking {
        RestoreStage.read(Clock.fixed(at, ZoneOffset.UTC)) { encoded.inputStream() }
    }

    @Test fun restoreUsesTheCheckedSnapshotAndRejectsFutureFactsEvenWithForgedExportTime() {
        val input = bytes()
        val checked = stage(input)
        input.fill(0)
        assertEquals(data, checked.verified(now))
        assertThrows(IllegalArgumentException::class.java) { stage(bytes(), now.minusSeconds(86400)) }
        assertThrows(BackupVersionUnsupported::class.java) { stage(bytes(document.copy(schemaVersion = 2))) }
        assertThrows(BackupVersionUnsupported::class.java) { stage(bytes(document.copy(formatVersion = 2))) }
        val cycle = data.cycles.last()
        for (invalid in listOf(
            data.copy(settings = data.settings.copy(lastGoalId = Long.MAX_VALUE)),
            data.copy(settings = data.settings.copy(lastOrder = Long.MAX_VALUE)),
            data.copy(cycles = listOf(data.cycles.first(), cycle.copy(independentReached = 29))),
            data.copy(books = listOf(data.books.single().copy(manualOrder = Long.MIN_VALUE))),
            data.copy(records = data.records.reversed()),
            data.copy(tags = data.tags.reversed()),
            data.copy(spans = listOf(data.spans.first().copy(confirmationOrder = 1),
                data.spans[1].copy(confirmationOrder = 4), data.spans[2], data.spans[3])),
            data.copy(books = listOf(data.books.single().copy(addedAt = "2026-11-11T19:00:00.000Z"))),
            data.copy(cycles = data.cycles.reversed()),
            data.copy(notes = data.notes.reversed()),
            data.copy(grants = data.grants.reversed()),
        )) {
            val forged = document.copy(payload = invalid, payloadSha256 = MarkdownBackup.payloadHash(invalid))
            assertThrows(IllegalArgumentException::class.java) { stage(bytes(forged)) }
        }
    }

    @Test fun restoreBoundsReadEvenWhenSizeIsUnknownAndNeverIgnoresCloseErrors() {
        var consumed = 0
        val infinite = object : java.io.InputStream() {
            override fun read(): Int = error("Use bounded reads")
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                consumed += len
                return len
            }
        }
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        assertThrows(BackupTooLarge::class.java) { runBlocking { RestoreStage.read(clock) { infinite } } }
        assertTrue(consumed in 1..(MAX_DOCUMENT + 1))
        assertThrows(SecurityException::class.java) {
            runBlocking { RestoreStage.read(clock) { throw SecurityException() } }
        }
        assertThrows(IOException::class.java) {
            runBlocking { RestoreStage.read(clock) {
                object : java.io.ByteArrayInputStream(bytes()) {
                    override fun close() { throw IOException() }
                }
            } }
        }
        val oversized = data.copy(notes = listOf(data.notes.first().copy(text = "я".repeat(MAX_ROW))))
        assertThrows(BackupTooLarge::class.java) { stage(bytes(MarkdownBackup.envelope(oversized, now, id))) }
        for (input in listOf("[".repeat(20_000), "[" + "{},".repeat(MAX_OBJECTS) + "{}]")) {
            assertThrows(BackupTooLarge::class.java) { input.checkJsonBudget() }
        }
        val brackets = data.copy(notes = listOf(data.notes.first().copy(text = "<script>[[[[[[{}]]]]]]</script> ../../x 'DROP TABLE books'")))
        assertEquals(brackets, stage(bytes(MarkdownBackup.envelope(brackets, now, id))).verified(now))
    }

    @Test fun oneExplicitConsentPerStageAndNoReplayAfterCancellation() = runBlocking {
        val version = LibraryVersion(1, 2, 3)
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        var applied = 0
        var opens = 0
        val controller = RestoreController(this, clock, { version }) { stage, expected ->
            assertEquals(data, stage.verified(now))
            assertEquals(version, expected)
            applied++
            true
        }
        suspend fun await(target: RestoreUi) = withTimeout(5000) { controller.state.first { it == target } }
        suspend fun pick() {
            controller.start()
            controller.start()
            await(RestoreUi.CHOOSE)
            controller.launchPicker { opens++ }
            controller.launchPicker { error("duplicate picker") }
        }
        controller.selected { error("stale callback") }
        controller.confirm()
        pick()
        controller.selected(null)
        await(RestoreUi.CANCELLED)
        controller.dismiss()
        pick()
        controller.selected { bytes().inputStream() }
        await(RestoreUi.CONFIRM)
        controller.cancel()
        controller.confirm()
        await(RestoreUi.CANCELLED)
        controller.dismiss()
        pick()
        controller.selected { bytes().inputStream() }
        controller.cancel()
        await(RestoreUi.CANCELLED)
        assertEquals(0, applied)
        controller.dismiss()
        pick()
        controller.selected { bytes().inputStream() }
        await(RestoreUi.CONFIRM)
        controller.confirm()
        controller.confirm()
        controller.cancel()
        await(RestoreUi.RESTORED)
        assertEquals(4, opens)
        assertEquals(1, applied)
    }
}
