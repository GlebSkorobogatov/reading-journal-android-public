package ru.gleb.readingjournal.app

import android.util.Log
import androidx.compose.foundation.background
import ru.gleb.readingjournal.ui.forms.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import android.net.Uri
import java.time.LocalDate
import androidx.navigation.compose.*
import ru.gleb.readingjournal.BuildConfig
import ru.gleb.readingjournal.demo.AnalyticsDemo
import ru.gleb.readingjournal.demo.ChangePersonal
import ru.gleb.readingjournal.ui.achievements.AchievementsPage
import ru.gleb.readingjournal.SAVE_EVIDENCE
import ru.gleb.readingjournal.ui.achievements.PersonalAction
import ru.gleb.readingjournal.ui.analytics.AnalyticsPage
import ru.gleb.readingjournal.demo.ComponentCatalog
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoUi
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.demo.demoJournalZone
import ru.gleb.readingjournal.ui.book.*
import ru.gleb.readingjournal.ui.overview.*
import ru.gleb.readingjournal.ui.library.*
import ru.gleb.readingjournal.ui.notes.deleteNote
import ru.gleb.readingjournal.ui.settings.SettingsPage
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.ui.designsystem.*
@Composable
fun JournalApp(model: FixtureShellViewModel = viewModel(), demo: ReadingDemoViewModel = viewModel(),
    nav: NavHostController = rememberNavController()) {
    val state = model.state.collectAsStateWithLifecycle()
    val overview = demo.state.collectAsStateWithLifecycle()
    val libraryModel: LibraryViewModel = viewModel()
    val library = libraryModel.state.collectAsStateWithLifecycle()
    JournalTheme(state.value.theme) {
        JournalBars()
        fun publish(edition: DemoEdition) {
            libraryModel.applyEdition(edition)
            demo.showEditions(libraryModel.state.value.editions)
        }
        JournalShell(state, overview, demo::onAction, library, libraryModel::onAction, model, nav,
            libraryModel::readingToday, onApply = ::publish, select = libraryModel::scenario, remove = { id ->
                libraryModel.delete(id)
                val current = libraryModel.state.value
                demo.showEditions(current.editions, current.deleted)
            }, updateCycle = { id, change ->
            val current = AnalyticsDemo.edition(demo.state.value, libraryModel.state.value, id)
            val updated = current?.let(change)
            if (updated != null) publish(updated)
            updated != null
        }, updateNotes = { id, change ->
            val current = AnalyticsDemo.edition(demo.state.value, libraryModel.state.value, id)
            val updated = current?.let(change)
            if (updated != null && updated != current) libraryModel.applyNotes(updated)
            updated != null
        })
    }
}
@Composable
private fun JournalShell(
    state: State<ShellState>,
    overview: State<ReadingDemoUi>,
    onDemoAction: (DemoAction) -> Unit,
    library: State<FixtureLibrary>,
    onLibraryAction: (LibraryAction) -> Unit,
    shell: FixtureShellViewModel,
    nav: NavHostController,
    readingToday: () -> LocalDate,
    onApply: (DemoEdition) -> Unit,
    select: (LibraryScenario) -> Unit,
    remove: (BookId) -> Unit,
    updateCycle: (BookId, (DemoEdition) -> DemoEdition?) -> Boolean,
    updateNotes: (BookId, (DemoEdition) -> DemoEdition?) -> Boolean,
) {
    val notices = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    Surface(Modifier.fillMaxSize().testTag("theme-${LocalJournalDark.current}"), color = LocalJournalColors.current.background) {
        NavHost(nav, RootRoute, Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).clipToBounds(),
            enterTransition = { fadeIn(tween(Motion.transition)) },
            exitTransition = { fadeOut(tween(Motion.transition)) },
            predictivePopEnterTransition = { _ -> fadeIn(tween(Motion.transition)) },
            predictivePopExitTransition = { _ -> fadeOut(tween(Motion.transition)) },
        ) {
            composable(RootRoute) {
                JournalRoots(nav, overview.value.reading, overview.value.statistics,
                    { onDemoAction(DemoAction.StepPeriod(it)) }, { id, direction ->
                        onDemoAction(if (direction == null) DemoAction.TogglePin(id) else DemoAction.MovePin(id, direction))
                    },
                    rememberUpdatedState(library.value.ui), onLibraryAction, shell) { settingsNav ->
                    SettingsNavigation(settingsNav, state, shell, overview, onDemoAction, library, onLibraryAction, select)
                }
            }
            StatisticsDestination.entries.forEach { destination ->
                composable(destination.route) { page ->
                    ShellPage(destination.title, onAction = { if (nav.currentBackStackEntry == page) nav.popBackStack() }) {
                        if (destination == StatisticsDestination.ACHIEVEMENTS) {
                            AchievementsPage(overview.value.achievements) { action ->
                                onDemoAction(ChangePersonal(action))
                                if (action is PersonalAction.Receive) {
                                    notices.currentSnackbarData?.dismiss()
                                    scope.launch { notices.showSnackbar("Награда получена в демопримере") }
                                }
                                true
                            }
                        } else {
                            val data = remember(overview.value, library.value) {
                                AnalyticsDemo.snapshot(overview.value, library.value)
                            }
                            AnalyticsPage(destination, data, onBook = { id ->
                                if (nav.currentBackStackEntry == page) nav.openBook(BookStatistics(id))
                            }, onEdit = { entry ->
                                if (nav.currentBackStackEntry == page) {
                                    nav.openReadingRecord(entry.bookId, entry.cycleId, recordId = entry.sample.id)
                                }
                            })
                        }
                    }
                }
            }
            fun find(id: BookId) = AnalyticsDemo.edition(overview.value, library.value, id)
            bookDestinations(nav, ::find, updateCycle, updateNotes) { id -> remove(id) }
            noteDestinations(nav, ::find, allBooks = {
                (library.value.books.map { it.id } + overview.value.catalog.map { it.id }).distinct()
            }, updateNotes)
            formDestinations(nav, ::find, tags = { library.value.tags }, nextId = {
                BookId("demo-${library.value.editions.values.count { it.createdHere } + library.value.deleted.size + 1}")
            }) { edition, adding ->
                onApply(edition)
                // A modal sheet owns its own feedback. Keep all other notices inside
                // the existing Compose window, including on Android 8.
                notices.currentSnackbarData?.dismiss()
                if (!adding || edition.draft.initial.toInt() == 0) {
                    val message = if (adding) DemoBookAdded else "Изменения применены в демоверсии"
                    scope.launch { notices.showSnackbar(message) }
                }
            }
            composable("ManageTags") {
                ManageTags(library.value.ui, library.value.editions.mapValues { it.value.draft.tags.map { tag -> tag.id }.toSet() }, onLibraryAction) { nav.popBackStack() }
            }
            readingRecordDestinations(nav, ::find, readingToday, updateCycle)
            composable(ReadingCompletionRoute, arguments = readingRouteArguments) { page ->
                val (bookId, cycleId) = page.readingTarget()
                val edition = find(bookId)
                val cycle = edition?.readingCycles()?.firstOrNull {
                    it.id == cycleId && it.status == ReadingStatus.COMPLETE
                }
                if (edition == null || cycle == null || !edition.changedCycle) UnavailableBook(nav, page)
                else ReadingCompletionScreen(edition.details, cycle) { nav.popBackStack() }
            }
        }
        JournalNotices(notices)
        var rangeUnavailable by rememberSaveable { mutableStateOf(false) }
        library.value.rangeOffer?.let { id ->
            val dismiss = { onLibraryAction(LibraryAction.DismissRangeOffer) }
            PreviouslyReadSheet(message = DemoBookAdded, onRange = {
                val book = library.value.editions[id]?.details
                dismiss()
                if (book?.status == ReadingStatus.READING) {
                    nav.openPreviousPages(id, book.cycleId)
                } else {
                    rangeUnavailable = true
                }
            }, onDismiss = dismiss)
        }
        if (rangeUnavailable) {
            JournalDialog("Страницы не добавлены",
                "В демоверсии новый диапазон можно записать только в текущем цикле со статусом «Читаю».",
                onDismiss = { rangeUnavailable = false })
        }
    }
}

