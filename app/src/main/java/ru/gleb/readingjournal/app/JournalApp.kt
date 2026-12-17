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
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import android.net.Uri
import androidx.navigation.compose.*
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
internal const val RootRoute = "Root"
internal const val SettingsRoute = "Настройки"
private const val SettingsUnderlayRoute = "SettingsUnderlay"
internal const val ReadingCompletionRoute = "ReadingCompletion/{bookId}/{cycleId}"

internal sealed interface BookDestination { val bookId: BookId }
internal data class BookReading(override val bookId: BookId) : BookDestination
internal data class BookStatistics(override val bookId: BookId) : BookDestination
internal data class EditBook(override val bookId: BookId) : BookDestination
internal data class BookInformation(override val bookId: BookId) : BookDestination

internal const val BookReadingPath = "Book"
internal const val BookStatisticsPath = "BookStatistics"
internal const val BookInformationPath = "BookInformation"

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

@Composable
internal fun UnavailableBook(nav: NavHostController, page: NavBackStackEntry) {
    LaunchedEffect(page) { if (nav.currentBackStackEntry == page) nav.popBackStack() }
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
    readingState: CurrentlyReadingUi,
    statistics: StatisticsUi,
    onStepPeriod: (Direction) -> Unit,
    onPin: (BookId, Direction?) -> Unit,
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
                        readingState, readingScroll,
                        onOpenBook = { bookId -> nav.openBook(BookReading(bookId)) },
                        onRecord = { bookId, cycleId -> nav.openReadingRecord(bookId, cycleId) },
                        onTogglePin = { onPin(it, null) },
                        onMovePin = { bookId, direction -> onPin(bookId, direction) },
                    )
                    RootTab.STATISTICS -> StatisticsOverview(
                        statistics, statisticsScroll,
                        onStepPeriod = onStepPeriod,
                        onOpen = { nav.navigate(it.route) { launchSingleTop = true } },
                    )
                    RootTab.LIBRARY -> LibraryScreen(
                        library.value, libraryScroll, onLibraryAction,
                        onOpenBook = { id -> nav.openBook(BookReading(id)) },
                        onSearchNotes = { nav.navigate(LibraryNotesRoute) { launchSingleTop = true } },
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
internal fun ShellPage(title: String, onAction: () -> Unit, onTab: ((String) -> Unit)? = null,
    selection: Float? = null, settledTab: String? = null, content: @Composable () -> Unit) {
    JournalChrome(title, actionLabel = if (onTab != null) "Настройки" else "Назад", onAction = onAction,
        tabs = if (onTab != null) tabTitles else null, selectedTab = title, onTab = { onTab?.invoke(it) },
        autoHide = !systemTouchExplorationEnabled(), selection = selection, settledTab = settledTab,
        content = content)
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

@Composable
internal fun JournalBars() {
    val dark = LocalJournalDark.current
    val activity = LocalActivity.current as? androidx.activity.ComponentActivity
    SideEffect {
        activity?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
    }
}


@Composable
internal fun JournalRoots(
    nav: NavHostController,
    reading: CurrentlyReadingUi,
    statistics: StatisticsUi,
    onStepPeriod: (Direction) -> Unit,
    onPin: (BookId, Direction?) -> Unit,
    library: State<LibraryState>,
    onLibraryAction: (LibraryAction) -> Unit,
    shell: ShellViewModel,
    settings: @Composable (NavHostController) -> Unit,
) {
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
            RootPager(nav, reading, statistics, onStepPeriod, onPin, library, onLibraryAction, shell, active = !settingsOpen,
                onOpenSettings = { settingsNav.navigate(SettingsRoute) { launchSingleTop = true } })
        }
        settings(settingsNav)
    }
}

@Composable
internal fun SettingsHost(nav: NavHostController, destinations: NavGraphBuilder.() -> Unit) {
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
        destinations()
    }
}

@Composable
internal fun JournalNotices(notices: SnackbarHostState, modifier: Modifier = Modifier) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Space.lg)
        .padding(bottom = Metric.navigation + Space.lg), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(notices) { notice ->
            val colors = LocalJournalColors.current
            Text(notice.visuals.message, modifier.background(colors.textPrimary, JournalShape.control)
                .padding(Space.md), style = JournalType.secondary, color = colors.background)
        }
    }
}
