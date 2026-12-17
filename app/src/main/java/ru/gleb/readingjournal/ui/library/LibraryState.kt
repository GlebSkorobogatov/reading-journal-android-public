package ru.gleb.readingjournal.ui.library

import java.text.Collator
import java.time.LocalDate
import java.util.Locale
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.overview.BookId

internal data class LibraryTag(val id: String, val label: String)

internal enum class TagMatch(val label: String) {
    ANY("Любой тег"), ALL("Все теги")
}

internal data class TagFilter(
    val ids: Set<String> = emptySet(),
    val withoutTags: Boolean = false,
    val match: TagMatch = TagMatch.ANY,
) {
    val activeCount: Int get() = if (withoutTags) 1 else ids.size

    fun toggle(id: String) = copy(ids = if (id in ids) ids - id else ids + id, withoutTags = false)
    fun toggleWithoutTags() = copy(ids = emptySet(), withoutTags = !withoutTags)
}

internal data class LibraryFilters(
    val query: String = "",
    val status: ReadingStatus? = null,
    val tags: TagFilter = TagFilter(),
) {
    val active: Boolean get() = query.isNotBlank() || status != null || tags.activeCount > 0
}

internal enum class LibraryLayout(val label: String) { GRID("Сетка"), LIST("Список") }

internal enum class LibrarySortKey(val label: String) {
    ADDED("Дата добавления"), LAST_READ("Последнее чтение"), TITLE("Название"),
    AUTHOR("Автор"), PROGRESS("Прогресс"), RATING("Оценка"), MANUAL("Ручной порядок"),
}

internal enum class SortDirection(val label: String) { DESC("По убыванию"), ASC("По возрастанию") }
internal data class LibrarySort(
    val key: LibrarySortKey = LibrarySortKey.ADDED,
    val direction: SortDirection = SortDirection.DESC,
)

internal data class CycleRating(val ordinal: Int, val rating: Double?)

internal data class LibraryBook(
    val id: BookId,
    val title: String,
    val author: String,
    val status: ReadingStatus,
    val added: LocalDate,
    val lastRead: LocalDate?,
    val pages: Int?,
    val reached: Int?,
    val confirmedPages: Int?,
    val tagIds: Set<String> = emptySet(),
    val cycles: List<CycleRating> = emptyList(),
    val cover: Int? = null,
    val coverKey: String? = null,
    val addedAt: java.time.Instant? = null,
) {
    val reachedProgress = ReachedProgress(reached, pages)
    val progress get() = reachedProgress.fraction
    val percent get() = reachedProgress.percent
    val rating: Double? get() = cycles.filter { it.rating != null }.maxByOrNull { it.ordinal }?.rating
}

internal sealed interface LibraryMenu {
    data class Tags(val draft: TagFilter, val query: String = "") : LibraryMenu
    data class Sort(val draft: LibrarySort) : LibraryMenu
}

internal data class LibraryState(
    val books: List<LibraryBook> = emptyList(),
    val filters: LibraryFilters = LibraryFilters(),
    val sort: LibrarySort = LibrarySort(),
    val layout: LibraryLayout = LibraryLayout.GRID,
    val manualOrder: List<BookId> = emptyList(),
    val undoOrder: List<BookId>? = null,
    val menu: LibraryMenu? = null,
    val scrollReset: Int = 0,
    val searchReset: Int = 0,
    val tags: List<LibraryTag> = emptyList(),
    val rangeOffer: BookId? = null,
) {
    val canReorder: Boolean get() = sort.key == LibrarySortKey.MANUAL && !filters.active
    val visibleBooks: List<LibraryBook> = sortBooks(filterBooks(books, filters), sort, manualOrder)
}

