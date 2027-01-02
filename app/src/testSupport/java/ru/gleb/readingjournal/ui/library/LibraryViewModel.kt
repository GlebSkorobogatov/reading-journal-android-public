package ru.gleb.readingjournal.ui.library

import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.forms.withEdition
import android.app.Application
import android.os.Bundle
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId
internal class LibraryViewModel(application: Application, saved: SavedStateHandle) : AndroidViewModel(application) {
    private val demoClock = Clock.systemDefaultZone()
    fun readingToday(): LocalDate = LocalDate.now(demoClock)

    // These preferences contain only UI choices and IDs of built-in synthetic fixtures.
    private val preferences = application.getSharedPreferences("library_demo", 0)
    private val restored = saved.get<Bundle>("library_context")
    private val initialScenario = enumOr(restored?.getString("scenario"), LibraryScenario.MANY)
    private val mutable = MutableStateFlow(
        FixtureLibrary(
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
                putStringArrayList("tags", ArrayList(current.filters.tags.ids.filter { id -> LibraryFixtures.tags.any { it.id == id } }))
                putBoolean("withoutTags", current.filters.tags.withoutTags)
                putString("match", current.filters.tags.match.name)
            }
        }
    }

    fun applyEdition(edition: DemoEdition) {
        mutable.value = mutable.value.withEdition(edition)
    }

    fun applyNotes(edition: DemoEdition) {
        val current = mutable.value
        mutable.value = current.copy(editions = current.editions + (edition.id to edition))
    }

    fun delete(id: BookId) { mutable.value = mutable.value.deleteDemoBook(id) }

    fun scenario(value: LibraryScenario) {
        val before = mutable.value
        mutable.value = before.copy(scenario = value, books = before.scenarioBooks(value),
            filters = LibraryFilters(), undoOrder = null, menu = null,
            scrollReset = before.scrollReset + 1, searchReset = before.searchReset + 1)
    }

    fun onAction(action: LibraryAction) {
        val before = mutable.value
        val after = when (action) {
            is LibraryAction.RenameTag -> before.changeTag(action.id, action.label)
            is LibraryAction.DeleteTag -> before.changeTag(action.id, null)
            else -> with(before.ui.reduce(action)) {
                before.copy(filters = filters, sort = sort, layout = layout, manualOrder = manualOrder,
                    undoOrder = undoOrder, menu = menu, scrollReset = scrollReset, searchReset = searchReset,
                    rangeOffer = rangeOffer)
            }
        }
        if (after == before) return
        if (before.layout != after.layout || before.sort != after.sort || before.manualOrder != after.manualOrder) {
            preferences.edit {
                putString("layout", after.layout.name)
                putString("sort", after.sort.key.name)
                putString("direction", after.sort.direction.name)
                if (before.manualOrder != after.manualOrder) {
                    putString("manual_order", after.manualOrder
                        .filterNot { after.editions[it]?.addedToDemoLibrary == true }.joinToString(",") { it.value })
                }
            }
        }
        mutable.value = after
    }

    private fun loadManualOrder() = reconcileManualOrder(
        preferences.getString("manual_order", null)?.split(',').orEmpty().map(::BookId),
        LibraryFixtures.books(LibraryScenario.LARGE),
    )
}

private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
