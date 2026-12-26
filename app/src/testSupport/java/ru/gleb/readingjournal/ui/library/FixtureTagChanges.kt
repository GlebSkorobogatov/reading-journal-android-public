package ru.gleb.readingjournal.ui.library

import ru.gleb.readingjournal.ui.forms.libraryEntries
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.domain.model.tagLabel as normalizedLabel
internal fun FixtureLibrary.scenarioBooks(scenario: LibraryScenario): List<LibraryBook> {
    val valid = tags.map { it.id }.toSet()
    return editions.libraryEntries(LibraryFixtures.books(scenario))
        .filterNot { it.id in deleted }.map { it.copy(tagIds = it.tagIds intersect valid) }
}

internal fun FixtureLibrary.changeTag(id: String, label: String?): FixtureLibrary {
    if (tags.none { it.id == id } || (label != null && !tags.allows(label, id))) return this
    val updated = tags.mapNotNull { tag ->
        if (tag.id != id) tag else label?.let { tag.copy(label = it.tagLabel()) }
    }
    val byId = updated.associateBy { it.id }
    return copy(
        tags = updated,
        editions = editions.mapValues { (_, edition) ->
            edition.copy(draft = edition.draft.copy(tags = edition.draft.tags.mapNotNull { byId[it.id] }.toSet()))
        },
        books = if (label != null) books else books.map { it.copy(tagIds = it.tagIds - id) },
        filters = if (label != null) filters else filters.copy(tags = filters.tags.copy(ids = filters.tags.ids - id)),
        menu = null,
    )
}

internal fun FixtureLibrary.deleteDemoBook(id: BookId) = copy(
    books = books.filterNot { it.id == id }, deleted = deleted + id,
    editions = editions - id, manualOrder = manualOrder - id, undoOrder = null,
    rangeOffer = rangeOffer?.takeUnless { it == id },
)
