package ru.gleb.readingjournal

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.*
import ru.gleb.readingjournal.ui.overview.BookId

class LibraryStateTest {
    private val books = LibraryFixtures.books(LibraryScenario.MANY)
    private val order = reconcileManualOrder(emptyList(), books)
    private val manual = LibrarySort(LibrarySortKey.MANUAL)

    @Test fun searchesTitleAndAuthorIgnoringCaseAndOuterSpaces() {
        assertEquals(listOf(BookId("library-1")), filterBooks(books, LibraryFilters("  АТЛАС ")).map { it.id })
        assertEquals(books.filter { it.author == "Мира Севрина" }, filterBooks(books, LibraryFilters("сЕвРиНа")))
        assertEquals(emptyList<LibraryBook>(), filterBooks(books, LibraryFilters("Природа")))
    }

    @Test fun emptyAndWhitespaceQueriesReturnAllBooks() {
        for (query in listOf("", " ", "\t  ")) {
            val filters = LibraryFilters(query)
            assertFalse(filters.active)
            assertEquals(books, filterBooks(books, filters))
        }
    }

    @Test fun allFourStatusesApplyIndividually() {
        for (status in ReadingStatus.entries) {
            val found = filterBooks(books, LibraryFilters(status = status))
            assertEquals(6, found.size)
            assertTrue(found.all { it.status == status })
        }
        assertEquals(books, filterBooks(books, LibraryFilters(status = null)))
    }

    @Test fun tagAnyAndAllUseDifferentSets() {
        val tags = TagFilter(setOf("nature", "science"))
        assertEquals(listOf("library-1", "library-2", "library-13", "library-14"), matchTags(tags))
        assertEquals(listOf("library-2"), matchTags(tags.copy(match = TagMatch.ALL)))
    }

    @Test fun noTagsAndOrdinaryTagsAreMutuallyExclusive() {
        val untagged = TagFilter(setOf("science")).toggleWithoutTags()
        assertEquals(1, untagged.activeCount)
        assertTrue(untagged.ids.isEmpty())
        assertEquals(books.filter { it.tagIds.isEmpty() }.map { it.id.value }, matchTags(untagged))
        assertEquals(TagFilter(ids = setOf("science")), untagged.toggle("science"))
        assertEquals(TagFilter(), untagged.toggleWithoutTags())
    }

    @Test fun searchStatusAndTagsIntersect() {
        val filters = LibraryFilters("между строк", ReadingStatus.WANTED, TagFilter(setOf("science")))
        assertEquals(listOf(books[1]), filterBooks(books, filters))
        assertTrue(filterBooks(books, filters.copy(status = ReadingStatus.READING)).isEmpty())
    }

    @Test fun everyAutomaticSortHonorsBothDirections() {
        val a = books[0].copy(author = "Аркадий", lastRead = LocalDate.of(2026, 1, 2))
        val b = books[1].copy(author = "Борис", lastRead = LocalDate.of(2026, 1, 1),
            cycles = listOf(DemoCycle(1, 1.5)))
        val ascendingFirst = mapOf(
            LibrarySortKey.ADDED to b, LibrarySortKey.LAST_READ to b, LibrarySortKey.TITLE to a,
            LibrarySortKey.AUTHOR to a, LibrarySortKey.PROGRESS to b, LibrarySortKey.RATING to b,
        )
        assertEquals(LibrarySortKey.entries.toSet() - LibrarySortKey.MANUAL, ascendingFirst.keys)
        for ((key, first) in ascendingFirst) {
            val last = if (first == a) b else a
            assertEquals(key.name, listOf(first, last), sortBooks(listOf(b, a), LibrarySort(key, SortDirection.ASC)))
            assertEquals(key.name, listOf(last, first), sortBooks(listOf(a, b), LibrarySort(key, SortDirection.DESC)))
        }
    }

    @Test fun datesAndRatingsUnknownStayAtTheEndInEitherDirection() {
        for (direction in SortDirection.entries) {
            for (key in listOf(LibrarySortKey.LAST_READ, LibrarySortKey.RATING)) {
                val field: (LibraryBook) -> Any? =
                    if (key == LibrarySortKey.LAST_READ) ({ it.lastRead }) else ({ it.rating })
                val sorted = sortBooks(books, LibrarySort(key, direction))
                assertEquals(books.count { field(it) == null }, sorted.takeLastWhile { field(it) == null }.size)
            }
        }
    }

