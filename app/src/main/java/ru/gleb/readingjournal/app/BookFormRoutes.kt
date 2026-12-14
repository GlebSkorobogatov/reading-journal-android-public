package ru.gleb.readingjournal.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.*
import androidx.navigation.compose.composable
import java.time.LocalDate
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.overview.BookId

internal const val AddBookPath = "AddBook"
internal const val DemoBookAdded = "Книга добавлена в демоверсию"
internal const val EditBookPath = "EditBook"
private const val EditRoute = "$EditBookPath/{bookId}"
private const val PreviewPath = "CoverPreview"
private const val WizardPath = "BookConflicts"
private const val SummaryPath = "BookChanges"

internal fun NavGraphBuilder.formDestinations(
    nav: NavHostController,
    find: (BookId) -> DemoEdition?,
    nextId: () -> BookId,
    applied: (DemoEdition, Boolean) -> Unit,
) {
    fun back(page: NavBackStackEntry) {
        if (nav.currentBackStackEntry == page) nav.popBackStack()
    }

    fun commit(page: NavBackStackEntry, session: BookEditSession) {
        if (nav.currentBackStackEntry != page) return
        val edition = session.confirmed(LocalDate.now()) ?: return
        val adding = session.source == null
        if (nav.popBackStack(if (adding) AddBookPath else EditRoute, inclusive = true)) {
            applied(edition, adding)
        }
    }

    @Composable
    fun Editor(page: NavBackStackEntry, id: BookId, source: DemoEdition?) {
        val session = viewModel<BookFormViewModel>(page).open(id, source)
        BookForm(session.original, session.draft, source != null, session::change, onPreview = { cover ->
            val choice = coverChoices.indexOfFirst { it.first == cover }
            if (choice >= 0 && nav.currentBackStackEntry == page) nav.navigate("$PreviewPath/$choice")
        }, onSave = {
            if (nav.currentBackStackEntry == page) {
                session.prepare()
                if (session.plan == null) commit(page, session) else nav.navigate(WizardPath)
            }
        }, onBack = { back(page) }, stableKey = session.id.value)
    }

    composable(AddBookPath) { page -> Editor(page, nextId(), null) }
    composable(EditRoute, arguments = listOf(navArgument("bookId") { type = NavType.StringType })) { page ->
        val source = page.arguments?.getString("bookId")?.let(::BookId)?.let(find)
        if (source == null) UnavailableBook(nav, page) else Editor(page, source.id, source)
    }
    composable("$PreviewPath/{choice}", arguments = listOf(navArgument("choice") { type = NavType.IntType })) { page ->
        val cover = page.arguments?.getInt("choice")?.let { coverChoices.getOrNull(it)?.first }
        val parent = remember(page) { nav.previousBackStackEntry }
        val session = parent?.let { existingSession(it) }
        if (cover == null || session == null) {
            UnavailableBook(nav, page)
        } else {
            CoverPreview(cover, onBack = { back(page) }, onUse = {
                if (nav.currentBackStackEntry == page) {
                    session.change(session.draft.copy(cover = cover))
                    back(page)
                }
            })
        }
    }
    for (path in listOf(WizardPath, SummaryPath)) {
        composable(path) { page ->
            val parent = remember(page) {
                try { nav.getBackStackEntry(EditRoute) } catch (_: IllegalArgumentException) { null }
            }
            val session = parent?.let { existingSession(it) }
            val plan = session?.plan
            when {
                session == null || plan == null -> UnavailableBook(nav, page)
                path == WizardPath -> ConflictWizard(plan, session.answers, { session.answers = it },
                    onReview = {
                        if (plan.valid(session.answers) && nav.currentBackStackEntry == page) nav.navigate(SummaryPath)
                    }, onBack = { back(page) })
                else -> ConflictSummary(plan, session.answers, onConfirm = { commit(page, session) },
                    onBack = { back(page) })
            }
        }
    }
}

// A restored navigation stack can outlive the in-memory demo after process death.
// Never substitute a different book or publish an orphaned result in that case.
@Composable
private fun existingSession(parent: NavBackStackEntry): BookEditSession? {
    if (parent.destination.route !in listOf(AddBookPath, EditRoute)) return null
    return viewModel<BookFormViewModel>(parent).session
}

@Composable
internal fun PreviouslyReadSheet(onRange: () -> Unit, onDismiss: () -> Unit) {
    JournalSheet(onDismiss, showClose = false) {
        Text("Указать уже прочитанные страницы?", Modifier.semantics { heading() }, style = JournalType.section)
        Text("$DemoBookAdded. Для подтверждения страниц нужен достоверный точный день чтения. " +
            "Если вы его не помните, вернитесь к этому позже на карте страниц.")
        JournalButton("Указать страницы", onRange, Modifier.fillMaxWidth())
        JournalButton("Позже", onDismiss, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
    }
}
