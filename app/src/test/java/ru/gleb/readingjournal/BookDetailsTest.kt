package ru.gleb.readingjournal

import org.junit.Assert.*
import org.junit.Test
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.book.*
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryScenario
import ru.gleb.readingjournal.ui.overview.BookId

class BookDetailsTest {
    private val library = LibraryFixtures.books(LibraryScenario.MANY)
    private val reading = ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books
    private fun book(id: String) = checkNotNull(findBookDetails(BookId(id), library, reading))

    @Test fun resolvesEachSourceByIdEvenWhenTitlesMatch() {
        assertEquals(book("atlas").title, book("library-1").title)
        assertNotEquals(book("atlas").author, book("library-1").author)
        assertEquals("200 из 300 стр. — 67%", book("atlas").progress.label)
        assertEquals("180 из 500 стр. — 36%", book("library-1").progress.label)
        assertNotEquals(book("library-3").id, book("library-8").id)
        assertNull(findBookDetails(BookId("unknown/id"), library, reading))
    }

    @Test fun historyCountsOnlyConfirmedIntervalsWithinReachedPages() {
        for (fixture in library) {
            val book = book(fixture.id.value)
            assertEquals(fixture.confirmedPages, book.confirmedPages)
            val confirmed = book.history.flatMap { it.range }
            assertEquals(confirmed.size, confirmed.toSet().size)
            assertTrue(confirmed.all { it in 1..fixture.reached })
            assertEquals(book.history.size, book.history.map { it.date }.distinct().size)
        }
        assertEquals(41, book("library-1").confirmedPages)
        assertEquals(180, book("library-1").progress.reached)
        assertEquals(168, book("atlas").confirmedPages)
    }

    @Test fun distinguishesUnknownProgressAndConfirmedZero() {
        val unknown = ReadingDemoFixtures.create(DemoScenario.UNKNOWN_PROGRESS).books.single()
        val details = checkNotNull(findBookDetails(unknown.id, library, listOf(unknown)))
        assertNull(details.progress.fraction)
        assertEquals("Достигнутый рубеж неизвестен", details.progress.label)
        assertEquals(0f, book("library-2").progress.fraction)
        assertNull(BookProgress(12, null).fraction)
        assertNull(BookProgress(null, 300).fraction)
    }

    @Test fun progressDoesNotChangeStatusAndStatusDoesNotInventProgress() {
        val full = library.first().copy(reached = 500, status = ReadingStatus.READING)
        val partial = library[2].copy(reached = 80, confirmedPages = 52)
        val sources = listOf(full, partial)
        val a = checkNotNull(findBookDetails(full.id, sources, reading))
        val b = checkNotNull(findBookDetails(partial.id, sources, reading))
        assertEquals(1f, a.progress.fraction)
        assertEquals(ReadingStatus.READING, a.status)
        assertEquals(ReadingStatus.COMPLETE, b.status)
        assertTrue(checkNotNull(b.progress.fraction) < 1f)
        assertEquals(ReadingStatus.entries.toSet(), library.map { book(it.id.value).status }.toSet())
    }

    @Test fun collapseConsumesBeforeIslandsAndLeavesTheRemainingDeltaForContent() {
        val half = bookPreScroll(BookChrome(), -100f, 200f, 96f, atStart = true, allowHide = true)
        assertEquals(BookScroll(BookChrome(.5f, 0f), -100f), half)
        val end = bookPreScroll(half.chrome, -250f, 200f, 96f, atStart = true, allowHide = true)
        assertEquals(BookScroll(BookChrome(1f, 1f), -196f), end)
    }

    @Test fun reverseRevealsIslandsImmediatelyAndExpandsOnlyAtStart() {
        val down = bookPreScroll(BookChrome(1f, 1f), 48f, 200f, 96f, atStart = false, allowHide = true)
        assertEquals(BookScroll(BookChrome(1f, .5f), 0f), down)
        val top = bookPreScroll(down.chrome, 98f, 200f, 96f, atStart = true, allowHide = true)
        assertEquals(BookScroll(BookChrome(.75f, 0f), 98f), top)
    }

    @Test fun settleUsesMidpointAndTouchExplorationKeepsTheIslandsVisible() {
        assertEquals(BookChrome(), BookChrome(.49f, .49f).settled(atStart = true, allowHide = true))
        assertEquals(BookChrome(1f, 1f), BookChrome(.5f, .5f).settled(atStart = true, allowHide = true))
        assertEquals(BookChrome(1f, 0f), BookChrome(.25f, .8f).settled(atStart = false, allowHide = false))
        assertEquals(BookScroll(BookChrome(1f), -200f),
            bookPreScroll(BookChrome(), -320f, 200f, 96f, atStart = true, allowHide = false))
    }

    @Test fun freshTabsInheritAndReturnToTheirOwnVisitState() {
        val reading = BookVisit.start(BookTab.READING).withChrome(BookChrome(1f, 1f))
        val stats = reading.goTo(1)
        assertEquals(reading.chrome, stats.chrome)
        val expanded = stats.withChrome(BookChrome())
        assertEquals(BookChrome(), expanded.goTo(2).chrome)
        assertEquals(BookChrome(1f, 1f), expanded.goTo(2).goTo(0).chrome)
        assertEquals(BookChrome(), BookVisit.start(BookTab.READING).chrome)
        assertEquals(BookTab.STATISTICS.ordinal, BookVisit.start(BookTab.STATISTICS).tab)
    }
}