    @Test fun tiesAndDuplicateEditionsAreStableByIdInEveryDirection() {
        val twins = listOf(books[7], books[2])
        assertEquals(1, twins.map { it.title to it.author }.distinct().size)
        assertEquals(2, twins.map { it.id }.distinct().size)
        val equal = twins.map { books[2].copy(id = it.id) }
        for (key in LibrarySortKey.entries - LibrarySortKey.MANUAL) {
            for (direction in SortDirection.entries) {
                assertEquals(listOf("library-3", "library-8"),
                    sortBooks(equal, LibrarySort(key, direction)).map { it.id.value })
            }
        }
        assertEquals(2, filterBooks(books, LibraryFilters("Голоса воды")).size)
    }

    @Test fun initialManualOrderIsNewestFirstIndependentOfPriorSorting() {
        val alphabetical = sortBooks(books, LibrarySort(LibrarySortKey.TITLE, SortDirection.ASC))
        assertNotEquals(books, alphabetical)
        assertEquals(books.map { it.id }, reconcileManualOrder(emptyList(), alphabetical))
    }

    @Test fun filtersAndAutomatedSortingDoNotRewriteManualOrder() {
        val state = LibraryState(books = books, sort = manual, manualOrder = order)
        val moved = moveBook(state, books[1].id, books[0].id)
        val filtered = moved.copy(filters = LibraryFilters(tags = TagFilter(setOf("nature"))))
        val alphabetical = filtered.copy(sort = LibrarySort(LibrarySortKey.TITLE, SortDirection.ASC))
        assertEquals(listOf(books[1], books[0], books[12]), filtered.visibleBooks)
        assertEquals(listOf(books[0], books[12], books[1]), alphabetical.visibleBooks)
        assertEquals(filtered.visibleBooks, alphabetical.copy(sort = manual).visibleBooks)
        assertEquals(moved.manualOrder, alphabetical.copy(sort = manual, filters = LibraryFilters()).visibleBooks.map { it.id })
    }

    @Test fun newBookPrependsAndRetainsExistingSequence() {
        val custom = order.reversed()
        val added = books.first().copy(id = BookId("new"), added = LocalDate.of(2026, 1, 1))
        assertEquals(listOf(added.id) + custom, reconcileManualOrder(custom, books + added))
    }

    @Test fun moveThenUndoRestoresOnlyTheLastMove() {
        val state = LibraryState(books = books, sort = manual, manualOrder = order)
        val once = moveBook(state, order[0], order[2])
        val twice = moveBook(once, order[1], order[3])
        assertEquals(listOf(order[1], order[2], order[0], order[3]), once.manualOrder.take(4))
        assertNotEquals(once.manualOrder, twice.manualOrder)
        val undone = undoBookMove(twice)
        assertEquals(once.manualOrder, undone.manualOrder)
        assertNull(undone.undoOrder)
        assertSame(undone, undoBookMove(undone))
    }

    @Test fun moveRejectsFiltersAutomaticOrderAndMissingIds() {
        val state = LibraryState(books = books, sort = manual, manualOrder = order)
        val locked = listOf(
            state.copy(filters = LibraryFilters("атлас")),
            state.copy(filters = LibraryFilters(status = ReadingStatus.READING)),
            state.copy(filters = LibraryFilters(tags = TagFilter(setOf("nature")))),
            state.copy(filters = LibraryFilters(tags = TagFilter(withoutTags = true))),
            state.copy(sort = LibrarySort()),
        )
        locked.forEach { assertSame(it, moveBook(it, order[0], order[1])) }
        assertSame(state, moveBook(state, BookId("missing"), order[0]))
    }

    @Test fun progressUsesReachedAndRatingUsesLatestRatedCycle() {
        val book = books.first()
        assertEquals(180, book.reached)
        assertEquals(41, book.confirmedPages)
        assertEquals(120, book.separateBookmark)
        assertEquals(36, book.percent)
        assertEquals(.36f, book.progress, .001f)
        assertEquals(4.5, book.rating)
        assertNull(books[1].rating)
        assertNull(books[1].separateBookmark)
        assertEquals(100, books[2].percent)
        assertEquals(0, books[1].percent)
        assertEquals(100, books[14].percent)
        assertEquals(ReadingStatus.COMPLETE, books[2].status)
        assertEquals(ReadingStatus.READING, books[8].copy(reached = books[8].pages).status)
    }

    @Test fun bookCountsUseRussianPluralForms() {
        assertEquals(listOf("0 книг", "1 книга", "2 книги", "11 книг", "14 книг", "21 книга", "24 книги", "100 книг"),
            listOf(0, 1, 2, 11, 14, 21, 24, 100).map(::booksCount))
        assertEquals("21 книгу", booksCount(21, accusative = true))
        assertEquals("0 из 1 книги", filteredBooksCount(0, 1))
        assertEquals("2 из 11 книг", filteredBooksCount(2, 11))
    }

    private fun matchTags(tags: TagFilter) = filterBooks(books, LibraryFilters(tags = tags)).map { it.id.value }
}
