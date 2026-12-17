package ru.gleb.readingjournal.app

import androidx.compose.runtime.getValue
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import java.time.Instant
import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.notes.*
import ru.gleb.readingjournal.ui.overview.BookId
internal fun NavGraphBuilder.noteDestinations(
    nav: NavHostController,
    findBook: (BookId) -> DemoEdition?,
    allBooks: () -> List<BookId>,
    updateNotes: (BookId, (DemoEdition) -> DemoEdition?) -> Boolean,
) {
    noteScreens(nav, allBooks) { id ->
        findBook(id)?.let { edition ->
            NoteBook(edition.details, edition.readingCycles(),
                save = { target, draft -> updateNotes(id) { it.saveNote(target, draft, Instant.now()) } },
                delete = { target -> updateNotes(id) { it.deleteNote(target) } })
        }
    }
}
