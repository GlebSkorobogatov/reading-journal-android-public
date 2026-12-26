package ru.gleb.readingjournal.app

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.notes.*
import ru.gleb.readingjournal.ui.overview.BookId

internal const val LibraryNotesRoute = "LibraryNotes"
private const val EditorPath = "NoteEditor"

internal fun NavHostController.openNote(bookId: BookId, target: NoteTarget) {
    val path = "$EditorPath/${Uri.encode(bookId.value)}/${target.kind.name}"
    val route = target.id?.let { "$path?target=${Uri.encode(it)}" } ?: path
    navigate(route) { launchSingleTop = true }
}

internal class NoteBook(
    val details: BookDetails,
    val cycles: List<BookReadingCycle>,
    val save: suspend (NoteTarget, NoteDraft) -> Boolean,
    val delete: suspend (NoteTarget) -> Boolean,
)

internal fun NavGraphBuilder.noteScreens(
    nav: NavHostController,
    allBooks: () -> List<BookId>,
    findBook: (BookId) -> NoteBook?,
) {
    composable(LibraryNotesRoute) { page ->
        val current by nav.currentBackStackEntryAsState()
        val rows = allBooks().mapNotNull(findBook).flatMap { edition ->
            val book = edition.details
            noteRows(book.id, book.title, book.author, book.excerpts, edition.cycles)
        }
        LibraryNotes(rows, active = current == page, onBack = { if (current == page) nav.popBackStack() },
            onEdit = { if (current == page) nav.openNote(it.bookId, it.target) },
            onDelete = { row ->
                nav.currentBackStackEntry == page && findBook(row.bookId)?.delete(row.target) == true
            })
    }
    composable("$EditorPath/{bookId}/{kind}?target={target}", arguments = listOf(
        navArgument("bookId") { type = NavType.StringType },
        navArgument("kind") { type = NavType.StringType },
        navArgument("target") { type = NavType.StringType; nullable = true; defaultValue = null },
    )) { page ->
        val bookId = page.arguments?.getString("bookId")?.let(::BookId)
        val kind = NoteKind.entries.firstOrNull { it.name == page.arguments?.getString("kind") }
        val target = remember(page, kind) { kind?.let { NoteTarget(it, page.arguments?.getString("target")) } }
        val edition = bookId?.let(findBook)
        val source = if (edition != null && target != null) noteSource(edition.details, edition.cycles, target) else null
        if (edition == null || target == null || source == null) {
            UnavailableBook(nav, page)
        } else {
            val current by nav.currentBackStackEntryAsState()
            val session = viewModel<NoteEditorSession>(viewModelStoreOwner = page) {
                NoteEditorSession(source) { draft -> edition.save(target, draft) }
            }
            NoteEditor(edition.details.title, target.kind, session, active = current == page,
                onBack = { if (nav.currentBackStackEntry == page) nav.popBackStack() })
        }
    }
}