private fun NavGraphBuilder.bookDestinations(nav: NavHostController, findBook: (BookId) -> DemoEdition?,
    updateCycle: (BookId, (DemoEdition) -> DemoEdition?) -> Boolean,
    updateNotes: (BookId, (DemoEdition) -> DemoEdition?) -> Boolean,
    delete: (BookId) -> Unit,
) {
    val arguments = listOf(navArgument("bookId") { type = NavType.StringType })
    for ((route, tab) in listOf(BookReadingPath to BookTab.READING, BookStatisticsPath to BookTab.STATISTICS)) {
        composable("$route/{bookId}", arguments = arguments) { page ->
            val id = page.arguments?.getString("bookId")?.let(::BookId)
            val edition = id?.let(findBook)
            if (edition != null) {
                val book = edition.details
                val current by nav.currentBackStackEntryAsState()
                BookScreen(book.copy(historyTitle = "Демонстрационная история",
                    unknownContribution = "Вклад записи недоступен в демонстрации"), tab, onBack = { nav.popBackStack() },
                    onInformation = { nav.openBook(BookInformation(book.id)) },
                    cycles = edition.readingCycles(),
                    notesActive = current == page,
                    onEditNote = { if (nav.currentBackStackEntry == page) nav.openNote(book.id, it) },
                    onDeleteNote = { target ->
                        nav.currentBackStackEntry == page && updateNotes(book.id) { it.deleteNote(target) }
                    },
                    onRecord = { cycleId -> nav.openReadingRecord(book.id, cycleId) },
                    onMap = { cycleId -> nav.openReadingMap(book.id, cycleId) },
                    onEditRecord = { cycleId, recordId ->
                        if (nav.currentBackStackEntry == page) nav.openReadingRecord(book.id, cycleId, recordId = recordId)
                    },
                    onDeleteRecord = { cycleId, recordId ->
                        nav.currentBackStackEntry == page &&
                            updateCycle(book.id) { it.deleteReadingRecord(cycleId, recordId) }
                    },
                    onCycleAction = { cycleId, action ->
                        val applied = nav.currentBackStackEntry == page &&
                            updateCycle(book.id) { it.applyCycleAction(cycleId, action, LocalDate.now()) }
                        if (applied && action == ReadingCycleAction.COMPLETE) {
                            nav.navigate("ReadingCompletion/${Uri.encode(book.id.value)}/${Uri.encode(cycleId.value)}") {
                                launchSingleTop = true
                            }
                        }
                        applied
                    },
                    onCycleDates = { cycleId, start, end, today ->
                        val currentPage = nav.currentBackStackEntry == page
                        val applied = currentPage &&
                            updateCycle(book.id) { it.correctCycleDates(cycleId, start, end, today) }
                        Log.i(SAVE_EVIDENCE,
                            "fixture date save book=${book.id.value} cycle=${cycleId.value} " +
                                "start=${start.label} end=${end.label} currentPage=$currentPage applied=$applied")
                        applied
                    })
            } else {
                UnavailableBook(nav, page)
            }
        }
    }
    composable("$BookInformationPath/{bookId}", arguments = arguments) { page ->
        val book = page.arguments?.getString("bookId")?.let(::BookId)?.let(findBook)
        if (book != null) {
            var deleting by remember(book.id) { mutableStateOf(false) }
            BookInformationScreen(book.id, book.draft, book.tags, book.added,
                onBack = { nav.popBackStack() }, onEdit = { nav.openBook(EditBook(book.id)) },
                onDelete = { deleting = true })
            if (deleting) DeleteBookSheet(book,
                dismiss = { deleting = false }, confirm = {
                    if (nav.currentBackStackEntry == page && nav.popBackStack(RootRoute, inclusive = false)) {
                        deleting = false
                        delete(book.id)
                    }
                })
        } else {
            UnavailableBook(nav, page)
        }
    }
}

