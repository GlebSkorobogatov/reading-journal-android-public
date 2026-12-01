package ru.gleb.readingjournal.ui.book

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun BookScreen(book: BookDetails, start: BookTab, onBack: () -> Unit, onInformation: () -> Unit) {
    val visit = rememberSaveable(stateSaver = BookVisitSaver) { mutableStateOf(BookVisit.start(start)) }
    // Save the settled tab via BookVisit, never a fractional PagerState offset.
    val pager = remember { PagerState(currentPage = visit.value.tab) { BookTab.entries.size } }
    val reading = rememberLazyListState()
    val statistics = rememberLazyListState()
    val notes = rememberLazyListState()
    val lists = remember { listOf(reading, statistics, notes) }
    val scope = rememberCoroutineScope()
    val motion = remember(visit, lists, scope) { BookScrollCoordinator(visit, lists, scope) }
    val allowHide = !systemTouchExplorationEnabled()
    SideEffect { motion.allowHide = allowHide }
    val pageSpring = remember {
        spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    }
    val fling = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(1),
        snapAnimationSpec = pageSpring, snapPositionalThreshold = .5f)
    val pageScroll = rememberBookPageScroll(pager, fling)
    LaunchedEffect(pager, pageScroll) {
        snapshotFlow { pager.settledPage.takeUnless { pageScroll.active || pager.isScrollInProgress } }
            .filterNotNull().collect { motion.arrive(it) }
    }
    var pendingTab by remember { mutableStateOf<Job?>(null) }
    val chrome = motion.visible
    val colors = LocalJournalColors.current
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
        .testTag("book-details-${book.id.value}")) {
        val density = LocalDensity.current
        val wideAndShort = maxWidth >= 500.dp && maxHeight < 540.dp
        val stackProgress = density.fontScale >= 1.5f || maxWidth < 340.dp
        val budget = (maxHeight - Metric.topBar - Metric.touch - 56.dp).coerceAtLeast(96.dp)
        SideEffect {
            motion.collapsePx = with(density) { (budget * .48f).coerceIn(96.dp, 240.dp).toPx() }
            motion.islandPx = with(density) { Metric.islandHideDistance.toPx() }
        }
        val headerScroll = lists[visit.value.tab]
        val reverse = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Horizontal, false)
        Column(Modifier.fillMaxSize().observeBookPointers(motion, motion::pointerChanged).nestedScroll(motion)) {
            Column(Modifier.fillMaxWidth().background(colors.background)
                .scrollable(headerScroll, Orientation.Vertical, reverseDirection = true)
                .scrollable(pager, Orientation.Horizontal, reverseDirection = reverse, flingBehavior = fling)
                .drawWithContent {
                    if (chrome.header > 0f) {
                        val stroke = Metric.border.toPx()
                        drawLine(colors.outline, Offset(0f, size.height - stroke / 2),
                            Offset(size.width, size.height - stroke / 2), stroke, alpha = chrome.header)
                    }
                    drawContent()
                }) {
                BookIslands(chrome.islands, onBack, onInformation)
                BookHeader(book, chrome.header, budget, wideAndShort, stackProgress)
                BookTabs(position = { pager.currentPage + pager.currentPageOffsetFraction },
                    selected = pager.currentPage) { page ->
                    pendingTab?.cancel()
                    pendingTab = scope.launch { pager.animateScrollToPage(page, animationSpec = pageSpring) }
                }
            }
            BookPager(pager, fling, Modifier.fillMaxWidth().weight(1f).testTag("book-pager"), pageScroll) { index ->
                Box(Modifier.fillMaxSize().focusProperties {
                    onEnter = { if (index != pager.currentPage) cancelFocusChange() }
                }.focusGroup()) {
                    BookTabContent(BookTab.entries[index], book, lists[index])
                }
            }
        }
    }
}

@Composable
internal fun BookPager(pager: PagerState, fling: TargetedFlingBehavior, modifier: Modifier = Modifier,
    pageScroll: BookPageScroll = rememberBookPageScroll(pager, fling),
    page: @Composable (Int) -> Unit) {
    HorizontalPager(pager, modifier.observeBookPointers(pageScroll) { pageScroll.pointerDown = it },
        flingBehavior = fling, pageNestedScrollConnection = pageScroll,
        key = { BookTab.entries[it].name }) { page(it) }
}

private fun Modifier.observeBookPointers(owner: Any, onChange: (Boolean) -> Unit) = pointerInput(owner) {
    try {
        awaitPointerEventScope {
            while (true) onChange(awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed })
        }
    } finally {
        onChange(false)
    }
}

@Composable
private fun rememberBookPageScroll(pager: PagerState, fling: TargetedFlingBehavior): BookPageScroll {
    val reverse = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Horizontal, false)
    return remember(pager, fling, reverse) { BookPageScroll(pager, fling, if (reverse) -1f else 1f) }
}

/**
 * The child gets the first chance to consume the drag. Forward its horizontal remainder
 * directly to the pager to avoid dispatching another nested scroll to the same parent.
 */
internal class BookPageScroll(
    private val pager: PagerState,
    private val fling: TargetedFlingBehavior,
    private val direction: Float,
) : NestedScrollConnection {
    var pointerDown = false
    var active by mutableStateOf(false)
        private set

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (abs(available.x) <= abs(available.y)) return Offset.Zero
        // Semantics also use UserInput, but do not finish with a fling. Keep those actions
        // within the child and leave programmatic scroll ownership with the pager.
        if (!pointerDown || source != NestedScrollSource.UserInput || pager.isScrollInProgress) {
            return Offset(available.x, 0f)
        }
        val moved = pager.dispatchRawDelta(available.x * direction)
        if (moved != 0f) active = true
        return Offset(moved * direction, 0f)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (!active) return Velocity.Zero
        try {
            pager.scroll {
                val scroll = this
                with(fling) { scroll.performFling(available.x * direction) }
            }
        } finally {
            active = false
        }
        // The pager has already snapped. Its outer scrollable must not fling the same axis again.
        return Velocity(available.x, 0f)
    }
}

