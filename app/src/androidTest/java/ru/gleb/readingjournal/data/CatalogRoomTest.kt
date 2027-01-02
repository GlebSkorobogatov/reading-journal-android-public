package ru.gleb.readingjournal.data

import android.content.Context
import androidx.room.withTransaction
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.data.backup.*
import ru.gleb.readingjournal.domain.port.BookChanged
import ru.gleb.readingjournal.app.input
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.port.DependentFacts
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.BookDraft
import ru.gleb.readingjournal.ui.forms.deletionSummary
import ru.gleb.readingjournal.ui.library.LibraryAction
import ru.gleb.readingjournal.ui.library.LibraryLayout
import ru.gleb.readingjournal.ui.library.LibrarySortKey
import ru.gleb.readingjournal.ui.library.LibraryState
import ru.gleb.readingjournal.ui.library.reduce
import ru.gleb.readingjournal.ui.overview.BookId
import java.io.ByteArrayOutputStream
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CatalogRoomTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val file = "synthetic-${UUID.randomUUID()}.db"
    private val directory = context.cacheDir.resolve("$file-covers")
    private val covers = CoverFiles(directory)
    private val now = Instant.parse("2026-04-01T20:50:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val tag = Tag(UUID.randomUUID(), "Тихий сад")
    private val input = EditionInput(Book(UUID.randomUUID(), "Сад", "Лена", 500),
        setOf(tag), 180, CycleStatus.READING)
    private lateinit var db: JournalDatabase
    private lateinit var journal: RoomJournal
    private lateinit var catalog: RoomCatalog

    @Before fun open() {
        db = JournalDatabase.open(context, file) { ZoneId.of("UTC") }
        journal = RoomJournal(db, clock)
        catalog = RoomCatalog(db, journal, covers)
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(file)
        directory.deleteRecursively()
    }

    private suspend fun rejected(block: suspend () -> Unit): Exception {
        try { block() } catch (failure: Exception) { return failure }
        throw AssertionError("Expected rejection")
    }

    @Test fun deleteChecksConsentRollsBackCascadesThenReopensAndRestores() = runBlocking {
        val dao = db.journal()
        val key = "${UUID.randomUUID()}.cover"
        val id = input.book.id
        val copy = input.book.copy(id = UUID.randomUUID(), manualOrder = 8)
        val day = now.atZone(clock.zone).toLocalDate()
        val cycle = ReadingCycle(UUID.randomUUID(), id, 1, CycleStatus.READING)
        journal.insertBook(input.book.copy(coverKey = key, manualOrder = 3), cycle)
        journal.insertBook(copy, cycle.copy(id = UUID.randomUUID(), bookId = copy.id))
        directory.mkdirs()
        val cover = directory.resolve(key)
        cover.writeText("synthetic")
        dao.insert(ru.gleb.readingjournal.data.local.TagRow(tag.id, tag.label, tag.label.tagKey()))
        dao.insert(listOf(id, copy.id).map { ru.gleb.readingjournal.data.local.BookTagRow(it, tag.id) })
        val page = UUID.randomUUID()
        journal.applyPages(PageCommand(page, id, cycle.id, PageChange.Position(100, day)))
        journal.change(CycleCommand(UUID.randomUUID(), id, cycle.id, 1, CycleTransition.COMPLETE))
        catalog.applyNote(NoteCommand(UUID.randomUUID(), id, NoteChange.Review(cycle.id, 2, "Отзыв", 9)))
        val second = UUID.randomUUID()
        journal.change(CycleCommand(second, id, cycle.id, 3, CycleTransition.REREAD))
        journal.applyPages(PageCommand(UUID.randomUUID(), id, second, PageChange.Range(1..10, day)))
        val note = UUID.randomUUID()
        catalog.applyNote(NoteCommand(note, id, NoteChange.Write(BookNoteKind.NOTE, "Текст", 321)))
        catalog.applyGoal(GoalCommand(UUID.randomUUID(),
            GoalChange.Save(null, GoalDetails("Для себя", "Прочесть", 150, GoalIcon.LEAF, GoalAccent.GREEN))))
        val ref = catalog.load().personal.goals.single().ref
        val claim = UUID.randomUUID()
        catalog.applyGoal(GoalCommand(claim, GoalChange.Claim(ref)))
        catalog.applyGoal(GoalCommand(UUID.randomUUID(), GoalChange.Delete(catalog.load().personal.goals.single().ref)))
        suspend fun target() = catalog.load().entries.single { it.book.id == id }
        val stale = target()
        catalog.applyNote(NoteCommand(UUID.randomUUID(), id, NoteChange.Write(BookNoteKind.QUOTE, "Цитата", 399)))
        val source = target()
        val before = db.backupSnapshot()
        val version = dao.version()
        val encoded = ByteArrayOutputStream().also {
            MarkdownBackup.write(MarkdownBackup.envelope(before, now, UUID.randomUUID()), it)
        }.toByteArray()
        val screen = catalog.load().toScreen(LibraryState(), clock)
        assertEquals(410L, screen.analytics.statistics.xp.total)
        assertEquals(1, screen.analytics.statistics.streak)
        val info = screen.editions.getValue(BookId(id.toString()))
        assertEquals(listOf("Циклы — 2", "Записи чтения — 2", "Цитаты — 1", "Заметки — 1",
            "Отзывы — 1", "Оценки — 1"), info.details.deletionSummary(info.cycles))

        suspend fun delete(entry: CatalogEntry = source, generation: Long = version.generation) =
            catalog.deleteBook(entry, generation) { it.toScreen(screen.library, clock) }
        suspend fun intact() {
            assertEquals(before, db.backupSnapshot())
            assertEquals(version, dao.version())
            assertEquals("synthetic", cover.readText())
            assertNotNull(dao.receipt(page))
            assertNotNull(dao.noteReceipt(note))
        }
        assertTrue(rejected { delete(stale) } is BookChanged)
        assertTrue(rejected { delete(generation = version.generation + 1) } is BookChanged)
        for (table in listOf("reading_records", "cycle_reviews", "book_notes", "book_tags", "books")) {
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER stop_delete AFTER DELETE ON $table BEGIN SELECT RAISE(ABORT, 'fault'); END")
            try {
                assertTrue(rejected { delete() } is android.database.SQLException)
                intact()
            } finally { db.openHelper.writableDatabase.execSQL("DROP TRIGGER stop_delete") }
        }
        assertTrue(rejected {
            catalog.deleteBook(source, version.generation) { error("projection") }
        } is IllegalStateException)
        intact()
        val after = delete()
        assertFalse(cover.exists())
        assertNull(dao.receipt(page))
        assertNull(dao.noteReceipt(note))
        assertNotNull(dao.goalReceipt(claim))
        assertTrue(rejected { delete() } is BookChanged)
        assertEquals(150L, after.analytics.statistics.xp.total)
        assertEquals(0, after.analytics.statistics.streak)
        assertEquals(0L, after.analytics.statistics.snapshot.pages.value)
        assertEquals(copy, after.editions.values.single().source.book)
        assertEquals(setOf(tag), after.editions.values.single().source.tags)
        val remaining = db.backupSnapshot()
        assertEquals(before.settings, remaining.settings)
        assertTrue(remaining.settings.zoneLocked)
        assertEquals(before.tags, remaining.tags)
        assertEquals(before.grants, remaining.grants)
        assertTrue(remaining.completions.isEmpty() && remaining.records.isEmpty() && remaining.spans.isEmpty())
        assertTrue(remaining.notes.isEmpty() && remaining.reviews.isEmpty())
        db.close()
        open()
        assertEquals(remaining, db.backupSnapshot())
        val stage = RestoreStage.read(clock) { encoded.inputStream() }
        val restored = RoomRestore(db, catalog, clock, covers::retire)
            .replace(stage, db.journal().version()) { it.toScreen(LibraryState(), clock) }
        assertEquals(before, db.backupSnapshot())
        assertEquals(410L, restored.projection.analytics.statistics.xp.total)
        assertNull(journal.book(id)?.coverKey)
        assertEquals(before, MarkdownBackup.checkedPayload(encoded))
    }

    @Test fun pinsAndReadingActivityAreIndependentOfManualOrder() = runBlocking {
        val day = now.atZone(clock.zone).toLocalDate()
        val ids = (1..3).map { UUID(0, it.toLong()) }
        for ((i, id) in ids.withIndex()) {
            val cycle = ReadingCycle(UUID.randomUUID(), id, 1, CycleStatus.READING)
            journal.insertBook(input.book.copy(id = id, manualOrder = i.toLong()), cycle)
            journal.applyPages(PageCommand(UUID.randomUUID(), id, cycle.id,
                PageChange.Position(10, day.minusDays((2 - i).toLong()))))
        }
        suspend fun order(): List<UUID> {
            val screen = catalog.load().toScreen(LibraryState(), clock)
            assertEquals(ids.map { BookId(it.toString()) }, screen.library.manualOrder)
            return screen.reading.books.map { UUID.fromString(it.id.value) }
        }
        assertEquals(ids.reversed(), order())
        catalog.setPins(emptyList(), ids.take(2))
        assertEquals(ids, order())
        assertTrue(rejected { catalog.setPins(emptyList(), ids) } is BookChanged)
        catalog.setPins(ids.take(2), ids.take(2).reversed())
        db.close()
        open()
        assertEquals(listOf(ids[1], ids[0], ids[2]), order())
        catalog.setPins(ids.take(2).reversed(), emptyList())
        assertEquals(ids.reversed(), order())
    }

    private fun oldSchema(version: Int, seed: (android.database.sqlite.SQLiteDatabase) -> Unit) {
        db.close()
        val path = "ru.gleb.readingjournal.data.local.JournalDatabase/$version.json"
        val schema = instrumentation.context.assets.open(path).bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("database")
        }
        context.openOrCreateDatabase(file, Context.MODE_PRIVATE, null).use { old ->
            val tables = schema.getJSONArray("entities")
            for (i in 0 until tables.length()) {
                val table = tables.getJSONObject(i)
                fun create(item: JSONObject) {
                    old.execSQL(item.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                create(table)
                val indices = table.optJSONArray("indices") ?: continue
                for (n in 0 until indices.length()) create(indices.getJSONObject(n))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            seed(old)
            old.version = version
        }
        open()
    }

    @Test fun migrateExportedV1WithFactsAndLockedSettings() = runBlocking {
        oldSchema(1) { old ->
            val book = "X'00000000000000000000000000000001'"
            val cycle = "X'00000000000000000000000000000002'"
            val record = "X'00000000000000000000000000000003'"
            old.execSQL("INSERT INTO journal_settings VALUES('Asia/Yekaterinburg',1,7,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format,publicationYear) VALUES('$now',$book,'A','B',300,'PAPER',1998)")
            old.execSQL("INSERT INTO reading_cycles VALUES(1,$cycle,$book,1,'READING',0,'UNKNOWN','UNKNOWN',1,3,NULL)")
            old.execSQL("INSERT INTO reading_records VALUES(1,7,'$now','$now',$record,$book,$cycle,1234,2,3,'POSITION')")
            old.execSQL("INSERT INTO confirmation_spans VALUES($record,2,3,7)")
        }
        val result = catalog.load()
        assertEquals(7, db.openHelper.readableDatabase.version)
        assertTrue(result.settings.zoneLocked)
        assertEquals("Asia/Yekaterinburg", result.settings.zone.id)
        assertEquals(Theme.DARK, result.settings.display.theme)
        val entry = result.entries.single()
        assertEquals(1998, entry.book.publicationYear)
        assertTrue(entry.tags.isEmpty())
        assertEquals(3, entry.cycle?.reachedMax)
        assertEquals(7L, journal.records(UUID(0, 2)).single().savedOrder)
        assertEquals(7L, db.journal().spans(UUID(0, 3)).single().confirmationOrder)
        assertTrue(rejected { catalog.save(input.copy(book = entry.book, initial = 2), entry) } is DependentFacts)
        assertEquals(result, catalog.load())
    }

    @Test fun migrateExportedV2WithHistoricalDatesAndKeepOrdinaryConfirmationUnknown() = runBlocking {
        oldSchema(2) { old ->
            val book = "X'00000000000000000000000000000001'"
            val historical = "X'00000000000000000000000000000002'"
            val complete = "X'00000000000000000000000000000003'"
            val tag = "X'00000000000000000000000000000004'"
            old.execSQL("INSERT INTO journal_settings VALUES('UTC',1,0,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format,publicationYearText) VALUES('$now',$book,'A','B',300,'PAPER','ок. 1980')")
            old.execSQL("INSERT INTO reading_cycles VALUES(NULL,$historical,$book,1,'COMPLETE',1,'YEAR:2001','MONTH:2002-11',0,0,NULL)")
            old.execSQL("INSERT INTO reading_cycles VALUES(NULL,$complete,$book,2,'COMPLETE',0,'UNKNOWN','DAY:2026-03-10',0,0,NULL)")
            old.execSQL("INSERT INTO tags(id,label,normalized) VALUES($tag,'Сад','сад')")
            old.execSQL("INSERT INTO book_tags VALUES($book,$tag)")
        }
        val snapshot = catalog.load()
        db.close()
        open()
        assertEquals(snapshot, catalog.load())
        assertTrue(snapshot.settings.zoneLocked)
        val edition = snapshot.entries.single()
        assertEquals("ок. 1980", edition.book.publicationYearText)
        assertEquals(setOf(Tag(UUID(0, 4), "Сад")), edition.tags)
        assertEquals(listOf(2, 1), edition.cycles.map { it.cycle.ordinal })
        assertTrue(edition.cycles.all { it.revision == 0L && !it.activeCompletion })
        val historical = edition.cycles.last().cycle
        assertTrue(historical.historical)
        assertEquals(DateValue.YearOnly(Year.of(2001)), historical.startedOn)
        assertEquals(DateValue.Month(YearMonth.of(2002, 11)), historical.endedOn)
        assertNull(journal.completion(UUID(0, 3)))
    }

    @Test fun migrateV3RetainsIndependentProgressAndOriginalConfirmation() = runBlocking {
        oldSchema(3) { old ->
            val book = "X'00000000000000000000000000000001'"
            val cycle = "X'00000000000000000000000000000002'"
            val record = "X'00000000000000000000000000000003'"
            old.execSQL("INSERT INTO journal_settings VALUES('UTC',1,8,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format) VALUES('$now',$book,'A','B',500,'PAPER')")
            old.execSQL("INSERT INTO reading_cycles VALUES(1,2,NULL,$cycle,$book,1,'READING',0,'UNKNOWN','UNKNOWN',120,470,NULL)")
            old.execSQL("INSERT INTO reading_records VALUES(120,8,'$now','$now',$record,$book,$cycle,1234,121,150,'POSITION')")
            old.execSQL("INSERT INTO confirmation_spans VALUES($record,121,150,8)")
        }
        val edition = catalog.load().entries.single()
        val cycle = edition.cycles.single()
        assertEquals(30, cycle.pages.count)
        assertEquals(150, cycle.pages.anchor)
        assertEquals(470, db.journal().cycle(edition.book.id, cycle.cycle.id)?.independentReached)
        assertEquals(8L, cycle.records.single().parts.single().order)
        journal.applyPages(PageCommand(UUID.randomUUID(), edition.book.id, cycle.cycle.id,
            PageChange.Delete(UUID(0, 3), 2)))
        db.close()
        open()
        assertEquals(470, journal.cycles(edition.book.id).single().reachedMax)
        assertNull(journal.append(cycle.records.single().input))
        assertEquals(120, journal.pages(edition.book.id, cycle.cycle.id).anchor)
    }

    @Test fun migrateV4KeepsConfirmedPagesAndIntegerRatingsWithoutInventingDatesOrReviews() = runBlocking {
        oldSchema(4) { old ->
            val book = "X'00000000000000000000000000000001'"
            val cycle = "X'00000000000000000000000000000002'"
            val record = "X'00000000000000000000000000000003'"
            old.execSQL("INSERT INTO journal_settings VALUES('UTC',1,8,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format) VALUES('$now',$book,'A','B',500,'PAPER')")
            old.execSQL("INSERT INTO reading_cycles VALUES(1,2,NULL,150,$cycle,$book,1,'READING',0,'UNKNOWN','UNKNOWN',120,150,9)")
            old.execSQL("INSERT INTO reading_records VALUES(120,8,'$now','$now',$record,$book,$cycle,1234,121,150,'POSITION')")
            old.execSQL("INSERT INTO confirmation_spans VALUES($record,121,150,8)")
        }
        val migrated = catalog.load()
        assertTrue(migrated.settings.zoneLocked)
        val entry = migrated.entries.single()
        val cycle = entry.cycles.single()
        assertEquals(7, db.openHelper.readableDatabase.version)
        assertTrue(entry.notes.isEmpty())
        assertNull(cycle.review)
        assertNull(cycle.cycle.ratedAt)
        assertEquals(9, cycle.cycle.rating)
        assertEquals(30, cycle.pages.count)
        assertEquals(4.5, migrated.toScreen(LibraryState(), clock).library.books.single().rating)
        assertTrue(rejected { db.openHelper.writableDatabase.execSQL("UPDATE reading_cycles SET rating=4.5") }
            is android.database.sqlite.SQLiteConstraintException)
        val review = NoteChange.Review(cycle.cycle.id, cycle.revision, "После миграции", 9)
        catalog.applyNote(NoteCommand(UUID.randomUUID(), entry.book.id, review))
        db.close()
        open()
        val saved = catalog.load().entries.single().cycles.single()
        assertEquals(cycle.cycle, saved.cycle)
        assertEquals(cycle.records, saved.records)
        assertEquals("После миграции", saved.review?.text)
    }

    @Test fun migrateV4RejectsFractionalStorageInsteadOfTruncatingOrGuessingTheScale() = runBlocking {
        oldSchema(4) { old ->
            val book = "X'00000000000000000000000000000001'"
            val cycle = "X'00000000000000000000000000000002'"
            old.execSQL("INSERT INTO journal_settings VALUES('UTC',0,0,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format) VALUES('$now',$book,'A','B',500,'PAPER')")
            old.execSQL("INSERT INTO reading_cycles VALUES(1,0,NULL,0,$cycle,$book,1,'READING',0,'UNKNOWN','UNKNOWN',0,0,4.5)")
        }
        val failure = rejected { catalog.load() }
        assertTrue(generateSequence<Throwable>(failure) { it.cause }.any { it.message == "Invalid rating in previous schema" })
        db.close()
        context.openOrCreateDatabase(file, Context.MODE_PRIVATE, null).use { raw ->
            assertEquals(4, raw.version)
            raw.rawQuery("SELECT rating FROM reading_cycles", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(4.5, it.getDouble(0), 0.0)
            }
        }
    }

    @Test fun migrateV5KeepsA2AndPagesAddsOnlyExplicitPersonalGrantsAndGuardsAmounts() = runBlocking {
        oldSchema(5) { old ->
            val book = "X'00000000000000000000000000000001'"
            val cycle = "X'00000000000000000000000000000002'"
            val record = "X'00000000000000000000000000000003'"
            old.execSQL("INSERT INTO journal_settings VALUES('Asia/Yekaterinburg',1,8,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format) VALUES('$now',$book,'A','B',500,'PAPER')")
            old.execSQL("INSERT INTO reading_cycles VALUES(NULL,2,NULL,150,$cycle,$book,1,'COMPLETE',0,'UNKNOWN','DAY:2026-04-01',120,150,9,NULL)")
            old.execSQL("INSERT INTO reading_records VALUES(120,8,'$now','$now',$record,$book,$cycle,1234,121,150,'POSITION')")
            old.execSQL("INSERT INTO confirmation_spans VALUES($record,121,150,8)")
            old.execSQL("INSERT INTO completion_facts VALUES($cycle,'$now',${LocalDate.of(2026, 4, 2).toEpochDay()},1)")
        }
        val original = catalog.load()
        assertEquals(7, db.openHelper.readableDatabase.version)
        assertEquals(PersonalCollection(), original.personal)
        assertEquals(155L, original.toScreen(LibraryState(), clock).analytics.statistics.xp.total)
        assertEquals(9, original.entries.single().cycle?.rating)
        val details = GoalDetails("Вслух", "Прочитать рассказ", 600, GoalIcon.LEAF, GoalAccent.GREEN)
        catalog.applyGoal(GoalCommand(UUID.randomUUID(), GoalChange.Save(null, details)))
        val goal = catalog.load().personal.goals.single()
        val fact = catalog.applyGoal(GoalCommand(UUID.randomUUID(), GoalChange.Claim(goal.ref)))
        assertEquals(LocalDate.of(2026, 4, 2), fact?.confirmedOn)
        val sql = db.openHelper.writableDatabase
        for (value in listOf("-1", "601", "1.5")) {
            assertTrue(rejected { sql.execSQL("UPDATE personal_goals SET nominal=$value") }
                is android.database.sqlite.SQLiteConstraintException)
            assertTrue(rejected { sql.execSQL("UPDATE personal_grants SET actualXp=$value") }
                is android.database.sqlite.SQLiteConstraintException)
        }
        db.close()
        open()
        val after = catalog.load()
        assertEquals(original, after.copy(personal = PersonalCollection()))
        assertEquals(details, after.personal.goals.single().details)
        assertEquals(fact, after.personal.grants.single())
        val xp = after.toScreen(LibraryState(), clock).analytics.achievements
        assertEquals(listOf(30L, 100L, 25L, 600L), xp.sources.map { it.total })
        assertEquals(listOf(0L, 100L, 25L, 600L), xp.sources.map { it.selected })
        assertEquals(755L, xp.xp.total)
    }

    @Test fun notesAreBookScopedVersionedAndCheckedAgainstCurrentLength() = runBlocking {
        catalog.save(input, null)
        val other = input.copy(book = input.book.copy(id = UUID.randomUUID()))
        catalog.save(other, null)
        fun create(page: Int?) = NoteCommand(UUID.randomUUID(), input.book.id,
            NoteChange.Write(BookNoteKind.QUOTE, "Начало.\n\nКонец.", page))
        suspend fun entry() = catalog.load().entries.single { it.book.id == input.book.id }
        assertTrue(rejected { catalog.applyNote(create(501)) } is IllegalArgumentException)
        assertTrue(rejected { catalog.applyNote(create(0)) } is IllegalArgumentException)
        assertTrue(rejected { catalog.applyNote(create(null).copy(change =
            NoteChange.Write(BookNoteKind.NOTE, "  ", null))) } is IllegalArgumentException)
        val first = create(500)
        catalog.applyNote(first)
        catalog.applyNote(first)
        val old = entry().notes.single()
        assertEquals("Начало.\n\nКонец.", old.text)
        assertEquals(500, old.page)
        assertFalse(journal.settings().zoneLocked)
        val edit = NoteCommand(UUID.randomUUID(), input.book.id,
            NoteChange.Write(BookNoteKind.QUOTE, "Правка", null, old.id, old.revision))
        assertTrue(rejected { catalog.applyNote(edit.copy(bookId = other.book.id)) } is NoteConflict)
        assertTrue(rejected { catalog.applyNote(edit.copy(id = first.id)) } is IllegalArgumentException)
        catalog.applyNote(edit)
        db.close()
        open()
        val revised = entry().notes.single()
        assertEquals(old.revise("Правка", null, now), revised)
        val staleDelete = NoteCommand(UUID.randomUUID(), input.book.id, NoteChange.Remove(old.id, old.revision))
        assertTrue(rejected { catalog.applyNote(staleDelete) } is NoteConflict)
        assertEquals(revised, entry().notes.single())
        catalog.applyNote(staleDelete.copy(change = NoteChange.Remove(old.id, revised.revision)))
        catalog.applyNote(first)
        assertTrue(catalog.load().entries.all { it.notes.isEmpty() })
        val prior = entry()
        catalog.save(input.copy(book = input.book.copy(pageCount = 400)), prior)
        assertTrue(rejected { catalog.applyNote(create(401)) } is IllegalArgumentException)
        assertFalse(journal.settings().zoneLocked)
    }

    @Test fun reviewAndRatingAreIndependentAndAtomicAcrossRereadingAndDeletion() = runBlocking {
        catalog.save(input, null)
        val id = input.book.id
        suspend fun entry() = catalog.load().entries.single()
        val first = requireNotNull(entry().cycle)
        fun review(revision: Long, text: String?, score: Int?) =
            NoteCommand(UUID.randomUUID(), id, NoteChange.Review(first.id, revision, text, score))
        val low = review(0, null, 1)
        catalog.applyNote(low)
        catalog.applyNote(low)
        assertNull(entry().current?.review)
        assertEquals(1, entry().cycle?.rating)
        val full = review(1, "Первый отзыв", 10)
        catalog.applyNote(full)
        assertFalse(journal.settings().zoneLocked)
        val dao = db.journal()
        val row = requireNotNull(dao.review(first.id))
        assertTrue(rejected { dao.insert(row) } is android.database.sqlite.SQLiteConstraintException)
        assertTrue(rejected { catalog.applyNote(review(1, "Старая форма", 2)) } is NoteConflict)
        for (value in listOf("0", "11", "1.5", "'текст'")) {
            assertTrue(rejected { db.openHelper.writableDatabase.execSQL("UPDATE reading_cycles SET rating=$value") }
                is android.database.sqlite.SQLiteConstraintException)
        }
        val before = entry()
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_note BEFORE INSERT ON note_commands BEGIN SELECT RAISE(ABORT, 'test'); END")
        val edit = review(2, "Исправлено", 9)
        assertTrue(rejected { catalog.applyNote(edit) } is android.database.sqlite.SQLiteConstraintException)
        assertEquals(before, entry())
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_note")
        catalog.applyNote(edit)
        catalog.applyNote(NoteCommand(UUID.randomUUID(), id, NoteChange.Write(BookNoteKind.NOTE, "В книге", 1)))
        catalog.applyNote(NoteCommand(UUID.randomUUID(), id, NoteChange.Write(BookNoteKind.QUOTE, "Цитата", null)))
        journal.change(CycleCommand(UUID.randomUUID(), id, first.id, 3, CycleTransition.COMPLETE))
        journal.change(CycleCommand(UUID.randomUUID(), id, first.id, 4, CycleTransition.REREAD))
        db.close()
        open()
        val reread = entry()
        assertEquals(2, reread.notes.size)
        assertEquals(2, reread.cycles.size)
        val (current, old) = reread.cycles
        assertNull(current.review)
        assertNull(current.cycle.rating)
        assertNull(current.cycle.ratedAt)
        assertEquals("Исправлено", old.review?.text)
        assertEquals(9, old.cycle.rating)
        assertEquals(now, old.cycle.ratedAt)
        val screen = catalog.load().toScreen(LibraryState(), clock)
        assertEquals(4.5, screen.library.books.single().rating)
        val edition = screen.editions.values.single()
        assertEquals(listOf("Циклы — 2", "Записи чтения — 0", "Цитаты — 1", "Заметки — 1", "Отзывы — 1", "Оценки — 1"),
            edition.details.deletionSummary(edition.cycles))
        val next = NoteCommand(UUID.randomUUID(), id, NoteChange.Review(current.cycle.id, 0, "Следующий", 1))
        catalog.applyNote(next)
        assertEquals(0.5, catalog.load().toScreen(LibraryState(), clock).library.books.single().rating)
        catalog.applyNote(review(old.revision, null, 9))
        assertEquals(9, entry().cycles.last().cycle.rating)
        assertNull(entry().cycles.last().review)
        catalog.applyNote(review(old.revision + 1, null, null))
        assertNull(entry().cycles.last().cycle.rating)
        assertEquals("Следующий", entry().current?.review?.text)
        assertEquals(1, db.journal().allReviews().size)
        db.openHelper.writableDatabase.execSQL("DELETE FROM books")
        assertTrue(db.journal().allNotes().isEmpty())
        assertTrue(db.journal().allReviews().isEmpty())
        assertNull(db.journal().noteReceipt(next.id))
        assertEquals(listOf(tag.id), db.journal().tags().map { it.id })
    }

    @Test fun shrinkingRequiresCurrentNoteSnapshotEvenAfterTheWizardWasConfirmed() = runBlocking {
        catalog.save(input, null)
        val original = catalog.load().entries.single()
        val shorter = input.copy(book = input.book.copy(pageCount = 400), initial = 125)
        val note = NoteCommand(UUID.randomUUID(), input.book.id, NoteChange.Write(BookNoteKind.NOTE, "Ссылка", 450))
        catalog.applyNote(note)
        assertTrue(rejected { catalog.save(shorter, original) } is NoteConflict)
        val shown = catalog.load().entries.single()
        val repairs: PageRepairs = mapOf(PageReference.Note(note.id) to 400..400)
        val edit = NoteCommand(UUID.randomUUID(), input.book.id, NoteChange.Write(BookNoteKind.NOTE, "Правка", 490, note.id, 0))
        catalog.applyNote(edit)
        assertTrue(rejected { catalog.save(shorter, shown, confirmedRepairs = repairs) } is NoteConflict)
        val fresh = catalog.load().entries.single()
        assertEquals(500, fresh.book.pageCount)
        assertEquals(490, fresh.notes.single().page)
        catalog.save(shorter, fresh, confirmedRepairs = repairs)
        val result = catalog.load().entries.single()
        assertEquals(400, result.notes.single().page)
        assertEquals("Правка", result.notes.single().text)
        assertEquals(125, result.cycle?.initialAnchor)
        assertEquals(125, result.cycle?.reachedMax)
        assertFalse(journal.settings().zoneLocked)
    }

    @Test fun duplicatesTagsFiltersOrderUndoSettingsAndReopen() = runBlocking {
        val second = input.copy(book = input.book.copy(id = UUID.randomUUID()), initial = 0, status = CycleStatus.DEFERRED)
        catalog.save(input, null)
        catalog.save(second, null)
        val name = "Тихий\u00a0  Лес"
        catalog.rename(tag, " $name ")
        val before = catalog.load()
        val renamed = before.tags.single()
        assertEquals("Тихий Лес", renamed.label)
        assertTrue(before.entries.all { it.tags.single().id == tag.id })
        rejected { catalog.save(second.copy(book = second.book.copy(id = UUID.randomUUID()),
            tags = setOf(Tag(UUID.randomUUID(), "тихий   ЛЕС"))), null) }
        assertEquals(before, catalog.load())
        val first = before.entries.single { it.book.id == input.book.id }
        val cycle = checkNotNull(first.cycle)
        assertEquals(180, cycle.initialAnchor)
        assertEquals(180, cycle.reachedMax)
        assertNull(cycle.rating)
        assertTrue(journal.records(cycle.id).isEmpty())
        journal.updateDisplay(DisplayPreferences(Theme.DARK, Layout.LIST, SortKey.MANUAL, SortDirection.ASC))
        val state = catalog.load().toScreen(LibraryState(tags = emptyList())).library
        assertEquals(LibrarySortKey.MANUAL, state.sort.key)
        val ids = listOf(second, input).map { BookId(it.book.id.toString()) }
        assertEquals(ids, state.manualOrder)
        val filtered = state.reduce(LibraryAction.Search("лЕНа")).reduce(LibraryAction.Status(ReadingStatus.READING))
            .reduce(LibraryAction.OpenTags).reduce(LibraryAction.ToggleTag(tag.id.toString())).reduce(LibraryAction.ApplyMenu)
        assertEquals(ids.last(), filtered.visibleBooks.single().id)
        val move = LibraryAction.Move(ids.first(), ids.last())
        assertEquals(filtered, filtered.reduce(move))
        val moved = state.reduce(move)
        assertEquals(ids, moved.reduce(LibraryAction.Undo).manualOrder)
        val order = ids.reversed().map { UUID.fromString(it.value) }
        catalog.reorder(order)
        rejected { catalog.reorder(order + order.first()) }
        catalog.delete(renamed)
        db.close()
        open()
        val result = catalog.load().toScreen(LibraryState(tags = emptyList()))
        assertEquals(ids.reversed(), result.library.visibleBooks.map { it.id })
        assertEquals(LibraryLayout.LIST, result.library.layout)
        assertEquals(Theme.DARK, result.settings.display.theme)
        assertTrue(result.library.tags.isEmpty())
        assertTrue(result.library.books.all { it.tagIds.isEmpty() })
        assertEquals(1, result.reading.books.size)
        assertEquals(0, result.reading.books.single().confirmedPages.value)
        assertFalse(result.settings.zoneLocked)
    }

    @Test fun partialHistoryAndExactDayOnlyInJournalZone() = runBlocking {
        journal.changeZone(ZoneId.of("Asia/Yekaterinburg"))
        val history = input.copy(status = CycleStatus.COMPLETE, initial = 0, start = DateValue.YearOnly(Year.of(2020)),
            end = DateValue.Month(YearMonth.of(2021, 5)))
        catalog.save(history, null)
        val entry = catalog.load().entries.single()
        assertTrue(checkNotNull(entry.cycle).historical)
        assertEquals(history.end, entry.cycle.endedOn)
        assertFalse(journal.settings().zoneLocked)
        val today = LocalDate.of(2026, 4, 2)
        val another = history.copy(book = history.book.copy(id = UUID.randomUUID()), end = DateValue.Day(today))
        rejected { catalog.save(another.copy(end = DateValue.Day(today.plusDays(1))), null) }
        assertFalse(journal.settings().zoneLocked)
        catalog.save(another, null)
        rejected { journal.changeZone(ZoneId.of("UTC")) }
        assertTrue(catalog.load().entries.flatMap { it.cycles }.all { !it.hasRecords && it.cycle.rating == null })
        assertTrue(journal.settings().zoneLocked)
    }

    @Test fun metadataEditsKeepCycleAndTechnicalDate() = runBlocking {
        val id = BookId(UUID.randomUUID().toString())
        val draft = BookDraft("Один", "Два", "300", "20", ReadingStatus.WANTED, publisher = "Три",
            publicationYear = "ок. 1917", translator = "Четыре", isbn = "000-77", edition = "Пять")
        catalog.save(draft.input(id), null)
        val stored = catalog.load().entries.single()
        val changed = draft.copy(title = "Шесть", pages = "200", initial = "50")
        catalog.save(changed.input(id), stored)
        rejected { catalog.save(draft.input(id), stored) }
        db.close()
        open()
        val result = catalog.load().toScreen(LibraryState(tags = emptyList())).editions.getValue(id)
        assertEquals(changed, result.draft)
        assertEquals(stored.cycle?.id, result.source.cycle?.id)
        assertEquals(stored.addedAt, result.source.addedAt)
        assertEquals(50, result.details.progress.reached)
    }

    @Test fun shrinkingAcrossKnownReferencesRollsBackMetadataAndCover() = runBlocking {
        catalog.save(input, null, image(6))
        val initial = catalog.load().entries.single()
        val cycle = checkNotNull(initial.cycle)
        journal.append(RecordInput(UUID.randomUUID(), input.book.id, cycle.id,
            LocalDate.of(2026, 3, 10), 181, 300, RecordOrigin.POSITION))
        val existing = catalog.load().entries.single()
        val edit = input.copy(book = existing.book.copy(title = "Другой заголовок", pageCount = 250))
        assertTrue(rejected { catalog.save(edit, existing, image(10)) } is DependentFacts)
        assertEquals(existing, catalog.load().entries.single())
        assertEquals(existing.book.coverKey, directory.list()?.single())
        catalog.save(edit.copy(book = edit.book.copy(pageCount = 320)), existing)
        assertEquals(320, catalog.load().entries.single().book.pageCount)
        assertEquals(300, journal.records(cycle.id).single().input.rangeEnd)
    }

    @Test fun sharedCoverSurvivesUnlinkMissingFileIsHarmless() = runBlocking {
        catalog.save(input, null, image(7))
        val existing = catalog.load().entries.single()
        val shared = checkNotNull(existing.book.coverKey)
        val duplicate = existing.book.copy(id = UUID.randomUUID())
        journal.insertBook(duplicate)
        catalog.save(input, existing)
        assertEquals(7, covers.thumbnail(shared)?.width)
        assertTrue(directory.resolve(shared).delete())
        assertNull(covers.thumbnail(shared))
        assertEquals(2, catalog.load().entries.size)
        assertEquals(duplicate, journal.book(duplicate.id))
    }

    private fun image(width: Int) = ByteArrayOutputStream().use {
        val bitmap = Bitmap.createBitmap(width, 5, Bitmap.Config.ARGB_8888)
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        it.toByteArray()
    }

    @Test fun coverReplacementRollbackRemovalMissingSourceAndSafeCleanup() = runBlocking {
        val bytes = image(3)
        catalog.save(input, null, bytes)
        val entry = catalog.load().entries.single()
        val key = checkNotNull(entry.book.coverKey)
        assertArrayEquals(bytes, directory.resolve(key).readBytes())
        rejected { covers.preview(context.contentResolver, Uri.parse("content://synthetic.invalid/missing")) }
        rejected { catalog.save(input, entry, byteArrayOf(0, 1, 2)) }
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_link BEFORE INSERT ON book_tags BEGIN SELECT RAISE(ABORT, 'synthetic'); END")
        rejected { catalog.save(input, entry, image(4)) }
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_link")
        assertEquals(listOf(key), directory.list()?.toList())
        assertEquals(entry, catalog.load().entries.single())
        assertEquals(3, covers.thumbnail(key)?.width)
        catalog.save(input, entry, image(4))
        val updated = catalog.load().entries.single()
        val replacement = checkNotNull(updated.book.coverKey)
        assertNotEquals(key, replacement)
        assertFalse(directory.resolve(key).exists())
        assertEquals(4, covers.thumbnail(replacement)?.width)
        val orphan = directory.resolve("${UUID.randomUUID()}.cover.part").apply { writeBytes(bytes) }
        val unrelated = directory.resolve("unrelated").apply { writeBytes(bytes) }
        db.close()
        open()
        assertEquals(updated, catalog.load().entries.single())
        assertFalse(orphan.exists())
        assertTrue(unrelated.exists())
        assertNull(covers.thumbnail("../unrelated"))
        catalog.save(input, updated)
        assertFalse(directory.resolve(replacement).exists())
        assertNull(covers.thumbnail(replacement))
        assertNull(catalog.load().entries.single().book.coverKey)
    }

    @Test fun migrateV6RetainsExistingFactsAndTracksWritesWithRollback() = runBlocking {
        oldSchema(6) { old ->
            old.execSQL("INSERT INTO journal_settings VALUES('Asia/Yekaterinburg',1,8,1,'DARK','LIST','TITLE','ASC','DAYS_7')")
            old.execSQL("INSERT INTO books(addedAt,id,title,author,pageCount,format,coverKey) " +
                "VALUES('$now',X'00000000000000000000000000000001','A','B',500,'PAPER','local.cover')")
            old.execSQL("INSERT INTO personal_grants VALUES(9,X'00000000000000000000000000000002',1234,150,1)")
        }
        val dao = db.journal()
        val before = dao.version()
        assertEquals(7, db.openHelper.readableDatabase.version)
        assertEquals("local.cover", dao.books().single().book.coverKey)
        assertEquals(150, dao.grants().single().grant.actualXp)
        assertEquals(8L, dao.settings()?.lastOrder)
        assertEquals(0L, before.generation)
        assertTrue(rejected { db.withTransaction { dao.clearBooks(); error("rollback") } } is IllegalStateException)
        assertEquals(before, dao.version())
        assertEquals("A", dao.books().single().book.title)
        journal.updateDisplay(DisplayPreferences())
        assertTrue(dao.version().revision > before.revision)
    }
}
