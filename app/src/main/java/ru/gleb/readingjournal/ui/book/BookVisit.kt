package ru.gleb.readingjournal.ui.book

import androidx.compose.runtime.saveable.listSaver
import kotlin.math.abs

internal data class BookChrome(val header: Float = 0f, val islands: Float = 0f) {
    fun settled(atStart: Boolean, allowHide: Boolean) = BookChrome(
        header = if (!atStart || header >= .5f) 1f else 0f,
        islands = if (allowHide && islands >= .5f) 1f else 0f,
    )
}

internal data class BookVisit(val tab: Int, val tabs: List<BookChrome?>) {
    val chrome: BookChrome get() = checkNotNull(tabs[tab])

    fun withChrome(chrome: BookChrome) = copy(tabs = tabs.mapIndexed { index, state ->
        if (index == tab) chrome else state
    })

    fun goTo(index: Int) = if (index == tab) this else copy(tab = index, tabs = tabs.mapIndexed { target, state ->
        if (target == index) state ?: chrome else state
    })

    companion object {
        fun start(tab: BookTab) = BookVisit(tab.ordinal, BookTab.entries.map { if (it == tab) BookChrome() else null })
    }
}

internal val BookVisitSaver = listSaver<BookVisit, Float>(
    save = { visit -> listOf(visit.tab.toFloat()) + visit.tabs.flatMap {
        listOf(it?.header ?: -1f, it?.islands ?: -1f)
    } },
    restore = { saved -> BookVisit(saved.first().toInt(), saved.drop(1).chunked(2).map {
        if (it[0] < 0f) null else BookChrome(it[0], it[1])
    }) },
)

internal data class BookScroll(val chrome: BookChrome, val consumed: Float)

/** Delta uses pointer sign: up collapses, down shows the islands before expanding at the top. */
internal fun bookPreScroll(
    chrome: BookChrome,
    delta: Float,
    collapsePx: Float,
    islandPx: Float,
    atStart: Boolean,
    allowHide: Boolean,
): BookScroll {
    val start = if (allowHide) chrome else chrome.copy(islands = 0f)
    val amount = abs(delta)
    if (delta < 0f) {
        val collapse = minOf(amount, (1f - start.header) * collapsePx)
        val hide = if (allowHide) minOf(amount - collapse, (1f - start.islands) * islandPx) else 0f
        return BookScroll(BookChrome(start.header + collapse / collapsePx, start.islands + hide / islandPx),
            -(collapse + hide))
    }
    val show = minOf(amount, start.islands * islandPx)
    val expanded = if (atStart) minOf(amount - show, start.header * collapsePx) else 0f
    return BookScroll(BookChrome(start.header - expanded / collapsePx, start.islands - show / islandPx),
        if (atStart) show + expanded else 0f)
}
