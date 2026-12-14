package ru.gleb.readingjournal.ui.library

import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.forms.libraryEntries
import ru.gleb.readingjournal.ui.forms.withEdition
import android.app.Application
import android.os.Bundle
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId

internal sealed interface LibraryAction {
    data class Search(val text: String) : LibraryAction
    data class Status(val value: ReadingStatus?) : LibraryAction
    data class Layout(val value: LibraryLayout) : LibraryAction
    data class Scenario(val value: LibraryScenario) : LibraryAction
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

internal class LibraryViewModel(application: Application, saved: SavedStateHandle) : AndroidViewModel(application) {
    // These preferences contain only UI choices and IDs of built-in synthetic fixtures.
    private val preferences = application.getSharedPreferences("library_demo", 0)
    private val restored = saved.get<Bundle>("library_context")
    private val initialScenario = enumOr(restored?.getString("scenario"), LibraryScenario.MANY)
    private val mutable = MutableStateFlow(
        LibraryState(
            scenario = initialScenario,
            books = LibraryFixtures.books(initialScenario),
            filters = LibraryFilters(
                query = restored?.getString("query").orEmpty(),
                status = ReadingStatus.entries.firstOrNull { it.name == restored?.getString("status") },
                tags = TagFilter(
                    ids = restored?.getStringArrayList("tags").orEmpty().toSet(),
                    withoutTags = restored?.getBoolean("withoutTags") == true,
                    match = enumOr(restored?.getString("match"), TagMatch.ANY),
                ),
            ),
            sort = LibrarySort(
                enumOr(preferences.getString("sort", null), LibrarySortKey.ADDED),
                enumOr(preferences.getString("direction", null), SortDirection.DESC),
            ),
            layout = enumOr(preferences.getString("layout", null), LibraryLayout.GRID),
            manualOrder = loadManualOrder(),
        )
    )
    val state = mutable.asStateFlow()

    init {
        saved.setSavedStateProvider("library_context") {
            val current = mutable.value
            Bundle().apply {
                putString("scenario", current.scenario.name)
                putString("query", current.filters.query)
                putString("status", current.filters.status?.name)
                putStringArrayList("tags", ArrayList(current.filters.tags.ids))
                putBoolean("withoutTags", current.filters.tags.withoutTags)
                putString("match", current.filters.tags.match.name)
            }
        }
    }

    fun applyEdition(edition: DemoEdition) {
        mutable.value = mutable.value.withEdition(edition)
    }

    fun onAction(action: LibraryAction) {
        val before = mutable.value
        val after = when (action) {
            is LibraryAction.Search -> before.copy(filters = before.filters.copy(query = action.text))
            is LibraryAction.Status -> before.copy(filters = before.filters.copy(status = action.value))
            is LibraryAction.Layout -> before.copy(layout = action.value)
            is LibraryAction.Scenario -> before.copy(
                scenario = action.value, books = before.editions.libraryEntries(LibraryFixtures.books(action.value)),
                filters = LibraryFilters(), undoOrder = null, menu = null,
            )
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
        if (after == before) return
        if (before.layout != after.layout || before.sort != after.sort || before.manualOrder != after.manualOrder) {
            preferences.edit {
                putString("layout", after.layout.name)
                putString("sort", after.sort.key.name)
                putString("direction", after.sort.direction.name)
                if (before.manualOrder != after.manualOrder) {
                    putString("manual_order", after.manualOrder
                        .filterNot { after.editions[it]?.createdHere == true }.joinToString(",") { it.value })
                }
            }
        }
        val reset = before.filters != after.filters || before.sort != after.sort || before.scenario != after.scenario
        // Typing comes from the editor. Clearing all filters or changing fixtures starts a new editor.
        val resetSearch = action !is LibraryAction.Search && before.filters.query != after.filters.query
        mutable.value = after.copy(
            scrollReset = before.scrollReset + if (reset) 1 else 0,
            searchReset = before.searchReset + if (resetSearch) 1 else 0,
        )
    }

    private fun loadManualOrder() = reconcileManualOrder(
        preferences.getString("manual_order", null)?.split(',').orEmpty().map(::BookId),
        LibraryFixtures.books(LibraryScenario.LARGE),
    )
}

private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default

private fun LibraryState.withTags(change: (LibraryMenu.Tags) -> LibraryMenu.Tags) =
    (menu as? LibraryMenu.Tags)?.let { copy(menu = change(it)) } ?: this

private fun LibraryState.withSort(change: (LibrarySort) -> LibrarySort) =
    (menu as? LibraryMenu.Sort)?.let { copy(menu = LibraryMenu.Sort(change(it.draft))) } ?: this
