package ru.gleb.readingjournal.ui.library

import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId

internal sealed interface LibraryAction {
    data class RenameTag(val id: String, val label: String) : LibraryAction
    data class DeleteTag(val id: String) : LibraryAction
    data class Search(val text: String) : LibraryAction
    data class Status(val value: ReadingStatus?) : LibraryAction
    data class Layout(val value: LibraryLayout) : LibraryAction
    data class SearchTags(val text: String) : LibraryAction
    data class ToggleTag(val id: String) : LibraryAction
    data class MatchTags(val match: TagMatch) : LibraryAction
    data class SortBy(val key: LibrarySortKey) : LibraryAction
    data class Direction(val direction: SortDirection) : LibraryAction
    data class Move(val from: BookId, val to: BookId) : LibraryAction
    data object DismissRangeOffer : LibraryAction
    data object ToggleWithoutTags : LibraryAction
    data object ResetTags : LibraryAction
    data object ResetAll : LibraryAction
    data object OpenTags : LibraryAction
    data object OpenSort : LibraryAction
    data object CloseMenu : LibraryAction
    data object ApplyMenu : LibraryAction
    data object Undo : LibraryAction
    data object DismissUndo : LibraryAction
}

private fun LibraryState.withTags(change: (LibraryMenu.Tags) -> LibraryMenu.Tags) =
    (menu as? LibraryMenu.Tags)?.let { copy(menu = change(it)) } ?: this

private fun LibraryState.withSort(change: (LibrarySort) -> LibrarySort) =
    (menu as? LibraryMenu.Sort)?.let { copy(menu = LibraryMenu.Sort(change(it.draft))) } ?: this

internal fun LibraryState.reduce(action: LibraryAction): LibraryState {
    val before = this
    val after = when (action) {
        is LibraryAction.RenameTag, is LibraryAction.DeleteTag -> return this // Written through Room.
        is LibraryAction.Search -> before.copy(filters = before.filters.copy(query = action.text))
        is LibraryAction.Status -> before.copy(filters = before.filters.copy(status = action.value))
        is LibraryAction.Layout -> before.copy(layout = action.value)
        is LibraryAction.SearchTags -> before.withTags { it.copy(query = action.text) }
        is LibraryAction.ToggleTag -> before.withTags { it.copy(draft = it.draft.toggle(action.id)) }
        is LibraryAction.MatchTags -> before.withTags {
            if (it.draft.withoutTags) it else it.copy(draft = it.draft.copy(match = action.match))
        }
        LibraryAction.DismissRangeOffer -> before.copy(rangeOffer = null)
        LibraryAction.ToggleWithoutTags -> before.withTags { it.copy(draft = it.draft.toggleWithoutTags()) }
        LibraryAction.ResetTags -> before.withTags {
            it.copy(draft = it.draft.copy(ids = emptySet(), withoutTags = false))
        }
        is LibraryAction.SortBy -> before.withSort { it.copy(key = action.key) }
        is LibraryAction.Direction -> before.withSort {
            if (it.key == LibrarySortKey.MANUAL) it else it.copy(direction = action.direction)
        }
        LibraryAction.ResetAll -> before.copy(filters = LibraryFilters())
        LibraryAction.OpenTags -> before.copy(menu = LibraryMenu.Tags(before.filters.tags))
        LibraryAction.OpenSort -> before.copy(menu = LibraryMenu.Sort(before.sort))
        LibraryAction.CloseMenu -> before.copy(menu = null)
        LibraryAction.ApplyMenu -> when (val menu = before.menu) {
            is LibraryMenu.Tags -> before.copy(filters = before.filters.copy(tags = menu.draft), menu = null)
            is LibraryMenu.Sort -> before.copy(sort = menu.draft, menu = null)
            null -> before
        }
        is LibraryAction.Move -> moveBook(before, action.from, action.to)
        LibraryAction.Undo -> undoBookMove(before)
        LibraryAction.DismissUndo -> before.copy(undoOrder = null)
    }
    val reset = before.filters != after.filters || before.sort != after.sort
    // Typing comes from the editor. Clearing all filters starts a new editor.
    val resetSearch = action !is LibraryAction.Search && before.filters.query != after.filters.query
    return after.copy(
        scrollReset = before.scrollReset + if (reset) 1 else 0,
        searchReset = before.searchReset + if (resetSearch) 1 else 0,
    )
}