internal fun filterBooks(books: List<LibraryBook>, filters: LibraryFilters): List<LibraryBook> {
    val query = filters.query.trim()
    val tags = filters.tags
    return books.filter { book ->
        (filters.status == null || book.status == filters.status) &&
            (book.title.contains(query, ignoreCase = true) || book.author.contains(query, ignoreCase = true)) &&
            when {
                tags.withoutTags -> book.tagIds.isEmpty()
                tags.ids.isEmpty() -> true
                tags.match == TagMatch.ALL -> book.tagIds.containsAll(tags.ids)
                else -> tags.ids.any { it in book.tagIds }
            }
    }
}

private val russian = Locale.forLanguageTag("ru-RU")

internal fun sortBooks(
    books: List<LibraryBook>,
    sort: LibrarySort,
    order: List<BookId> = emptyList(),
): List<LibraryBook> {
    val positions = order.withIndex().associate { it.value to it.index }
    val collator = Collator.getInstance(russian).apply { strength = Collator.SECONDARY }
    fun <T : Comparable<T>> compare(a: T?, b: T?): Int = when {
        a == null -> if (b == null) 0 else 1
        b == null -> -1
        sort.direction == SortDirection.ASC -> a.compareTo(b)
        else -> b.compareTo(a)
    }
    fun compareText(a: String, b: String) =
        if (sort.direction == SortDirection.ASC) collator.compare(a, b) else collator.compare(b, a)
    return books.sortedWith { a, b ->
        val primary = when (sort.key) {
            LibrarySortKey.ADDED -> compare(a.addedAt, b.addedAt).takeIf { it != 0 } ?: compare(a.added, b.added)
            LibrarySortKey.LAST_READ -> compare(a.lastRead, b.lastRead)
            LibrarySortKey.TITLE -> compareText(a.title, b.title)
            LibrarySortKey.AUTHOR -> compareText(a.author, b.author)
            LibrarySortKey.PROGRESS -> {
                // Compare fractions exactly even when two displayed percentages round to the same value.
                if (a.progress == null || b.progress == null) compare(a.progress, b.progress)
                else compare(checkNotNull(a.reached).toLong() * checkNotNull(b.pages),
                    checkNotNull(b.reached).toLong() * checkNotNull(a.pages))
            }
            LibrarySortKey.RATING -> compare(a.rating, b.rating)
            LibrarySortKey.MANUAL -> (positions[a.id] ?: Int.MAX_VALUE).compareTo(positions[b.id] ?: Int.MAX_VALUE)
        }
        if (primary != 0) primary else a.id.value.compareTo(b.id.value)
    }
}

internal fun reconcileManualOrder(saved: List<BookId>, books: List<LibraryBook>): List<BookId> {
    val available = books.map { it.id }.toSet()
    val retained = saved.distinct().filter { it in available }
    val retainedIds = retained.toSet()
    val newBooks = books.filter { it.id !in retainedIds }
    return sortBooks(newBooks, LibrarySort()).map { it.id } + retained
}

internal fun moveBook(state: LibraryState, from: BookId, to: BookId): LibraryState {
    val order = state.manualOrder
    val fromIndex = order.indexOf(from)
    val toIndex = order.indexOf(to)
    if (!state.canReorder || fromIndex < 0 || toIndex < 0 || fromIndex == toIndex ||
        state.books.none { it.id == from } || state.books.none { it.id == to }) return state
    val moved = order.toMutableList().apply { removeAt(fromIndex); add(toIndex, from) }
    return state.copy(manualOrder = moved.toList(), undoOrder = order)
}

internal fun undoBookMove(state: LibraryState): LibraryState =
    state.undoOrder?.let { state.copy(manualOrder = it, undoOrder = null) } ?: state

internal fun booksCount(count: Int, accusative: Boolean = false): String {
    val word = when {
        count % 100 in 11..14 -> "книг"
        count % 10 == 1 -> if (accusative) "книгу" else "книга"
        count % 10 in 2..4 -> "книги"
        else -> "книг"
    }
    return "$count $word"
}

internal fun filteredBooksCount(count: Int, total: Int): String {
    val word = if (total % 10 == 1 && total % 100 != 11) "книги" else "книг"
    return "$count из $total $word"
}
