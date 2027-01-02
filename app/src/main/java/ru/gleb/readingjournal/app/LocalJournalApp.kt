package ru.gleb.readingjournal.app

import android.net.Uri
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import ru.gleb.readingjournal.domain.model.CycleChange
import ru.gleb.readingjournal.domain.model.CycleTransition
import ru.gleb.readingjournal.domain.model.JournalSettings
import ru.gleb.readingjournal.ui.book.BookScreen
import ru.gleb.readingjournal.ui.book.BookTab
import ru.gleb.readingjournal.ui.book.ReadingCompletionScreen
import ru.gleb.readingjournal.ui.book.ReadingCycleAction
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.BookInformationScreen
import ru.gleb.readingjournal.ui.forms.ManageTags
import ru.gleb.readingjournal.ui.forms.deletionSummary
import ru.gleb.readingjournal.ui.library.LibraryAction
import ru.gleb.readingjournal.ui.analytics.AnalyticsPage
import ru.gleb.readingjournal.ui.achievements.AchievementsPage
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.StatisticsDestination
import androidx.lifecycle.compose.LifecycleResumeEffect
import ru.gleb.readingjournal.ui.settings.SettingsContent
import ru.gleb.readingjournal.ui.settings.SettingsHeading
import java.time.ZoneId

@Composable
internal fun LocalJournalApp() {
    val model = viewModel<CatalogViewModel>()
    val screen by model.state.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    val theme = screen?.settings?.display?.theme?.name?.let(ThemeMode::valueOf) ?: ThemeMode.SYSTEM
    JournalTheme(theme) {
        JournalBars()
        ExportHost(model.export)
        RestoreHost(model.restore)
        CompositionLocalProvider(LocalCoverReader provides model.reader) {
            Surface(Modifier.fillMaxSize().testTag("theme-${LocalJournalDark.current}"),
                color = LocalJournalColors.current.background) {
                val loaded = screen
                if (loaded != null) {
                    key(loaded.generation) { LocalGraph(loaded, model) }
                    error?.let { JournalDialog("Локальная библиотека", it, model::dismiss) }
                } else {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.lg),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (error == null) CircularProgressIndicator() else {
                            Text(error.orEmpty())
                            JournalButton("Повторить", { model.load() })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalGraph(loaded: CatalogState, model: CatalogViewModel) {
    LifecycleResumeEffect(loaded.settings.zone) {
        val update = model.watchJournalDate()
        onPauseOrDispose { update.cancel() }
    }
    val screen by rememberUpdatedState(loaded)
    val library = rememberUpdatedState(loaded.library)
    val shell = viewModel<ShellViewModel>(key = "local-shell-${loaded.generation}")
    val nav = rememberNavController()
    val args = listOf(navArgument("bookId") { type = NavType.StringType })
    fun edition(page: NavBackStackEntry) = page.arguments?.getString("bookId")?.let { screen.editions[BookId(it)] }
    fun back(page: NavBackStackEntry) {
        if (nav.currentBackStackEntry == page) nav.popBackStack()
    }
    NavHost(nav, RootRoute, Modifier.fillMaxSize().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).testTag("local-library"),
        enterTransition = { fadeIn(tween(Motion.transition)) }, exitTransition = { fadeOut(tween(Motion.transition)) }) {
        composable(RootRoute) {
            JournalRoots(nav, screen.reading, screen.analytics.statistics, model::stepPeriod, model::changePin,
                library, model::action, shell) { settingsNav ->
                SettingsHost(settingsNav) {
                    composable(SettingsRoute) {
                        JournalChrome(SettingsRoute, "Назад", { settingsNav.popBackStack() }) {
                            val current = screen.settings
                            SettingsContent(
                                ThemeMode.valueOf(current.display.theme.name), { model.theme(it) },
                                "Локальная библиотека. Книги, записи, отзывы, оценки, награды и настройки сохраняются на этом устройстве.",
                                { settingsNav.navigate("ManageTags") },
                                { ZoneChoice(current) { model.zone(it) } },
                            ) {
                                ExportCard(model.export, model.restore)
                            }
                        }
                    }
                    composable("ManageTags") {
                        ManageTags(screen.library, emptyMap(), model::action) { settingsNav.popBackStack() }
                    }
                }
            }
        }
        composable("ManageTags") {
            ManageTags(screen.library, emptyMap(), model::action) { nav.popBackStack() }
        }
        composable(StatisticsDestination.ACHIEVEMENTS.route) { page ->
            ShellPage(StatisticsDestination.ACHIEVEMENTS.title, onAction = { back(page) }) {
                AchievementsPage(screen.analytics.achievements) { action ->
                    nav.currentBackStackEntry == page && model.changePersonal(action)
                }
            }
        }
        for (destination in listOf(StatisticsDestination.DYNAMICS, StatisticsDestination.CALENDAR, StatisticsDestination.RECORDS)) {
            composable(destination.route) { page ->
                ShellPage(destination.title, onAction = { back(page) }) {
                    AnalyticsPage(destination, screen.analytics, onBook = { id ->
                        if (nav.currentBackStackEntry == page) nav.openBook(BookStatistics(id))
                    }, onEdit = { entry ->
                        if (nav.currentBackStackEntry == page) {
                            nav.openReadingRecord(entry.bookId, entry.cycleId, recordId = entry.sample.id)
                        }
                    })
                }
            }
        }
        noteScreens(nav, allBooks = { screen.editions.keys.toList() }) { id ->
            screen.editions[id]?.noteBook(model)
        }
        composable(AddBookPath) { page ->
            LocalEditor(null, screen, model, { back(page) }, { back(page) })
        }
        for ((route, tab) in listOf(BookReadingPath to BookTab.READING, BookStatisticsPath to BookTab.STATISTICS)) {
            composable("$route/{bookId}", arguments = args) { page ->
                val edition = edition(page)
                if (edition == null) UnavailableBook(nav, page) else {
                    val current by nav.currentBackStackEntryAsState()
                    BookScreen(edition.details, tab, { back(page) },
                        { nav.openBook(BookInformation(edition.details.id)) }, cycles = edition.cycles, catalogOnly = true,
                        cycleToday = model::today, notesActive = current == page,
                        onEditNote = { if (nav.currentBackStackEntry == page) nav.openNote(edition.details.id, it) },
                        onDeleteNote = { target ->
                            nav.currentBackStackEntry == page && model.changeNote(edition.source, target, null)
                        },
                        statisticsEntries = screen.analytics.index.byBook[edition.details.id].orEmpty(),
                        onRecord = { cycle ->
                            if (nav.currentBackStackEntry == page) nav.openReadingRecord(edition.details.id, cycle)
                        },
                        onMap = { cycle ->
                            if (nav.currentBackStackEntry == page) nav.openReadingMap(edition.details.id, cycle)
                        },
                        onEditRecord = { cycle, order ->
                            if (nav.currentBackStackEntry == page) nav.openReadingRecord(edition.details.id, cycle, recordId = order)
                        },
                        onDeleteRecord = { cycle, order ->
                            nav.currentBackStackEntry == page && model.deleteRecord(edition, cycle, order)
                        },
                        onCycleAction = { cycle, action ->
                            val applied = nav.currentBackStackEntry == page && model.changeCycle(edition, cycle, action.transition())
                            if (applied && action == ReadingCycleAction.COMPLETE && nav.currentBackStackEntry == page) {
                                nav.navigate("ReadingCompletion/${Uri.encode(edition.details.id.value)}/${Uri.encode(cycle.value)}") {
                                    launchSingleTop = true
                                }
                            }
                            applied
                        },
                        onCycleDates = { cycle, start, end, _ ->
                            nav.currentBackStackEntry == page &&
                                model.changeCycle(edition, cycle, CycleChange.Dates(start.fact(), end.fact()))
                        })
                }
            }
        }
        readingScreens(nav, findCycle = { book, id ->
            screen.editions[book]?.let { edition ->
                edition.cycles.find { it.id == id }?.let { ReadingTarget(edition.details, it) }
            }
        }) { form ->
            val (book, cycle) = form.target
            val source = screen.editions[book.id]?.sourceCycle(cycle.id)
            if (source != null) LocalRecordEditor(form, source, model)
        }
        composable(ReadingCompletionRoute, arguments = args + navArgument("cycleId") { type = NavType.StringType }) { page ->
            val edition = edition(page)
            val cycle = edition?.cycles?.firstOrNull {
                it.id.value == page.arguments?.getString("cycleId") && it.canRevoke
            }
            if (edition == null || cycle == null) UnavailableBook(nav, page)
            else ReadingCompletionScreen(edition.details, cycle, screen.analytics.index.experience.completion(cycle.id)) { back(page) }
        }
        composable("$BookInformationPath/{bookId}", arguments = args) { page ->
            val edition = edition(page)
            if (edition == null) {
                LaunchedEffect(page) {
                    if (nav.currentBackStackEntry == page) nav.popBackStack(RootRoute, inclusive = false)
                }
            } else {
                val id = edition.details.id
                var confirmedEntry by remember(id) { mutableStateOf<LocalEdition?>(null) }
                val busy by model.deletingBook.collectAsStateWithLifecycle()
                val exporting by model.export.state.collectAsStateWithLifecycle()
                BackHandler(enabled = busy) { }
                BookInformationScreen(id, edition.draft, edition.draft.tags.map { it.label }, edition.added,
                    onBack = { if (!busy) back(page) }, onEdit = { if (!busy) nav.openBook(EditBook(id)) },
                    onDelete = { confirmedEntry = edition })
                confirmedEntry?.let { target ->
                    val dismiss = { if (!busy) confirmedEntry = null }
                    JournalSheet(dismiss, showClose = false, fullyExpanded = true) {
                        SettingsHeading("Перед удалением книги")
                        Text("«${target.details.title}» · ${target.details.author}", style = JournalType.card)
                        target.details.deletionSummary(target.cycles).forEach { Text(it) }
                        Text("Книга, её обложка и связанные записи будут удалены без возможности отмены.")
                        Text("Статистика, XP, серия и достижения пересчитаются. Теги и личные награды сохранятся.")
                        ExportAction(model.export, "Создать резервную копию", enabled = !busy)
                        JournalButton("Отмена", dismiss, Modifier.fillMaxWidth(), enabled = !busy)
                        JournalButton("Подтвердить удаление", {
                            if (nav.currentBackStackEntry == page) {
                                confirmedEntry = null
                                model.deleteBook(target, screen.generation)
                            }
                        }, Modifier.fillMaxWidth(), enabled = !busy && exporting == ExportUi.Idle, kind = ButtonKind.DANGER)
                    }
                }
            }
        }
        composable("$EditBookPath/{bookId}", arguments = args) { page ->
            val edition = edition(page)
            if (edition == null) UnavailableBook(nav, page) else {
                LocalEditor(edition, screen, model, { back(page) }, { back(page) })
            }
        }
    }
    val notices = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.awards.collectLatest { message ->
            if (message != null) notices.showSnackbar(message)
        }
    }
    JournalNotices(notices, Modifier.testTag("achievement-notice"))
    var rangeUnavailable by rememberSaveable { mutableStateOf(false) }
    screen.library.rangeOffer?.let { id ->
        val dismiss = { model.action(LibraryAction.DismissRangeOffer) }
        PreviouslyReadSheet(message = "Книга добавлена", onDismiss = dismiss, onRange = {
            val book = screen.editions[id]?.details
            dismiss()
            if (book?.status == ReadingStatus.READING) nav.openReadingRecord(id, book.cycleId, range = true)
            else rangeUnavailable = true
        })
    }
    if (rangeUnavailable) JournalDialog("Страницы не добавлены",
        "Новый диапазон можно записать только в текущем цикле со статусом «Читаю».",
        onDismiss = { rangeUnavailable = false })
}

private fun ReadingCycleAction.transition() = when (this) {
    ReadingCycleAction.START -> CycleTransition.START
    ReadingCycleAction.POSTPONE -> CycleTransition.DEFER
    ReadingCycleAction.CONTINUE -> CycleTransition.RESUME
    ReadingCycleAction.COMPLETE -> CycleTransition.COMPLETE
    ReadingCycleAction.REVOKE -> CycleTransition.REVOKE
    ReadingCycleAction.REREAD -> CycleTransition.REREAD
}

@Composable
private fun ZoneChoice(settings: JournalSettings, select: (ZoneId) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    JournalCard(Modifier.fillMaxWidth()) {
        SettingsHeading("Часовой пояс дневника")
        Text(settings.zone.id, Modifier.testTag("journal-zone"), style = JournalType.card)
        Text(if (settings.zoneLocked) "Закреплён" else "Можно изменить", Modifier.testTag("journal-zone-state"))
        Text(if (settings.zoneLocked) "Пояс закреплён первым фактом с точной датой. Удаление факта его не изменит."
            else "Пояс можно изменить до первой записи чтения, завершения с точной датой или личной награды.",
            style = JournalType.secondary)
        JournalButton("Изменить пояс", { choosing = true }, Modifier.fillMaxWidth(),
            enabled = !settings.zoneLocked, kind = ButtonKind.SECONDARY)
    }
    if (choosing && !settings.zoneLocked) JournalSheet({ choosing = false }, showClose = false, fullyExpanded = true) {
        SettingsHeading("Пояс дневника")
        var query by rememberSaveable { mutableStateOf("") }
        JournalField(query, { query = it }, "Поиск пояса", Modifier.testTag("zone-query"), singleLine = true)
        val zones = remember { ZoneId.getAvailableZoneIds().sorted() }
        val filtered = zones.filter { it.contains(query.trim(), ignoreCase = true) }
        if (filtered.isEmpty()) Text("Часовой пояс не найден")
        var count by rememberSaveable(query) { mutableIntStateOf(16) }
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            filtered.take(count).forEach { zone ->
                JournalChip(zone, zone == settings.zone.id, {
                    choosing = false
                    select(ZoneId.of(zone))
                }, Modifier.fillMaxWidth(), role = Role.RadioButton)
            }
        }
        if (filtered.size > count) JournalButton("Показать ещё", { count += 16 }, kind = ButtonKind.TEXT)
        JournalButton("Отмена", { choosing = false }, kind = ButtonKind.TEXT)
    }
}
