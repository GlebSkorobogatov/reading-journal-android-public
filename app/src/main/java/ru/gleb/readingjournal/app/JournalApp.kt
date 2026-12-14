package ru.gleb.readingjournal.app

import androidx.compose.foundation.background
import ru.gleb.readingjournal.ui.forms.*
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.activity.SystemBarStyle
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import android.net.Uri
import androidx.navigation.compose.*
import ru.gleb.readingjournal.BuildConfig
import ru.gleb.readingjournal.demo.ComponentCatalog
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoUi
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.ui.book.*
import ru.gleb.readingjournal.ui.overview.*
import ru.gleb.readingjournal.ui.library.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import ru.gleb.readingjournal.ui.designsystem.*

private enum class RootTab(val route: String, val title: String) {
    READING("CurrentlyReading", "Читаю сейчас"),
    STATISTICS("StatisticsOverview", "Статистика"),
    LIBRARY("Library", "Библиотека")
}

private val tabTitles = RootTab.entries.map { it.title }
private const val RootRoute = "Root"
private const val SettingsRoute = "Настройки"
private const val SettingsUnderlayRoute = "SettingsUnderlay"
private const val RecordRoute = "RecordReading/{bookId}/{cycleId}"

@Composable
fun JournalApp(model: ShellViewModel = viewModel(), demo: ReadingDemoViewModel = viewModel(),
    nav: NavHostController = rememberNavController()) {
    val state = model.state.collectAsStateWithLifecycle()
    val overview = demo.state.collectAsStateWithLifecycle()
    val libraryModel: LibraryViewModel = viewModel()
    val library = libraryModel.state.collectAsStateWithLifecycle()
    JournalTheme(state.value.theme) {
        val dark = LocalJournalDark.current
        val activity = LocalActivity.current as? androidx.activity.ComponentActivity
        SideEffect {
            activity?.enableEdgeToEdge(
                statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                navigationBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
        }
        JournalShell(state, model::selectTheme, overview, demo::onAction, library, libraryModel::onAction, model, nav) { edition ->
            libraryModel.applyEdition(edition)
            demo.showEditions(libraryModel.state.value.editions)
        }
    }
}
@Composable
private fun JournalShell(
    state: State<ShellState>,
    onTheme: (ThemeMode) -> Unit,
    overview: State<ReadingDemoUi>,
    onDemoAction: (DemoAction) -> Unit,
    library: State<LibraryState>,
    onLibraryAction: (LibraryAction) -> Unit,
    shell: ShellViewModel,
    nav: NavHostController,
    onApply: (DemoEdition) -> Unit,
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
                val settingsNav = rememberNavController()
                val settingsEntry by settingsNav.currentBackStackEntryAsState()
                val settingsRoute = settingsEntry?.destination?.route
                val settingsOpen = settingsRoute != null && settingsRoute != SettingsUnderlayRoute
                val focusManager = LocalFocusManager.current
                LaunchedEffect(settingsOpen) { if (settingsOpen) focusManager.clearFocus(force = true) }

                // Keep the already laid out pager under Settings. Rebuilding it during pop
                // can consume the slide's frames. The opaque sheet moves over it in either direction.
                Box(Modifier.fillMaxSize()) {
                    val underlay = if (settingsOpen) Modifier.clearAndSetSemantics {
                        hideFromAccessibility()
                    } else Modifier
                    Box(Modifier.fillMaxSize().then(underlay).focusProperties {
                        onEnter = { if (settingsOpen) cancelFocusChange() }
                    }.focusGroup()) {
                        RootPager(nav, overview, onDemoAction, library, onLibraryAction, shell, active = !settingsOpen,
                            onOpenSettings = { settingsNav.navigate(SettingsRoute) { launchSingleTop = true } })
                    }
                    SettingsNavigation(settingsNav, state, onTheme, overview, onDemoAction, library, onLibraryAction)
                }
            }
            StatisticsDestination.entries.forEach { destination -> composable(destination.route) {
                ShellPage(destination.title, onAction = { nav.popBackStack() }) {
                    val context = when (destination) {
                        StatisticsDestination.DYNAMICS, StatisticsDestination.RECORDS ->
                            "Период обзора: ${overview.value.statistics.period.label}"
                        else -> null
                    }
                    FuturePage("Экран в разработке", context)
                }
            } }
            fun find(id: BookId) = findEdition(id, library.value, overview.value.reading.books)
            bookDestinations(nav, ::find)
            formDestinations(nav, ::find, nextId = {
                BookId("demo-${library.value.editions.values.count { it.createdHere } + 1}")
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
            composable("PreviousPages/{bookId}", arguments = listOf(navArgument("bookId") { type = NavType.StringType })) { page ->
                val edition = page.arguments?.getString("bookId")?.let(::BookId)?.let(::find)
                if (edition == null) UnavailableBook(nav, page)
                else ShellPage("Указать страницы", onAction = { nav.popBackStack() }) {
                    FuturePage("Диапазон чтения · UI-08", edition.draft.title)
                }
            }
            composable("ManageTags") {
                ShellPage("Управление тегами", onAction = { nav.popBackStack() }) {
                    FuturePage("Управление тегами · UI-06")
                }
            }
            composable(RecordRoute, arguments = listOf(
                navArgument("bookId") { type = NavType.StringType },
                navArgument("cycleId") { type = NavType.StringType }
            )) { page ->
                val bookId = BookId(requireNotNull(page.arguments?.getString("bookId")))
                val cycleId = CycleId(requireNotNull(page.arguments?.getString("cycleId")))
                val book = overview.value.reading.books.firstOrNull { it.id == bookId && it.cycleId == cycleId }
                ShellPage("Записать чтение", onAction = { nav.popBackStack() }) {
                    Box(Modifier.fillMaxSize().testTag("record-destination-${bookId.value}-${cycleId.value}")) {
                        FuturePage(book?.title ?: "Цикл недоступен", book?.author)
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Space.lg)
            .padding(bottom = Metric.navigation + Space.lg), contentAlignment = Alignment.BottomCenter) {
            SnackbarHost(notices) { notice ->
                val colors = LocalJournalColors.current
                Text(notice.visuals.message, Modifier.background(colors.textPrimary, JournalShape.control)
                    .padding(Space.md), style = JournalType.secondary, color = colors.background)
            }
        }
        library.value.rangeOffer?.let { id ->
            val dismiss = { onLibraryAction(LibraryAction.DismissRangeOffer) }
            PreviouslyReadSheet(onRange = {
                dismiss()
                nav.navigate("PreviousPages/${Uri.encode(id.value)}") { launchSingleTop = true }
            }, onDismiss = dismiss)
        }
    }
}

internal sealed interface BookDestination { val bookId: BookId }
internal data class BookReading(override val bookId: BookId) : BookDestination
internal data class BookStatistics(override val bookId: BookId) : BookDestination
internal data class EditBook(override val bookId: BookId) : BookDestination
internal data class BookInformation(override val bookId: BookId) : BookDestination

private const val BookReadingPath = "Book"
private const val BookStatisticsPath = "BookStatistics"
private const val BookInformationPath = "BookInformation"

internal fun NavHostController.openBook(destination: BookDestination) {
    val route = when (destination) {
        is BookReading -> BookReadingPath
        is BookStatistics -> BookStatisticsPath
        is BookInformation -> BookInformationPath
        is EditBook -> EditBookPath
    }
    val id = destination.bookId.value
    val current = currentBackStackEntry
    // A repeat tap on the same book is harmless. A different book, including a missing ID,
    // needs its own entry so that it cannot overwrite the visit the user came from.
    if (id.isBlank() || (current?.destination?.route == "$route/{bookId}" &&
            current.arguments?.getString("bookId") == id)) return
    navigate("$route/${Uri.encode(id)}")
}

private fun NavGraphBuilder.bookDestinations(nav: NavHostController, findBook: (BookId) -> DemoEdition?) {
    val arguments = listOf(navArgument("bookId") { type = NavType.StringType })
    for ((route, tab) in listOf(BookReadingPath to BookTab.READING, BookStatisticsPath to BookTab.STATISTICS)) {
        composable("$route/{bookId}", arguments = arguments) { page ->
            val id = page.arguments?.getString("bookId")?.let(::BookId)
            val book = id?.let(findBook)?.details
            if (book != null) {
                BookScreen(book, tab, onBack = { nav.popBackStack() },
                    onInformation = { nav.openBook(BookInformation(book.id)) })
            } else {
                UnavailableBook(nav, page)
            }
        }
    }
    composable("$BookInformationPath/{bookId}", arguments = arguments) { page ->
        val book = page.arguments?.getString("bookId")?.let(::BookId)?.let(findBook)
        if (book != null) {
            BookInformationScreen(book.id, book.draft, book.tags, book.added,
                onBack = { nav.popBackStack() }, onEdit = { nav.openBook(EditBook(book.id)) })
        } else {
            UnavailableBook(nav, page)
        }
    }
}

@Composable
internal fun UnavailableBook(nav: NavHostController, page: NavBackStackEntry) {
    LaunchedEffect(page) { if (nav.currentBackStackEntry == page) nav.popBackStack() }
}

@Composable
private fun SettingsNavigation(
    nav: androidx.navigation.NavHostController,
    state: State<ShellState>,
    onTheme: (ThemeMode) -> Unit,
    overview: State<ReadingDemoUi>,
    onDemoAction: (DemoAction) -> Unit,
    library: State<LibraryState>,
    onLibraryAction: (LibraryAction) -> Unit,
) {
    NavHost(nav, SettingsUnderlayRoute, Modifier.fillMaxSize().clipToBounds(),
        enterTransition = {
            if (targetState.destination.route == SettingsRoute) slideInHorizontally(tween(Motion.transition)) { it }
            else fadeIn(tween(Motion.transition))
        },
        exitTransition = {
            if (targetState.destination.route == SettingsRoute) ExitTransition.None else fadeOut(tween(Motion.transition))
        },
        popEnterTransition = {
            if (isSettingsReturn()) EnterTransition.None else fadeIn(tween(Motion.transition))
        },
        popExitTransition = {
            if (isSettingsReturn()) slideOutHorizontally(tween(Motion.transition)) { it }
            else fadeOut(tween(Motion.transition))
        },
        predictivePopEnterTransition = { _ ->
            if (isSettingsReturn()) EnterTransition.None else fadeIn(tween(Motion.transition))
        },
        predictivePopExitTransition = { edge ->
            if (isSettingsReturn()) slideOutHorizontally(tween(Motion.transition, easing = LinearEasing)) {
                if (edge == BackEventCompat.EDGE_LEFT) it else -it
            } else fadeOut(tween(Motion.transition))
        },
    ) {
        composable(SettingsUnderlayRoute) { Box(Modifier.fillMaxSize()) }
        composable(SettingsRoute) {
            ShellPage(SettingsRoute, onAction = { nav.popBackStack() }) {
                val chrome = LocalChromeObstruction.current
                Column(Modifier.chromeScroll().fillMaxSize().testTag("settings-content").verticalScroll(rememberScrollState())
                    .padding(start = Space.lg, end = Space.lg, bottom = chrome.bottom + Space.lg,
                        top = chrome.top + Space.lg),
                    verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Text("Демонстрационные настройки UI-01. Выбор темы не сохраняется после завершения процесса.")
                    Text("Тема", Modifier.semantics { heading() }, style = JournalType.section)
                    ThemeMode.entries.forEach { mode ->
                        JournalChip(mode.label, state.value.theme == mode, { onTheme(mode) }, Modifier.fillMaxWidth())
                    }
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
                                { onLibraryAction(LibraryAction.Scenario(scenario)) }, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isSettingsReturn() =
    initialState.destination.route == SettingsRoute && targetState.destination.route == SettingsUnderlayRoute

/**
 * One chrome and one pager. The selected page is kept in
 * [ShellViewModel.rootPage], not in the pager's own saver: that saver also stores the fractional
 * offset, and a second configuration change can persist the pair before it has settled, so the
 * next layout snaps onto the neighbouring page. The pager is created on the saved page with no
 * offset, and a later gesture moves it from there. A tab or Back stores its page before the
 * animation, so a finger that is still settling cannot put the previous page back.
 * Scroll positions live beside the pager, so leaving a page or opening a child does not drop them.
 * Horizontal drags wait for touch slop even during a fling. Scrollable children receive input first.
 */
@Composable
private fun RootPager(
    nav: androidx.navigation.NavHostController,
    overview: State<ReadingDemoUi>,
    onDemoAction: (DemoAction) -> Unit,
    library: State<LibraryState>,
    onLibraryAction: (LibraryAction) -> Unit,
    shell: ShellViewModel,
    active: Boolean,
    onOpenSettings: () -> Unit,
) {
    val pageCount = RootTab.entries.size
    val pager = remember {
        RootPagerState(shell.rootPage.coerceIn(0, pageCount - 1)) { pageCount }
    }
    val scope = rememberCoroutineScope()
    val readingScroll = rememberLazyListState()
    val statisticsScroll = rememberScrollState()
    val libraryScroll = rememberLazyGridState()
    val reset = library.value.scrollReset
    var handledLibraryReset by remember { mutableIntStateOf(reset) }
    LaunchedEffect(reset) {
        if (reset != handledLibraryReset) {
            libraryScroll.requestScrollToItem(0)
            handledLibraryReset = reset
        }
    }
    // No bounce, and the release keeps the finger's velocity. A fixed-duration tween ignored it,
    // so a short flick and a long drag finished in the same 350 ms and felt stuck.
    val pageSpring = remember {
        spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    }
    val fling = PagerDefaults.flingBehavior(
        state = pager,
        pagerSnapDistance = PagerSnapDistance.atMost(1),
        snapAnimationSpec = pageSpring,
        snapPositionalThreshold = 0.5f,
    )
    // Foundation's native snap fling uses its own duration scale. Keep its target and skip
    // the spring when Android disables animations.
    val immediateFling = PagerDefaults.flingBehavior(
        state = pager,
        pagerSnapDistance = PagerSnapDistance.atMost(1),
        snapAnimationSpec = snap(),
        snapPositionalThreshold = 0.5f,
    )
    // A tab or Back chooses the page immediately. A gesture that started earlier cannot
    // replace that choice, including when a second pointer selected a tab during the drag.
    var choiceEpoch by remember { mutableIntStateOf(0) }
    var dragEpoch by remember { mutableIntStateOf(0) }
    fun choosePage(page: Int) {
        choiceEpoch++
        shell.rootPage = page
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            pager.animateScrollToPage(page, animationSpec = pageSpring)
        }
    }
    // Pager's default page connection can intercept a child's nested deltas during a fractional
    // offset. Root drags own horizontal input; vertical lists keep their own scroll and fling.
    val pageScroll = remember { object : NestedScrollConnection {} }
    val awayFromStart by remember { derivedStateOf { pager.currentPage != 0 || pager.settledPage != 0 } }
    val index by remember { derivedStateOf { pager.currentPage.coerceIn(0, RootTab.entries.lastIndex) } }
    val settled by remember { derivedStateOf { pager.settledPage.coerceIn(0, RootTab.entries.lastIndex) } }
    val position by remember { derivedStateOf { pager.currentPage + pager.currentPageOffsetFraction } }
    BackHandler(active && awayFromStart) { choosePage(0) }
    ShellPage(
        title = RootTab.entries[index].title,
        onAction = onOpenSettings,
        onTab = { label ->
            val target = RootTab.entries.indexOfFirst { it.title == label }
            if (target >= 0) choosePage(target)
        },
        selection = position,
        settledTab = RootTab.entries[settled].title,
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().testTag("root-pager").rootPagerDrag(
                pager = pager,
                enabled = active,
                onSelect = ::choosePage,
                onDragStarted = { dragEpoch = choiceEpoch },
                onDragStopped = { velocity ->
                    val epoch = dragEpoch
                    if (epoch != choiceEpoch) {
                        pager.animateScrollToPage(shell.rootPage, animationSpec = pageSpring)
                    } else {
                        val behavior = if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) {
                            immediateFling
                        } else {
                            fling
                        }
                        pager.settleRootDrag(behavior, velocity)
                        shell.rootPage = rootPageCommittedByGesture(
                            epoch, choiceEpoch, pager.settledPage, shell.rootPage,
                        )
                    }
                },
            ),
            beyondViewportPageCount = 1,
            userScrollEnabled = false,
            pageNestedScrollConnection = pageScroll,
            key = { RootTab.entries[it].route },
        ) { page ->
            // Android can restore default input focus while this pager still has neighbours
            // composed outside the viewport. Focusing one would scroll it into view and replace
            // the selected tab, even though SavedStateHandle restored the correct page.
            Box(Modifier.fillMaxSize().keepRootScrollOnVisiblePage(pager, page).focusProperties {
                onEnter = { if (page != pager.currentPage) cancelFocusChange() }
            }.focusGroup()) {
                when (RootTab.entries[page]) {
                    RootTab.READING -> CurrentlyReading(
                        overview.value.reading, readingScroll,
                        onOpenBook = { bookId -> nav.openBook(BookReading(bookId)) },
                        onRecord = { bookId, cycleId ->
                            nav.navigate(recordPath(bookId, cycleId)) { launchSingleTop = true }
                        },
                        onTogglePin = { onDemoAction(DemoAction.TogglePin(it)) },
                        onMovePin = { bookId, direction -> onDemoAction(DemoAction.MovePin(bookId, direction)) },
                    )
                    RootTab.STATISTICS -> StatisticsOverview(
                        overview.value.statistics, statisticsScroll,
                        onStepPeriod = { onDemoAction(DemoAction.StepPeriod(it)) },
                        onOpen = { nav.navigate(it.route) { launchSingleTop = true } },
                    )
                    RootTab.LIBRARY -> LibraryScreen(
                        library.value, libraryScroll, onLibraryAction,
                        onOpenBook = { id -> nav.openBook(BookReading(id)) },
                        onAdd = { nav.navigate(AddBookPath) { launchSingleTop = true } },
                        onManageTags = { nav.navigate("ManageTags") { launchSingleTop = true } },
                    )
                }
            }
        }
    }
}

/** Destination-owned chrome keeps outgoing Settings full-size throughout a pop. */
@Composable
private fun ShellPage(title: String, onAction: () -> Unit, onTab: ((String) -> Unit)? = null,
    selection: Float? = null, settledTab: String? = null, content: @Composable () -> Unit) {
    JournalChrome(title, actionLabel = if (onTab != null) "Настройки" else "Назад", onAction = onAction,
        tabs = if (onTab != null) tabTitles else null, selectedTab = title, onTab = { onTab?.invoke(it) },
        autoHide = !systemTouchExplorationEnabled(), selection = selection, settledTab = settledTab,
        content = content)
}


private fun recordPath(bookId: BookId, cycleId: CycleId) =
    "RecordReading/${Uri.encode(bookId.value)}/${Uri.encode(cycleId.value)}"

@Composable
private fun FuturePage(title: String, context: String? = null) {
    val chrome = LocalChromeObstruction.current
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = chrome.top, bottom = chrome.bottom)
        .testTag("placeholder-viewport")) {
        val viewportHeight = maxHeight
        Column(Modifier.chromeScroll().fillMaxWidth().verticalScroll(rememberScrollState())
            .heightIn(min = viewportHeight).padding(Space.lg),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            val explanation = listOfNotNull(
                context, "Демонстрационная заглушка. Полноценный экран ещё не реализован."
            ).joinToString("\n\n")
            JournalEmpty(title, explanation,
                Modifier.fillMaxWidth().testTag("placeholder-content"), centered = true)
        }
    }
}

/**
 * A pager that is not saved by itself. [ShellViewModel.rootPage] is the selected page, and this
 * state is created there with a zero offset so a configuration change cannot snap to a neighbour.
 * [pageCount] is snapshot state, the same contract as the foundation pager: a plain getter would
 * not be observed when the layout measures.
 */
private class RootPagerState(
    initialPage: Int,
    pageCount: () -> Int,
) : PagerState(initialPage, 0f) {
    private val pageCountState = mutableStateOf(pageCount)
    override val pageCount: Int get() = pageCountState.value.invoke()
}

/**
 * The page a released finger may store. A tab or Back that happened while the finger was settling
 * already stored its own page, and that choice wins. Otherwise the page the pager settled on is
 * the new one.
 */
internal fun rootPageCommittedByGesture(
    epochAtDragStart: Int,
    epochNow: Int,
    settledPage: Int,
    chosenPage: Int,
): Int = if (epochAtDragStart == epochNow) settledPage else chosenPage
