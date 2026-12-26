package ru.gleb.readingjournal

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.app.LocalPageReview
import ru.gleb.readingjournal.app.noteCommand
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.forms.ConflictAnswer
import ru.gleb.readingjournal.ui.library.LibrarySort
import ru.gleb.readingjournal.ui.library.LibrarySortKey
import ru.gleb.readingjournal.ui.library.LibraryState
import ru.gleb.readingjournal.ui.library.SortDirection
import ru.gleb.readingjournal.ui.library.sortBooks
import ru.gleb.readingjournal.ui.notes.*
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class LocalNotesTest {
    private val now = Instant.parse("2026-04-02T10:45:00Z")
    private val settings = JournalSettings(ZoneId.of("UTC"), false, DisplayPreferences())
    private fun id(n: Int) = UUID(0, n.toLong())

    private fun entry(number: Int, vararg points: Int?): CatalogEntry {
        val book = Book(id(number), "Одинаковые названия", "Автор $number", 200)
        val cycles = points.mapIndexed { index, score ->
            val cycle = ReadingCycle(id(10 * number + index), book.id, index + 1,
                if (index == points.lastIndex) CycleStatus.READING else CycleStatus.COMPLETE, rating = score)
            CatalogCycle(cycle, 7, emptyList())
        }.reversed()
        return CatalogEntry(book, now, cycles, emptySet())
    }

    private fun screen(vararg entries: CatalogEntry) =
        Catalog(entries.toList(), emptyList(), settings).toScreen(LibraryState(), Clock.fixed(now, settings.zone))

    @Test fun everyIntegerPointMapsToOneMoreHalfStarAndUnknownDatesStayUnknown() {
        for (points in 1..10) {
            val state = screen(entry(1, points))
            assertEquals(points * 0.5, state.library.books.single().rating)
            val edition = state.editions.values.single()
            val cycle = edition.cycles.single()
            val initial = noteSource(edition.details, edition.cycles, NoteTarget(NoteKind.REVIEW, cycle.id.value))?.initial
            assertEquals(NoteDraft(points = points), initial)
            assertNull(cycle.rating)
            assertNull(cycle.noteRating?.recordedAt)
            assertEquals("$points из 10", cycle.ratingLabel())
        }
        for (bad in listOf(-1, 0, 11, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { entry(1, bad) }
            assertThrows(IllegalArgumentException::class.java) { NoteChange.Review(id(10), 7, "Текст", bad) }
        }
    }

    @Test fun latestRatedOrdinalWinsEvenIfAnEarlierCycleWasReopenedAndMissingIsLast() {
        val first = entry(1, 10, 1, null)
        val reopened = first.copy(cycles = first.cycles.map {
            it.copy(cycle = it.cycle.copy(status = if (it.cycle.ordinal == 1) CycleStatus.READING else CycleStatus.COMPLETE))
        })
        val books = screen(reopened, entry(2, 9), entry(3, null)).library.books
        assertEquals(listOf(0.5, 4.5, null), books.map { it.rating })
        for (direction in SortDirection.entries) {
            val sorted = sortBooks(books, LibrarySort(LibrarySortKey.RATING, direction))
            val expected = if (direction == SortDirection.ASC) listOf(1, 2, 3) else listOf(2, 1, 3)
            assertEquals(expected.map { id(it).toString() }, sorted.map { it.id.value })
        }
    }

    @Test fun cyrillicSearchAcrossEditionsAndCyclesUsesBodyTypeAndCreationTime() {
        val first = entry(1, 7, null)
        val second = entry(2, null)
        val note = BookNote(id(31), first.book.id, BookNoteKind.NOTE, "За рекой", null, now, now.plusSeconds(30))
        val quote = BookNote(id(32), second.book.id, BookNoteKind.QUOTE, "Над РЕКОЙ", 200, now.plusSeconds(1), now.plusSeconds(1))
        val archive = first.cycles.last()
        val review = CycleReview(archive.cycle.id, "Снова за рекой", now.plusSeconds(2), now.plusSeconds(2))
        val a = first.copy(notes = listOf(note), cycles = listOf(first.cycles.first(), archive.copy(review = review)))
        val state = screen(a, second.copy(notes = listOf(quote)))
        val rows = state.editions.values.flatMap {
            val book = it.details
            noteRows(book.id, book.title, book.author, book.excerpts, it.cycles)
        }
        assertEquals(listOf(NoteKind.REVIEW, NoteKind.QUOTE, NoteKind.NOTE),
            filterNotes(rows, " РеКой ", null, false).map { it.target.kind })
        assertEquals("За рекой", filterNotes(rows, "", null, true).first().excerpt?.text)
        assertEquals(id(2).toString(), filterNotes(rows, "рекой", NoteKind.QUOTE, true).single().bookId.value)
        assertTrue(filterNotes(rows, "Автор", null, false).isEmpty())
        assertNull(a.noteCommand(NoteTarget(NoteKind.REVIEW, archive.cycle.id.toString()),
            NoteDraft("Текст", keepFixtureRating = true)))
        assertNull(a.noteCommand(NoteTarget(NoteKind.QUOTE, note.id.toString()), null))
        assertEquals(NoteChange.Review(archive.cycle.id, 7, null, 7),
            a.noteCommand(NoteTarget(NoteKind.REVIEW, archive.cycle.id.toString()), null)?.change)
    }

    @Test fun wizardRequiresAnExplicitActionForEachReferenceAndAllowsOnlyOptionalLinksToBeCleared() {
        val book = entry(1, null)
        val first = BookNote(id(30), book.book.id, BookNoteKind.NOTE, "Первая", 200, now, now)
        val second = first.copy(id = id(31), kind = BookNoteKind.QUOTE)
        val source = book.copy(notes = listOf(first, second, first.copy(id = id(32), page = 100)))
        val plan = PageCountPlan(source, 100, 0)
        val review = LocalPageReview(plan)
        val (note, quote) = review.items
        assertEquals(2, review.items.size)
        val answers = mapOf(note.id to ConflictAnswer("100"), quote.id to ConflictAnswer(removePage = true))
        assertFalse(review.valid(answers - quote.id))
        assertFalse(plan.valid(review.repairs(answers - quote.id)))
        assertTrue(review.valid(answers))
        val repairs = review.repairs(answers)
        assertTrue(plan.valid(repairs))
        assertEquals(100..100, repairs[PageReference.Note(first.id)])
        assertTrue(repairs.containsKey(PageReference.Note(second.id)))
        assertNull(repairs[PageReference.Note(second.id)])
        for (invalid in listOf(0..0, 1..2, 101..101)) {
            assertFalse(plan.valid(repairs + (PageReference.Note(second.id) to invalid)))
        }
        assertTrue(review.consequences(answers).single().contains("Текст"))
    }
}
