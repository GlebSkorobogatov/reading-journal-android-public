package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.library.*
import ru.gleb.readingjournal.ui.overview.BookId

class TagsTest {
    private val books = LibraryFixtures.books(LibraryScenario.MANY)
    private val state = FixtureLibrary(books = books, manualOrder = books.map { it.id })
    private val atlas = checkNotNull(findEdition(books.first().id, state, emptyList()))
    private val tag = LibraryTag("tag-1", "Морские пути")
    private val added = newEdition(BookId("demo-1"), BookDraft("Книга", "Автор", "250",
        status = ReadingStatus.WANTED, tags = setOf(tag)), LocalDate.of(2026, 11, 1))

    @Test fun normalizedDuplicatesAndBlanksAreRejected() {
        val saved = state.withEdition(added)
        assertFalse(saved.tags.allows("  мОРСКИЕ\u00a0  пути  "))
        assertSame(saved, saved.changeTag("nature", "   "))
        assertSame(saved, saved.changeTag("nature", "Морские   пути"))
        assertEquals("Дикий лес", saved.changeTag("nature", " Дикий   лес ").tags.first().label)
    }

    @Test fun renameKeepsBothLinksAndRemovalOnlyDropsLinksAndFilter() {
        val saved = state.withEdition(added).withEdition(atlas.edit(atlas.draft.copy(tags = setOf(tag)), null))
            .copy(filters = LibraryFilters(tags = TagFilter(setOf(tag.id))))
        val renamed = saved.changeTag(tag.id, "Мореходы")
        assertEquals(setOf(added.id, atlas.id), renamed.visibleBooks.map { it.id }.toSet())
        for (id in listOf(added.id, atlas.id)) {
            assertEquals(listOf("Мореходы"), findEdition(id, renamed, emptyList())?.tags)
        }
        val cleared = renamed.changeTag(tag.id, null)
        assertEquals(saved.books.map { it.id }, cleared.books.map { it.id })
        assertEquals(atlas.details, cleared.editions[atlas.id]?.details)
        assertTrue(cleared.filters.tags.ids.isEmpty())
        assertTrue(cleared.scenarioBooks(LibraryScenario.MANY).all { tag.id !in it.tagIds })
        assertTrue(state.changeTag("nature", null).scenarioBooks(LibraryScenario.LARGE).none { "nature" in it.tagIds })
    }

    @Test fun deletionIsScopedByIdAndDoesNotResurrectOnScenarioChange() {
        val saved = state.withEdition(added)
        val after = saved.deleteDemoBook(atlas.id)
        assertEquals(saved.tags, after.tags)
        assertEquals(saved.manualOrder - atlas.id, after.manualOrder)
        assertEquals(saved.books.filterNot { it.id == atlas.id }, after.scenarioBooks(LibraryScenario.MANY))
        assertEquals(listOf("Циклы — 3", "Записи чтения — 5", "Цитаты — 1", "Заметки — 1",
            "Отзывы — 0", "Оценки — 2"), atlas.deletionSummary())
        assertTrue(added.deletionSummary().all { it.endsWith("— 0") })
        assertTrue(after.deleteDemoBook(added.id).tags.contains(tag))
    }
}
