package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.ui.book.findBookDetails
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryScenario
import ru.gleb.readingjournal.ui.overview.BookId

class ConflictPlanTest {
    private val library = LibraryFixtures.books(LibraryScenario.MANY)
    private fun book(id: String) = checkNotNull(findBookDetails(BookId(id), library, emptyList()))
    private val atlas = book("library-1")
    private val original = BookDraft(atlas.title, atlas.author, "500", status = atlas.status)
    private val proposed = original.copy(pages = "400")
    private val plan = checkNotNull(conflictPlan(atlas, original, proposed, emptyMap()))
    private val answers = mapOf(
        "anchor" to ConflictAnswer("300"),
        "first" to ConflictAnswer("360"),
        "second" to ConflictAnswer("390"),
        "range" to ConflictAnswer("350", "390"),
        "note" to ConflictAnswer(removePage = true),
        "quote" to ConflictAnswer("380"),
    )

    @Test fun noWizardForUnrelatedEditsOrCompatiblePageCount() {
        for (next in listOf(original.copy(author = "Иное имя"), original.copy(pages = "600"),
            original.copy(pages = "480"))) {
            assertNull(conflictPlan(atlas, original, next, emptyMap()))
        }
        // A book with a matching title is not the previous-cycle fixture.
        val another = atlas.copy(id = BookId("second-edition"))
        assertNull(conflictPlan(another, original, proposed, emptyMap()))
    }

    @Test fun allPageReferencesNeedExplicitCorrectionsBeforeConfirmation() {
        assertEquals(answers.keys, plan.items.map { it.id }.toSet())
        assertFalse(plan.valid(emptyMap()))
        answers.keys.forEach { id ->
            assertFalse(plan.valid(answers - id))
            assertThrows(IllegalArgumentException::class.java) { plan.resolve(answers - id) }
        }
        assertTrue(plan.valid(answers))
        assertEquals("500", original.pages)
        assertEquals(500, atlas.progress.pages)
        assertEquals(ReadingStatus.READING, atlas.status)
    }

    @Test fun rejectInvalidOrIncompatiblePagesIncludingAfterAnotherCorrection() {
        for (value in listOf("", " ", "-1", "3,5", "401", "2147483648")) {
            assertFalse(plan.valid(answers + ("anchor" to ConflictAnswer(value))))
        }
        assertFalse(plan.valid(answers + ("quote" to ConflictAnswer("0"))))
        assertFalse(plan.valid(answers + ("anchor" to ConflictAnswer("361"))))
        assertFalse(plan.valid(answers + ("second" to ConflictAnswer("389"))))
        assertTrue(plan.valid(answers + ("anchor" to ConflictAnswer("0"))))
        assertTrue(plan.valid(answers + ("quote" to ConflictAnswer("400"))))
    }

    @Test fun rangeRequiresOrderedPositiveBoundsWithinVolumeAndReachedPage() {
        for (range in listOf(ConflictAnswer("0", "390"), ConflictAnswer("390", "389"),
            ConflictAnswer("1", ""), ConflictAnswer("2", "401"), ConflictAnswer("350", "391"))) {
            assertFalse(plan.valid(answers + ("range" to range)))
        }
        assertTrue(plan.valid(answers + ("range" to ConflictAnswer("390", "390"))))
    }

    @Test fun removeOnlyOptionalPageAndKeepAcceptedCorrectionsForNextEdit() {
        assertFalse(plan.changesCurrentHistory)
        val remove = ConflictAnswer(removePage = true)
        for (id in answers.keys) {
            assertEquals(id == "note" || id == "quote", plan.valid(answers + (id to remove)))
        }
        val result = plan.resolve(answers)
        assertEquals(atlas.history, result.history)
        assertEquals(180, result.reached)
        assertEquals(2, atlas.excerpts.size)
        val edited = atlas.copy(progress = atlas.progress.copy(pages = 400))
        assertNull(conflictPlan(edited, proposed, proposed.copy(pages = "390"), result.corrections))
        val next = checkNotNull(conflictPlan(edited, proposed, proposed.copy(pages = "389"), result.corrections))
        assertEquals(listOf("second", "range"), next.items.map { it.id })
        assertEquals("350–390", next.items.last().old.label)
        val again = next.resolve(mapOf("second" to ConflictAnswer("389"), "range" to ConflictAnswer("350", "389")))
        assertEquals(remove, again.corrections["note"])
        assertEquals("380", again.corrections["quote"]?.value)
    }

    @Test fun currentCycleKeepsEveryUnchangedEntryAndRejectsAnIncompatibleMilestone() {
        val source = atlas.copy(id = BookId("current"))
        val smaller = checkNotNull(conflictPlan(source, original, original.copy(pages = "175"), emptyMap()))
        assertEquals(listOf("current", "entry-0"), smaller.items.map { it.id })
        assertTrue(smaller.changesCurrentHistory)
        val fixed = mapOf("current" to ConflictAnswer("175"), "entry-0" to ConflictAnswer("169", "175"))
        assertFalse(smaller.valid(fixed + ("current" to ConflictAnswer("174"))))
        assertFalse(smaller.valid(fixed + mapOf(
            "current" to ConflictAnswer("25"), "entry-0" to ConflictAnswer("12", "25"))))
        val result = smaller.resolve(fixed)
        assertEquals(source.history.drop(1), result.history.drop(1))
        assertEquals(source.history.first().date, result.history.first().date)
        assertEquals(169..175, result.history.first().range)
        assertEquals(7, result.history.first().pageCount)
        assertEquals(175, result.reached)
        assertEquals(169..180, source.history.first().range)
    }

    @Test fun raisedInitialPositionWithHistoryNeedsAnExplicitCompatibleMilestone() {
        val moved = checkNotNull(conflictPlan(atlas, original, original.copy(initial = "210"), emptyMap()))
        assertFalse(moved.valid(mapOf("current" to ConflictAnswer("200"))))
        val result = moved.resolve(mapOf("current" to ConflictAnswer("210")))
        assertEquals(210, result.initial)
        assertEquals(210, result.reached)
        assertEquals(atlas.history, result.history)
        val within = checkNotNull(conflictPlan(atlas, original, original.copy(initial = "100"), emptyMap()))
        assertTrue(within.items.isEmpty())
        assertEquals(180, within.resolve(emptyMap()).reached)
    }

    @Test fun datesOutsideRecordedDaysRequireCorrectionWithoutInventingPartialDays() {
        val finished = book("library-3")
        val draft = BookDraft(finished.title, finished.author, "246", status = finished.status)
        val before = HistoricalDate(DatePrecision.YEAR, "2025")
        val after = HistoricalDate(DatePrecision.DAY, day = LocalDate.of(2026, 11, 20))
        for (proposal in listOf(draft.copy(end = before), draft.copy(start = after))) {
            val invalid = checkNotNull(conflictPlan(finished, draft, proposal, emptyMap()))
            assertEquals(finished.history.size, invalid.inconsistentDates.size)
            assertFalse(invalid.valid(emptyMap()))
        }
        val partial = draft.copy(start = HistoricalDate(DatePrecision.MONTH, "2026", 11))
        val allowed = checkNotNull(conflictPlan(finished, draft, partial, emptyMap()))
        assertTrue(allowed.valid(emptyMap()))
        assertEquals(finished.history, allowed.resolve(emptyMap()).history)
    }
}