private val demoDate = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru-RU"))

@Composable
private fun BookTabContent(tab: BookTab, book: BookDetails, list: LazyListState) {
    LazyColumn(Modifier.fillMaxSize().testTag("book-content-${tab.name.lowercase()}"), state = list,
        contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        when (tab) {
            BookTab.READING -> {
                if (book.history.isEmpty()) item("empty") { JournalEmpty("Записей чтения пока нет", "Демонстрационная вкладка") }
                else {
                    item("reading-heading") { TabHeading("Демонстрационная история") }
                    items(book.history, key = { it.date.toEpochDay() }) { entry ->
                        BookSample(entry.date.format(demoDate),
                            "Страницы ${entry.range.first}–${entry.range.last} · подтверждено ${entry.pageCount} стр.",
                            Modifier.testTag("book-history-${entry.date}"))
                    }
                }
            }
            BookTab.STATISTICS -> {
                item("statistics-heading") { TabHeading("Демонстрационные показатели") }
                item("reach") { BookSample("Достигнутый рубеж", book.progress.label) }
                item("confirmed") { BookSample("Подтверждённые страницы", "${book.confirmedPages} стр.") }
                item("activity") { BookSample("Дни чтения", book.history.size.toString()) }
                item("entries") { BookSample("Записи чтения", book.history.size.toString()) }
            }
            BookTab.NOTES -> {
                if (book.excerpts.isEmpty()) item("empty") { JournalEmpty("Записей пока нет", "Демонстрационная вкладка") }
                else {
                    item("notes-heading") { TabHeading("Демонстрационные записи") }
                    items(book.excerpts, key = { it.id }) { BookSample(it.kind, it.text) }
                }
            }
        }
    }
}

@Composable
private fun TabHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = JournalType.section)
}

@Composable
private fun BookSample(title: String, description: String, modifier: Modifier = Modifier) {
    JournalCard(modifier.fillMaxWidth()) {
        Text(title, style = JournalType.card)
        Text(description, style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
    }
}

/** Vertical deltas are coordinated with the settled page, including motions from an empty list. */
private class BookScrollCoordinator(
    private val visit: MutableState<BookVisit>,
    private val lists: List<LazyListState>,
    private val scope: CoroutineScope,
) : NestedScrollConnection {
    var collapsePx = 1f
    var islandPx = 1f
    var allowHide by mutableStateOf(true)
    private var verticalGesture = false
    private var fling = false
    private var pointerDown = false
    private var animation: Job? = null
    private var animated by mutableStateOf<BookChrome?>(null)
    private var pausedTarget: BookChrome? = null
    private val atStart: Boolean get() = !lists[visit.value.tab].canScrollBackward
    val visible: BookChrome get() = accessible(animated ?: visit.value.chrome)

    fun pointerChanged(pressed: Boolean) {
        if (pointerDown == pressed) return
        pointerDown = pressed
        if (pressed) {
            val from = visible
            val to = when {
                animated != null -> visit.value.chrome
                verticalGesture || fling -> from.settled(atStart, allowHide)
                else -> return
            }
            verticalGesture = false
            fling = false
            visit.value = visit.value.withChrome(to)
            animate(from, accessible(to))
        } else {
            pausedTarget?.let { animate(visible, accessible(it)) }
        }
    }

    fun arrive(tab: Int) {
        if (visit.value.tab == tab) return
        val previous = visible
        val next = visit.value.goTo(tab)
        visit.value = next
        verticalGesture = false
        fling = false
        animate(previous, accessible(next.chrome))
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!matches(available, source)) return Offset.Zero
        if (source == NestedScrollSource.UserInput) verticalGesture = true
        return move(available.y)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (atStart && consumed.y > 0f && available.y > 0f && matches(available, source)) return move(available.y)
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        fling = !pointerDown && verticalGesture && abs(available.y) >= abs(available.x)
        return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (!pointerDown && verticalGesture) {
            verticalGesture = false
            fling = false
            val previous = visible
            val next = previous.settled(atStart, allowHide)
            visit.value = visit.value.withChrome(next)
            animate(previous, next)
        }
        return Velocity.Zero
    }

    private fun matches(delta: Offset, source: NestedScrollSource) =
        (source == NestedScrollSource.UserInput || fling) && abs(delta.y) > abs(delta.x)

    private fun move(delta: Float): Offset {
        val result = bookPreScroll(visible, delta, collapsePx, islandPx, atStart, allowHide)
        animation?.cancel()
        animated = null
        pausedTarget = null
        visit.value = visit.value.withChrome(result.chrome)
        return Offset(0f, result.consumed)
    }

    private fun accessible(chrome: BookChrome) = if (allowHide) chrome else chrome.copy(islands = 0f)

    private fun animate(from: BookChrome, to: BookChrome) {
        animation?.cancel()
        pausedTarget = null
        if (from == to) {
            animated = null
            return
        }
        animated = from
        if (pointerDown) {
            pausedTarget = to
            return
        }
        val travel = maxOf(abs(from.header - to.header), abs(from.islands - to.islands))
        animation = scope.launch {
            Animatable(0f).animateChrome(1f, settleDurationMillis(0f, travel)) { frame ->
                animated = BookChrome(lerp(from.header, to.header, frame), lerp(from.islands, to.islands, frame))
            }
            animated = null
        }
    }
}
