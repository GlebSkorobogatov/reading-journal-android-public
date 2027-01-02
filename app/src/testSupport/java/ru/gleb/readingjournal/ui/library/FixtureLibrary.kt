package ru.gleb.readingjournal.ui.library

import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.overview.BookId

internal data class FixtureLibrary(
    val scenario: LibraryScenario = LibraryScenario.MANY,
    val books: List<LibraryBook> = emptyList(),
    val filters: LibraryFilters = LibraryFilters(),
    val sort: LibrarySort = LibrarySort(),
    val layout: LibraryLayout = LibraryLayout.GRID,
    val manualOrder: List<BookId> = emptyList(),
    val undoOrder: List<BookId>? = null,
    val menu: LibraryMenu? = null,
    val scrollReset: Int = 0,
    val searchReset: Int = 0,
    val editions: Map<BookId, DemoEdition> = emptyMap(),
    val tags: List<LibraryTag> = LibraryFixtures.tags,
    val deleted: Set<BookId> = emptySet(),
    val rangeOffer: BookId? = null,
    val analyticsEdited: Boolean = false,
) {
    val ui get() = LibraryState(books, filters, sort, layout, manualOrder, undoOrder, menu, scrollReset, searchReset,
        tags, rangeOffer)
    val canReorder: Boolean get() = sort.key == LibrarySortKey.MANUAL && !filters.active
    val visibleBooks: List<LibraryBook> = sortBooks(filterBooks(books, filters), sort, manualOrder)
}


internal fun moveBook(state: FixtureLibrary, from: BookId, to: BookId): FixtureLibrary {
    val result = moveBook(state.ui, from, to)
    return state.copy(manualOrder = result.manualOrder, undoOrder = result.undoOrder)
}
