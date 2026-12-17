package ru.gleb.readingjournal.data

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.data.backup.*
import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.data.repository.*
import ru.gleb.readingjournal.domain.model.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RestoreRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "restore-${UUID.randomUUID()}.db"
    private val directory = context.cacheDir.resolve(name)
    private val old = directory.resolve("${UUID.randomUUID()}.cover")
    private val source = directory.resolve("selected.md")
    private val other = directory.resolve("another.md")
    private val db = JournalDatabase.open(context, name) { ZoneId.of("Europe/Paris") }
    private val dao = db.journal()
    private val clock = Clock.fixed(Instant.parse("2026-04-02T01:00:00Z"), ZoneOffset.UTC)
    private val journal = RoomJournal(db, clock)
    private val covers = CoverFiles(directory)
    private val catalog = RoomCatalog(db, journal, covers)
    private val restore = RoomRestore(db, catalog, clock, covers::retire)
    private val book = Book(UUID.randomUUID(), "Книга", "Автор", 200, coverKey = old.name)
    private val cycle = ReadingCycle(UUID.randomUUID(), book.id, 1, CycleStatus.READING, reachedMax = 0)
    private val record = UUID.randomUUID()
    private val day = LocalDate.of(2026, 4, 1)
    private val picture = byteArrayOf(1, 5, 17, 9)
    private val backup = byteArrayOf(4, 6, 12)

    @After fun close() {
        db.close()
        context.deleteDatabase(name)
        directory.deleteRecursively()
    }

    private suspend fun seed() {
        check(directory.mkdir())
        old.writeBytes(picture)
        other.writeBytes(backup)
        journal.insertBook(book, cycle)
        journal.applyPages(PageCommand(record, book.id, cycle.id, PageChange.Position(40, day)))
        val tag = TagRow(UUID.randomUUID(), "Путь", "путь")
        dao.insert(tag)
        dao.insert(listOf(BookTagRow(book.id, tag.id)))
        catalog.applyNote(NoteCommand(UUID.randomUUID(), book.id, NoteChange.Write(BookNoteKind.NOTE, "До", 4)))
        catalog.applyNote(NoteCommand(UUID.randomUUID(), book.id, NoteChange.Review(cycle.id, 1, "Отзыв", 8)))
        catalog.applyGoal(GoalCommand(UUID.randomUUID(), GoalChange.Save(null, GoalDetails("Книга", "Условие", 50))))
        val goal = dao.goals().single()
        catalog.applyGoal(GoalCommand(UUID.randomUUID(), GoalChange.Claim(GoalRef(goal.id, goal.revision))))
        journal.change(CycleCommand(UUID.randomUUID(), book.id, cycle.id, 2, CycleTransition.COMPLETE))
        source.writeBytes(encode(db.backupSnapshot()))
        journal.updateDisplay(DisplayPreferences(theme = Theme.DARK))
        journal.insertBook(book.copy(id = UUID.randomUUID(), title = "После", coverKey = null), null)
    }

    private fun encode(payload: BackupPayload): ByteArray = ByteArrayOutputStream().also {
        MarkdownBackup.write(MarkdownBackup.envelope(payload, clock.instant(), UUID.randomUUID()), it)
    }.toByteArray()

    private suspend fun checked() = RestoreStage.read(clock) { source.inputStream() }

    private suspend fun rejected(block: suspend () -> Unit): Exception {
        try { block() } catch (e: Exception) { return e }
        throw AssertionError("Expected rejection")
    }

    private suspend fun unchanged(payload: BackupPayload, version: LibraryVersion, original: ByteArray) {
        assertEquals(version, dao.version())
        assertEquals(payload, db.backupSnapshot())
        assertEquals(old.name, journal.book(book.id)?.coverKey)
        assertNotNull(dao.receipt(record))
        assertArrayEquals(picture, old.readBytes())
        assertArrayEquals(original, source.readBytes())
        assertArrayEquals(backup, other.readBytes())
    }

    @Test fun dataLossGuardRejectsDamageAndRollsBackEveryWriteIncludingTheLastProjection() = runBlocking {
        seed()
        val original = source.readBytes()
        val before = db.backupSnapshot()
        val version = dao.version()
        val stage = checked()
        // Revalidation must also fail closed BEFORE starting a replacement transaction.
        val earlier = RoomRestore(db, catalog, Clock.offset(clock, Duration.ofDays(-3)), covers::retire)
        assertTrue(rejected { earlier.replace(stage, version) { it } } is IllegalArgumentException)
        unchanged(before, version, original)
        val document = MarkdownBackup.envelope(before, clock.instant(), UUID.randomUUID())
        val orphan = before.copy(tags = emptyList())
        val forged = document.copy(payload = orphan, payloadSha256 = MarkdownBackup.payloadHash(orphan))
        val invalid = listOf(document.copy(payloadSha256 = "0".repeat(64)), document.copy(formatVersion = 2),
            document.copy(schemaVersion = 0), forged).map { envelope ->
            ByteArrayOutputStream().also { MarkdownBackup.write(envelope, it) }.toByteArray()
        }
        for (input in invalid + listOf(original.copyOf(100), original + original, ByteArray(MAX_DOCUMENT + 1))) {
            rejected { RestoreStage.read(clock) { input.inputStream() } }
            unchanged(before, version, original)
        }
        val sqlite = db.openHelper.writableDatabase
        val operations = listOf("DELETE ON books", "DELETE ON tags", "DELETE ON goal_commands",
            "DELETE ON personal_grants", "DELETE ON personal_goals", "UPDATE ON journal_settings",
            "UPDATE OF generation ON library_version") +
            listOf("books", "reading_cycles", "reading_records", "confirmation_spans", "completion_facts",
                "tags", "book_tags", "book_notes", "cycle_reviews", "personal_goals", "personal_grants")
                .map { "INSERT ON $it" }
        for (op in operations) {
            sqlite.execSQL("CREATE TRIGGER fault AFTER $op BEGIN SELECT RAISE(ABORT, 'restore fault'); END")
            try {
                val failure = rejected { restore.replace(stage, version) { it } }
                assertTrue("$op: $failure", generateSequence<Throwable>(failure) { it.cause }
                    .any { it.message?.contains("restore fault") == true })
            } finally {
                sqlite.execSQL("DROP TRIGGER fault")
            }
            unchanged(before, version, original)
        }
        val failure = rejected {
            restore.replace(stage, version) {
                assertTrue(old.exists())
                assertEquals(1, it.entries.size)
                throw IOException("projection")
            }
        }
        assertTrue(failure is IOException)
        unchanged(before, version, original)
        db.close()
        val reopened = JournalDatabase.open(context, name)
        try {
            assertEquals(before, reopened.backupSnapshot())
            assertEquals(version, reopened.journal().version())
            assertEquals(old.name, reopened.journal().book(book.id)?.book?.coverKey)
            assertArrayEquals(picture, old.readBytes())
        } finally { reopened.close() }
    }

    @Test fun concurrentCommitAndEvenRevertedChangesInvalidateOldConsent() = runBlocking {
        seed()
        val second = JournalDatabase.open(context, name)
        try {
            val stage = checked()
            val version = dao.version()
            val writer = RoomJournal(second, clock)
            writer.updateDisplay(DisplayPreferences())
            writer.updateDisplay(DisplayPreferences(theme = Theme.DARK))
            assertTrue(rejected { restore.replace(stage, version) { it } } is LibraryChanged)
            val again = dao.version()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val change = async(Dispatchers.IO) {
                second.withTransaction {
                    writer.change(CycleCommand(UUID.randomUUID(), book.id, cycle.id, 3, CycleTransition.REVOKE))
                    writer.applyPages(PageCommand(UUID.randomUUID(), book.id, cycle.id, PageChange.Range(32..65, day)))
                    started.complete(Unit)
                    release.await()
                }
            }
            withTimeout(10_000) { started.await() }
            val replacing = async(start = CoroutineStart.UNDISPATCHED) {
                rejected { restore.replace(stage, again) { it } }
            }
            release.complete(Unit)
            change.await()
            assertTrue(replacing.await() is LibraryChanged)
            assertEquals(65, journal.pages(book.id, cycle.id).count)
            assertEquals(2, dao.books().size)
            assertArrayEquals(picture, old.readBytes())
        } finally { second.close() }
    }

    @Test fun onlyCommittedReplacementRetiresOldCoverAndUsesAlreadyCheckedBytes() = runBlocking {
        seed()
        val selected = source.readBytes()
        val stage = checked()
        source.writeBytes(backup)
        val expected = dao.version()
        val unattached = directory.resolve("${UUID.randomUUID()}.cover").apply { writeBytes(picture) }
        val reader = JournalDatabase.open(context, name)
        try {
            val operation = RoomRestore(db, catalog, clock) { keys ->
                assertEquals(setOf(old.name), keys)
                assertTrue(old.exists())
                runBlocking {
                    assertEquals(expected.generation + 1, reader.journal().version().generation)
                    assertEquals(MarkdownBackup.checkedPayload(selected), reader.backupSnapshot())
                }
                covers.retire(keys)
            }
            val result = operation.replace(stage, expected) { it }
            assertTrue(result.cleanupComplete)
            assertNull(result.projection.entries.single().book.coverKey)
            assertFalse(old.exists())
            assertTrue(unattached.exists())
            assertArrayEquals(backup, source.readBytes())
            assertArrayEquals(backup, other.readBytes())
            assertTrue(rejected { restore.replace(stage, expected) { it } } is LibraryChanged)
        } finally { reader.close() }
    }

    @Test fun cleanupFailureLeavesCommittedPlaceholdersAndStartupCanRetry() = runBlocking {
        seed()
        val selected = source.readBytes()
        val operation = RoomRestore(db, catalog, clock) { throw IOException("cleanup") }
        val restored = operation.replace(checked(), dao.version()) { it }
        assertFalse(restored.cleanupComplete)
        assertEquals(MarkdownBackup.checkedPayload(selected), db.backupSnapshot())
        assertNull(journal.book(book.id)?.coverKey)
        assertTrue(old.exists())
        assertEquals(restored.projection, catalog.load())
        assertFalse(old.exists())
        assertArrayEquals(selected, source.readBytes())
        assertArrayEquals(backup, other.readBytes())
    }

    @Test fun emptySnapshotReplacesLockedZoneAndAllFactsWithoutKeepingReceipts() = runBlocking {
        journal.changeZone(ZoneId.of("Pacific/Honolulu"))
        val empty = db.backupSnapshot()
        val encoded = encode(empty)
        journal.changeZone(ZoneId.of("Europe/Paris"))
        seed()
        assertTrue(journal.settings().zoneLocked)
        restore.replace(RestoreStage.read(clock) { encoded.inputStream() }, dao.version()) { it }
        assertEquals(empty, db.backupSnapshot())
        assertFalse(journal.settings().zoneLocked)
        assertEquals("Pacific/Honolulu", journal.settings().zone.id)
        assertNull(dao.receipt(record))
        assertFalse(old.exists())
    }
}
