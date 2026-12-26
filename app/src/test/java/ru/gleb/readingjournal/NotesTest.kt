package ru.gleb.readingjournal

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.demo.AnalyticsDemo
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import androidx.lifecycle.SavedStateHandle
import ru.gleb.readingjournal.ui.book.ReadingCycleAction
import ru.gleb.readingjournal.ui.forms.applyCycleAction
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryScenario
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.notes.*
import ru.gleb.readingjournal.ui.overview.BookId

class NotesTest {
    private val now = Instant.parse("2026-12-16T12:00:00Z")
    private val library = FixtureLibrary(books = LibraryFixtures.books(LibraryScenario.MANY))
    private val demo = ReadingDemoViewModel(SavedStateHandle()).state.value

    private fun edition(id: String) = checkNotNull(AnalyticsDemo.edition(demo, library, BookId(id)))
    private fun rows(id: String) = edition(id).let { edition ->
        val book = edition.details
        noteRows(book.id, book.title, book.author, book.excerpts, edition.readingCycles())
    }

    @Test fun caseInsensitiveBodySearchAndFilteringUseAllBookIdsAndStableChronology() {
        val atlas = rows("atlas")
        val globe = atlas + rows("library-1") + rows("library-3")
        assertEquals(2, filterNotes(globe, " ДОРОГА ", NoteKind.QUOTE, false).size)
        assertEquals(listOf("atlas", "library-1"), filterNotes(globe, "Дорога", null, true).map { it.bookId.value })
        assertEquals("library-3", filterNotes(globe, "РЕКОЙ", null, false).single().bookId.value)
        assertTrue(filterNotes(globe, "Миры", null, false).isEmpty())
        assertEquals(listOf(NoteKind.QUOTE, NoteKind.NOTE), filterNotes(atlas, "", null, false).map { it.target.kind })
        assertEquals(listOf(NoteKind.NOTE, NoteKind.QUOTE), filterNotes(atlas, "", null, true).map { it.target.kind })
    }

    @Test fun pageStartsEmptyIsOptionalAndIsCheckedAgainstThisBookOnly() {
        val before = edition("atlas")
        val note = NoteTarget(NoteKind.NOTE)
        val new = before.noteSource(note)!!
        assertEquals("", new.initial.page)
        for (page in listOf("0", "301", "9.5", "-1", "2147483648")) {
            assertNull(before.saveNote(note, NoteDraft("Текст", page), now))
        }
        assertNull(before.saveNote(note, NoteDraft(" \n "), now))
        val saved = before.saveNote(note, NoteDraft("Первый абзац.\n\nВторой абзац."), now)!!
        val created = saved.details.excerpts.last()
        assertNull(created.page)
        val edited = saved.saveNote(NoteTarget(NoteKind.NOTE, created.id),
            NoteDraft("Изменено", "300"), now.plusSeconds(5))!!.details.excerpts.last()
        assertEquals(300, edited.page)
        assertEquals(now, edited.createdAt)
        assertNull(saved.saveNote(NoteTarget(NoteKind.QUOTE, created.id), NoteDraft("Текст"), now))
    }

    @Test fun ratingUsesIntegerPointsAndOneReviewPerCycleSurvivesRereading() {
        val before = edition("library-3")
        val current = before.readingCycles().first()
        val target = NoteTarget(NoteKind.REVIEW, current.id.value)
        assertNotNull(before.noteSource(target)!!.excerpt)
        assertNull(before.saveNote(target, NoteDraft("Текст", points = 0), now))
        assertNull(before.saveNote(target, NoteDraft("Текст", points = 11), now))
        val saved = before.saveNote(target, NoteDraft("Новая версия", points = 1), now)!!
            .saveNote(target, NoteDraft("Последняя версия", points = 10), now)!!
        assertEquals(1, saved.details.excerpts.count { it.type == NoteKind.REVIEW })
        assertEquals("Последняя версия", saved.readingCycles().first().review?.text)
        val reread = saved.applyCycleAction(current.id, ReadingCycleAction.REREAD, LocalDate.of(2026, 12, 16))!!
        assertNull(reread.readingCycles().first().review)
        assertNull(reread.readingCycles().first().noteRating)
        assertEquals("10 из 10", reread.readingCycles()[1].ratingLabel())
        val removed = reread.deleteNote(target)!!
        assertNull(removed.readingCycles()[1].review)
        assertEquals("10 из 10", removed.readingCycles()[1].ratingLabel())
        assertNull(removed.deleteNote(target)!!.readingCycles()[1].ratingLabel())
    }

    @Test fun editingFixtureTextPreservesUnknownRatingUntilAnExplicitReplacement() {
        val before = edition("library-1")
        val archived = before.readingCycles().first { it.number == 2 }
        val target = NoteTarget(NoteKind.REVIEW, archived.id.value)
        val initial = before.noteSource(target)!!.initial
        assertEquals("4,5", archived.ratingLabel())
        assertNull(initial.points)
        assertTrue(initial.keepFixtureRating)
        val withText = before.saveNote(target, initial.copy(text = "Книга о картах"), now)!!
        assertEquals("4,5", withText.readingCycles().first { it.id == archived.id }.ratingLabel())
        val changed = withText.saveNote(target, initial.copy(text = "Книга о картах", points = 9,
            keepFixtureRating = false), now)!!
        val updated = changed.readingCycles().first { it.id == archived.id }
        assertEquals("9 из 10", updated.ratingLabel())
        assertNull(updated.rating)
        assertEquals(before.readingCycles().first(), changed.readingCycles().first())
    }

    @Test fun ratingCanExistAndBeRemovedWithoutReviewText() {
        val before = edition("atlas")
        val cycle = before.readingCycles().first()
        val target = NoteTarget(NoteKind.REVIEW, cycle.id.value)
        val rated = before.saveNote(target, NoteDraft(points = 5), now)!!
        val result = rated.readingCycles().first()
        assertNull(result.review)
        assertEquals("5 из 10", result.ratingLabel())
        val cleared = rated.saveNote(target, NoteDraft(), now)!!.readingCycles().first()
        assertNull(cleared.ratingLabel())
        assertNull(cleared.review)
    }
}