@Composable
private fun SettingsNavigation(
    nav: androidx.navigation.NavHostController,
    state: State<ShellState>,
    shell: FixtureShellViewModel,
    overview: State<ReadingDemoUi>,
    onDemoAction: (DemoAction) -> Unit,
    library: State<FixtureLibrary>,
    onLibraryAction: (LibraryAction) -> Unit,
    select: (LibraryScenario) -> Unit,
) {
    SettingsHost(nav) {
        composable("ManageTags") {
            ManageTags(library.value.ui, library.value.editions.mapValues { it.value.draft.tags.map { tag -> tag.id }.toSet() }, onLibraryAction) { nav.popBackStack() }
        }
        composable(SettingsRoute) {
            ShellPage(SettingsRoute, onAction = { nav.popBackStack() }) {
                val zone by shell.demoZone.collectAsStateWithLifecycle()
                SettingsPage(
                    theme = state.value.theme,
                    onTheme = shell::selectTheme,
                    zone = demoJournalZone(overview.value.scenario, zone),
                    onZone = { shell.selectDemoZone(overview.value.scenario, it) },
                    onManageTags = { nav.navigate("ManageTags") { launchSingleTop = true } },
                ) {
                    if (BuildConfig.DEBUG) {
                        JournalButton("Каталог компонентов · debug", {
                            nav.navigate("Компоненты") { launchSingleTop = true }
                        })
                        JournalButton("Наборы демонстрации · debug", {
                            nav.navigate("DemoScenarios") { launchSingleTop = true }
                        })
                    }
                }
            }
        }
        if (BuildConfig.DEBUG) {
            composable("Компоненты") {
                ShellPage("Компоненты", onAction = { nav.popBackStack() }) { ComponentCatalog() }
            }
            composable("DemoScenarios") {
                ShellPage("Наборы демонстрации", onAction = { nav.popBackStack() }) {
                    val chrome = LocalChromeObstruction.current
                    Column(Modifier.chromeScroll().fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = Space.lg, end = Space.lg, bottom = chrome.bottom + Space.lg,
                            top = chrome.top + Space.lg),
                        verticalArrangement = Arrangement.spacedBy(Space.md)) {
                        DemoScenario.entries.forEach { scenario ->
                            JournalChip(scenario.title, overview.value.scenario == scenario,
                                { onDemoAction(DemoAction.SelectScenario(scenario)) }, Modifier.fillMaxWidth())
                        }
                        LibraryScenario.entries.forEach { scenario ->
                            JournalChip(scenario.label, library.value.scenario == scenario,
                                { select(scenario) }, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}
