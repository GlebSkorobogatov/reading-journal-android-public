package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.library.*
import ru.gleb.readingjournal.ui.overview.BookId

class BookDraftTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val valid = BookDraft("Голоса воды", "Ада Мостова", "500", status = ReadingStatus.READING)
    private val books = LibraryFixtures.books(LibraryScenario.MANY)
    private val library = FixtureLibrary(books = books, manualOrder = books.map { it.id })

    @Test fun initialErrorsInVisualOrderAndNoImplicitSelection() {
        val blank = BookDraft()
        assertNull(blank.status)
        assertFalse(blank.hasExtras)
        assertEquals("0", blank.initial)
        assertEquals(listOf(FormField.TITLE, FormField.AUTHOR, FormField.PAGES, FormField.STATUS),
            validateDraft(blank.copy(title = " \t", author = "\n "), today).keys.toList())
        assertNull(BookEditSession(BookId("demo-1"), null).confirmed(today))
    }

    @Test fun mandatoryIntegersAcceptBothBoundariesButNeverWrapOrParseDecimals() {
        for (invalid in listOf("", " ", "-1", "1.5", "1,5", "1e2", "2147483648", "9".repeat(500))) {
            assertTrue(FormField.PAGES in validateDraft(valid.copy(pages = invalid), today))
            assertTrue(FormField.INITIAL in validateDraft(valid.copy(initial = invalid), today))
        }
        assertTrue(FormField.PAGES in validateDraft(valid.copy(pages = "0"), today))
        assertTrue(FormField.INITIAL in validateDraft(valid.copy(initial = "501"), today))
        for (position in listOf("0", "500", Int.MAX_VALUE.toString())) {
            assertTrue(validateDraft(valid.copy(initial = position, pages = Int.MAX_VALUE.toString()), today).isEmpty())
        }
    }

    @Test fun formatsRemainOptionalAndBibliographyIsLossless() {
        val fields = valid.copy(isbn = "0-000-01-X", publisher = "Очень длинное название ".repeat(1000),
            publicationYear = "ок. 1917", edition = "3-е, с дополнениями")
        for (format in BookFormat.entries) {
            assertEquals(format != BookFormat.UNSPECIFIED, valid.copy(format = format).hasExtras)
            val draft = fields.copy(format = format)
            assertTrue(validateDraft(draft, today).isEmpty())
            assertEquals(draft, newEdition(BookId("demo-1"), draft, today).draft)
        }
    }

    @Test fun duplicateEditionsSurviveFilteringAndManualOrderingByIdOnly() {
        val first = newEdition(BookId("demo-1"), valid, today)
        val second = newEdition(BookId("demo-2"), valid, today)
        val state = library.copy(filters = LibraryFilters(query = "Голоса воды"),
            sort = LibrarySort(LibrarySortKey.MANUAL)).withEdition(first).withEdition(second)
        assertEquals(4, state.visibleBooks.size)
        assertEquals(listOf(second.id, first.id), state.manualOrder.take(2))
        val moved = moveBook(state.copy(filters = LibraryFilters()), first.id, second.id)
        assertEquals(first.id, moved.manualOrder.first())
        val changed = first.edit(valid.copy(title = "После правки"), null)
        val updated = moved.withEdition(changed)
        assertEquals("После правки", updated.books.single { it.id == first.id }.title)
        assertEquals(3, updated.books.count { it.title == valid.title })
        assertEquals(2, updated.editions.readingEntries(emptyList()).size)
    }

    @Test fun initialPageAndHistoricalDatesNeverGenerateHistoryOrAnActiveCycle() {
        val old = HistoricalDate(DatePrecision.YEAR, "1950")
        for (status in ReadingStatus.entries) {
            val edition = newEdition(BookId("demo-1"), valid.copy(initial = "180", status = status, end = old), today)
            assertEquals(today, edition.added)
            assertEquals(if (status == ReadingStatus.COMPLETE) old else HistoricalDate(), edition.draft.end)
            assertEquals(180, edition.details.progress.reached)
            assertEquals(0, edition.details.confirmed.value)
            assertTrue(edition.details.history.isEmpty())
            assertNull(edition.libraryEntry().lastRead)
            assertEquals(status == ReadingStatus.READING,
                library.withEdition(edition).editions.readingEntries(emptyList()).isNotEmpty())
        }
    }

    @Test fun editorRetainsSnapshotAndDoesNotAllowLifecycleChanges() {
        val id = BookId("library-1")
        val source = checkNotNull(findEdition(id, library, emptyList()))
        val owner = BookFormViewModel()
        val editor = owner.open(id, source)
        editor.change(editor.draft.copy(cover = null, status = ReadingStatus.COMPLETE, pages = "400"))
        assertSame(editor, owner.open(id, source))
        assertNotNull(editor.original.cover)
        assertNull(editor.draft.cover)
        assertEquals(ReadingStatus.READING, editor.draft.status)
        assertNull(editor.confirmed(today))
        editor.prepare()
        assertNull(editor.confirmed(today))
        assertEquals(500, source.details.progress.pages)
        editor.change(editor.draft.copy(pages = "600"))
        assertNull(editor.plan)
        val applied = checkNotNull(editor.confirmed(today))
        assertEquals(source.details.history, applied.details.history)
        assertEquals(ReadingStatus.READING, applied.details.status)
        assertEquals(source.tags, applied.tags)
        assertEquals(source.added, applied.added)
        assertTrue(applied.draft.hasExtras)
    }

    @Test fun wantedWithAPastRatedCycleIsDistinctFromABookWithoutAnyCycle() {
        val old = checkNotNull(findEdition(BookId("library-10"), library, emptyList()))
        val new = newEdition(BookId("demo-1"), valid.copy(status = ReadingStatus.WANTED), today)
        assertEquals(ReadingStatus.WANTED, old.draft.status)
        assertTrue(old.draft.historical)
        assertEquals(DatePrecision.UNKNOWN, old.draft.end.precision)
        assertFalse(new.draft.historical)
    }

    @Test fun rangeOfferIsScopedToTheNewEditionAndDoesNotSurviveAFreshDemo() {
        val id = BookId("demo-1")
        val created = newEdition(id, valid.copy(initial = "3"), today)
        assertEquals(id, library.withEdition(created).rangeOffer)
        assertNull(library.withEdition(created).withEdition(created).rangeOffer)
        assertNull(library.withEdition(newEdition(id, valid, today)).rangeOffer)
    }

    @Test fun changingInitialOnlyOnNewBookUpdatesMilestoneWithoutInventingRecords() {
        val source = newEdition(BookId("demo-1"), valid.copy(initial = "180"), today)
        val editor = BookEditSession(source.id, source)
        editor.change(editor.draft.copy(initial = "90", pages = "90"))
        editor.prepare()
        assertNull(editor.plan)
        val applied = checkNotNull(editor.confirmed(today))
        assertEquals(90, applied.details.progress.reached)
        assertEquals(0, applied.details.confirmed.value)
        assertEquals(ReadingStatus.READING, applied.details.status)
    }

    @Test fun correctedOverlappingHistoryCannotClaimAContributionOrReuseTheOldTotal() {
        val book = checkNotNull(findEdition(BookId("library-1"), library, emptyList()))
        val editor = BookEditSession(book.id, book)
        editor.change(book.draft.copy(pages = "170"))
        editor.prepare()
        editor.answers = mapOf(
            "anchor" to ConflictAnswer("0"), "first" to ConflictAnswer("100"),
            "second" to ConflictAnswer("100"), "range" to ConflictAnswer("90", "100"),
            "note" to ConflictAnswer(removePage = true), "quote" to ConflictAnswer("20"),
            "current" to ConflictAnswer("170"), "entry-0" to ConflictAnswer("157", "168"),
        )
        val edition = checkNotNull(editor.confirmed(today))
        val state = library.withEdition(edition)
        assertNull(state.books.first().confirmedPages)
        val updated = checkNotNull(findEdition(book.id, state, emptyList())).details
        assertEquals(updated.history[1].range, updated.history[0].range)
        assertNull(updated.confirmed.value)
        assertNotNull(updated.confirmed.explanation)
        assertEquals(41, book.details.confirmed.value)
        assertEquals(169..180, book.details.history.first().range)
    }
}
