package ru.gleb.readingjournal.data

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.data.backup.MarkdownBackup
import ru.gleb.readingjournal.data.backup.RoomRestore
import ru.gleb.readingjournal.data.backup.RestoreStage
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.ui.library.LibraryState
import ru.gleb.readingjournal.data.backup.backupSnapshot
import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.data.repository.*
import ru.gleb.readingjournal.domain.model.*
import java.io.ByteArrayOutputStream
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BackupRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "export-${UUID.randomUUID()}.db"
    private val zone = ZoneId.of("Asia/Yekaterinburg")
    private val db = JournalDatabase.open(context, name) { zone }
    private val clock = Clock.fixed(Instant.parse("2026-11-11T19:00:00Z"), ZoneOffset.UTC)
    private val day = LocalDate.of(2026, 11, 12)
    private val journal = RoomJournal(db, clock)
    private val catalog = RoomCatalog(db, journal, CoverFiles(context.cacheDir.resolve(name)))
    private val book = Book(UUID.randomUUID(), "Источник", "Автор", 100,
        coverKey = "content://synthetic/covers/hidden.png", manualOrder = -9, pinOrder = 5,
        publicationYearText = "ок. 1917")
    private val cycle = ReadingCycle(UUID.randomUUID(), book.id, 1, CycleStatus.READING,
        initialAnchor = 8, reachedMax = 10)
    private val dao = db.journal()

    @After fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    @Test fun rawSnapshotPreservesFactsAndProjectionAfterDeletionAndRangeEdits() = runBlocking {
        journal.updateDisplay(DisplayPreferences(Theme.DARK, Layout.LIST, SortKey.MANUAL,
            SortDirection.ASC, JournalPeriod.YEAR))
        journal.insertBook(book, cycle)
        val tag = TagRow(UUID.randomUUID(), "Метка", "метка")
        dao.insert(tag)
        dao.insert(TagRow(UUID.randomUUID(), "Свободный", "свободный"))
        dao.insert(listOf(BookTagRow(book.id, tag.id)))
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        journal.applyPages(PageCommand(first, book.id, cycle.id, PageChange.Position(20, day)))
        journal.applyPages(PageCommand(second, book.id, cycle.id, PageChange.Range(15..30, day.minusDays(1))))
        journal.applyPages(PageCommand(UUID.randomUUID(), book.id, cycle.id,
            PageChange.Edit(first, 2, 7..21, day)))
        journal.change(CycleCommand(UUID.randomUUID(), book.id, cycle.id, 3, CycleTransition.COMPLETE))
        journal.change(CycleCommand(UUID.randomUUID(), book.id, cycle.id, 4,
            CycleChange.Dates(DateValue.Unknown, DateValue.Month(YearMonth.from(day)))))
        val text = "Тест 👁\n```\n•  "
        catalog.applyNote(NoteCommand(UUID.randomUUID(), book.id, NoteChange.Write(BookNoteKind.QUOTE, text, 21)))
        catalog.applyNote(NoteCommand(UUID.randomUUID(), book.id, NoteChange.Write(BookNoteKind.NOTE, text, null)))
        catalog.applyNote(NoteCommand(UUID.randomUUID(), book.id, NoteChange.Review(cycle.id, 5, text, 10)))

        suspend fun goal(change: GoalChange) = catalog.applyGoal(GoalCommand(UUID.randomUUID(), change))
        suspend fun ref(): GoalRef = dao.goals().last().let { GoalRef(it.id, it.revision) }
        val details = GoalDetails("Тест", "Условие", 150, GoalIcon.LEAF, GoalAccent.GREEN)
        goal(GoalChange.Save(null, details))
        val paid = checkNotNull(goal(GoalChange.Claim(ref())))
        goal(GoalChange.Save(ref(), details.copy(nominal = 200)))
        goal(GoalChange.Delete(ref()))
        goal(GoalChange.Save(null, details.copy(nominal = 0)))
        val revoked = checkNotNull(goal(GoalChange.Claim(ref())))
        goal(GoalChange.Revoke(revoked.goalId, revoked.grantId))
        goal(GoalChange.Save(null, details))
        goal(GoalChange.Delete(ref()))

        val payload = db.backupSnapshot()
        val exportId = UUID.randomUUID()
        val output = ByteArrayOutputStream()
        MarkdownBackup.write(MarkdownBackup.envelope(payload, clock.instant(), exportId), output)
        val encoded = output.toByteArray()
        assertFalse(encoded.decodeToString().contains("content://"))
        assertFalse(encoded.decodeToString().contains("hidden.png"))
        assertFalse(encoded.decodeToString().contains("coverKey"))
        assertEquals(book.coverKey, journal.book(book.id)?.coverKey)
        val read = MarkdownBackup.checkedPayload(encoded)
        assertEquals(payload, read)
        assertEquals(read, db.backupSnapshot())
        val another = ByteArrayOutputStream()
        MarkdownBackup.write(MarkdownBackup.envelope(db.backupSnapshot(), clock.instant(), exportId), another)
        assertArrayEquals(encoded, another.toByteArray())
        assertEquals(zone.id, read.settings.zone)
        assertTrue(read.settings.zoneLocked)
        assertEquals(3L, read.settings.lastOrder)
        assertEquals(3L, read.settings.lastGoalId)
        assertEquals(Theme.DARK, read.settings.theme)
        assertEquals(Layout.LIST, read.settings.layout)
        assertEquals(JournalPeriod.YEAR, read.settings.period)
        assertEquals(-9L, read.books.single().manualOrder)
        assertEquals(5L, read.books.single().pinOrder)
        assertEquals("ок. 1917", read.books.single().publicationYearText)
        assertEquals(2, read.tags.size)
        assertEquals(tag.id.toString(), read.bookTags.single().tagId)
        assertEquals(listOf(text, text), read.notes.map { it.text })
        assertEquals(text, read.reviews.single().text)
        val saved = read.cycles.single()
        assertEquals(10, saved.rating)
        assertEquals("MONTH:2026-11", saved.endedOn)
        assertEquals(8, saved.initialAnchor)
        assertEquals(10, saved.independentReached)
        assertEquals(30, saved.reachedMax)
        assertEquals(day.toString(), read.completions.single().confirmedOn)
        assertEquals(clock.instant().toString(), read.completions.single().confirmedAt)
        assertEquals(0, read.goals.single().nominal)
        assertEquals(paid.grantId.toString(), read.grants.first().grantId)
        assertEquals(day.toString(), read.grants.first().confirmedOn)
        assertTrue(read.grants.first().goalDeleted && read.grants.first().active)
        assertEquals(150, read.grants.first().actualXp)
        assertFalse(read.grants.last().active)
        assertEquals(0, read.grants.last().actualXp)
        assertEquals(listOf(7..21, 15..30), read.records.map { it.rangeStart..it.rangeEnd })
        assertEquals(listOf(8, 20), read.records.map { it.anchorAtSave })
        assertEquals(listOf(3L, 1L, 3L), read.spans.filter { it.recordId == first.toString() }.map { it.confirmationOrder })
        val records = read.records.map { row ->
            val input = RecordInput(UUID.fromString(row.id), UUID.fromString(row.bookId), UUID.fromString(row.cycleId),
                LocalDate.parse(row.readingDate), row.rangeStart, row.rangeEnd, row.origin)
            ConfirmedRecord(ReadingRecord(input, row.anchorAtSave, row.savedOrder, Instant.parse(row.createdAt),
                Instant.parse(row.updatedAt)), read.spans.filter { it.recordId == row.id }.map {
                Confirmation(it.rangeStart..it.rangeEnd, it.confirmationOrder)
            })
        }
        val pages = cycle.projectPages(records)
        assertEquals(journal.pages(book.id, cycle.id), pages)
        assertEquals(listOf(7..20, 21..30), pages.owners.map { it.pages })
        assertEquals(listOf(day, day.minusDays(1)), pages.owners.map { it.day })

        // F-14. Reuse the real F-13 export from the rich fixture above, not a hand-built row set.
        val before = catalog.load().toScreen(LibraryState(), clock).analytics
        val stage = RestoreStage.read(clock) { encoded.inputStream() }
        val restore = RoomRestore(db, catalog, clock) { true }
        journal.insertBook(book.copy(id = UUID.randomUUID(), title = "Позже"), null)
        journal.updateDisplay(DisplayPreferences())
        val prior = dao.version()
        val replaced = restore.replace(stage, prior) { it.toScreen(LibraryState(), clock) }
        assertEquals(prior.generation + 1, replaced.version.generation)
        assertEquals(payload, db.backupSnapshot())
        assertEquals(null, journal.book(book.id)?.coverKey)
        assertEquals(pages, journal.pages(book.id, cycle.id))
        assertEquals(before.index.activity.experience.amounts, replaced.projection.analytics.index.activity.experience.amounts)
        assertEquals(before.index.activity.experience.earned, replaced.projection.analytics.index.activity.experience.earned)
        assertEquals(before.achievements.history, replaced.projection.analytics.achievements.history)
        assertEquals(299L, replaced.projection.analytics.statistics.xp.total)
        assertNull(dao.receipt(first))
        assertNull(dao.goalReceipt(paid.grantId))
        assertTrue(dao.cycle(book.id, cycle.id)?.revision != 6L)
        val again = restore.replace(stage, dao.version()) { it.toScreen(LibraryState(), clock) }
        assertEquals(299L, again.projection.analytics.statistics.xp.total)
        assertEquals(payload, db.backupSnapshot())
        db.close()
        val reopened = JournalDatabase.open(context, name) { ZoneId.of("Pacific/Honolulu") }
        try {
            assertEquals(payload, reopened.backupSnapshot())
            val journalAgain = RoomJournal(reopened, clock)
            assertEquals(pages, journalAgain.pages(book.id, cycle.id))
            val repo = RoomCatalog(reopened, journalAgain, CoverFiles(context.cacheDir.resolve(name)))
            repo.applyGoal(GoalCommand(UUID.randomUUID(), GoalChange.Save(null, details)))
            assertEquals(4L, reopened.journal().goals().last().id)
            val revision = checkNotNull(reopened.journal().cycle(book.id, cycle.id)).revision
            journalAgain.applyPages(PageCommand(UUID.randomUUID(), book.id, cycle.id, PageChange.Delete(first, revision)))
            assertEquals(16, journalAgain.pages(book.id, cycle.id).count)
            assertEquals(30, journalAgain.pages(book.id, cycle.id).anchor)
            journalAgain.applyPages(PageCommand(UUID.randomUUID(), book.id, cycle.id, PageChange.Delete(second, revision + 1)))
            assertEquals(8, journalAgain.pages(book.id, cycle.id).anchor)
            assertEquals(10, journalAgain.cycles(book.id).single().reachedMax)
        } finally {
            reopened.close()
        }
    }

    @Test fun twoConnectionsNeverMixCountersRecordsSpansAndSettings() = runBlocking {
        journal.insertBook(book, cycle)
        val other = JournalDatabase.open(context, name)
        try {
            val reader = other.backupSnapshot()
            assertFalse(reader.settings.zoneLocked)
            assertEquals(0L, reader.settings.lastOrder)
            val ready = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val writer = async(Dispatchers.IO) {
                db.withTransaction {
                    journal.applyPages(PageCommand(UUID.randomUUID(), book.id, cycle.id, PageChange.Position(35, day)))
                    ready.complete(Unit)
                    release.await()
                    journal.updateDisplay(DisplayPreferences(theme = Theme.DARK))
                }
            }
            withTimeout(10_000) { ready.await() }
            val concurrent = async(start = CoroutineStart.UNDISPATCHED) { other.backupSnapshot() }
            release.complete(Unit)
            writer.await()
            val after = other.backupSnapshot()
            assertTrue(concurrent.await() in listOf(reader, after))
            assertEquals(Theme.DARK, after.settings.theme)
            assertTrue(after.settings.zoneLocked)
            assertEquals(1L, after.settings.lastOrder)
            assertEquals(35, after.records.single().rangeEnd)
            assertEquals(35, after.cycles.single().reachedMax)
            assertEquals(1L, after.spans.single().confirmationOrder)
            journal.applyPages(PageCommand(UUID.randomUUID(), book.id, cycle.id,
                PageChange.Delete(UUID.fromString(after.records.single().id), 1)))
            val deleted = other.backupSnapshot()
            assertTrue(deleted.settings.zoneLocked && deleted.records.isEmpty() && deleted.spans.isEmpty())
            assertEquals(1L, deleted.settings.lastOrder)
        } finally {
            other.close()
        }
    }
}
