package ru.gleb.readingjournal.ui.book

import android.view.ViewConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.scrollByOffset
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.overview.formatCount
import ru.gleb.readingjournal.ui.overview.plural

@Composable
internal fun BookScreen(book: BookDetails, start: BookTab, onBack: () -> Unit, onInformation: () -> Unit) {
    val visit = rememberSaveable(stateSaver = BookVisitSaver) { mutableStateOf(BookVisit.start(start)) }
    // Save the settled tab via BookVisit, never a fractional PagerState offset.
    val pager = remember { PagerState(currentPage = visit.value.tab) { BookTab.entries.size } }
    val reading = rememberLazyListState()
    val statistics = rememberLazyListState()
    val notes = rememberLazyListState()
    val lists = remember { listOf(reading, statistics, notes) }
    val readingHeader = rememberSaveable(saver = BookHeaderScroll.Saver) { BookHeaderScroll() }
    val statisticsHeader = rememberSaveable(saver = BookHeaderScroll.Saver) { BookHeaderScroll() }
    val notesHeader = rememberSaveable(saver = BookHeaderScroll.Saver) { BookHeaderScroll() }
    val headers = remember { listOf(readingHeader, statisticsHeader, notesHeader) }
    val scope = rememberCoroutineScope()
    val verticalFling = ScrollableDefaults.flingBehavior()
    val motion = remember(visit, lists, headers, scope, verticalFling) {
        BookScrollCoordinator(visit, lists, headers, scope, verticalFling)
    }
    val allowHide = !systemTouchExplorationEnabled()
    SideEffect { motion.allowHide = allowHide }
    val pageSpring = remember {
        spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    }
    val pageScroll = rememberBookPageScroll(pager, pageSpring)
    val view = LocalView.current
    val wheel = remember(view) {
        val configuration = ViewConfiguration.get(view.context)
        Offset(configuration.scaledHorizontalScrollFactor, configuration.scaledVerticalScrollFactor)
    }
    LaunchedEffect(pager, pageScroll) {
        snapshotFlow { pager.settledPage.takeUnless { pageScroll.active || pager.isScrollInProgress } }
            .filterNotNull().collect { motion.arrive(it) }
    }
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
        val overflow = motion.headerScroll
        val overflowActions = if (overflow.maximum > 0) {
            Modifier.semantics {
                isTraversalGroup = true
                verticalScrollAxisRange = ScrollAxisRange({ overflow.position }, { overflow.maximum.toFloat() })
                scrollBy { _, y -> motion.semanticScroll { overflow.state.animateScrollBy(y) } }
                scrollByOffset { delta -> Offset(0f, motion.semanticScrollBy(overflow.state, delta.y)) }
            }
        } else Modifier
        Column(Modifier.fillMaxSize().bookSwipe(pageScroll, motion).bookScrollDevices(pageScroll, motion, wheel)) {
            Column(Modifier.fillMaxWidth().background(colors.background)
                .onSizeChanged { pageScroll.headerHeight = it.height }
                .drawWithContent {
                    if (chrome.header > 0f) {
                        val stroke = Metric.border.toPx()
                        drawLine(colors.outline, Offset(0f, size.height - stroke / 2),
                            Offset(size.width, size.height - stroke / 2), stroke, alpha = chrome.header)
                    }
                    drawContent()
                }) {
                BookIslands(chrome.islands, onBack, onInformation)
                BookHeader(book, chrome.header, budget, wideAndShort, stackProgress,
                    modifier = overflowActions, overflow = overflow)
                BookTabs(position = { pager.currentPage + pager.currentPageOffsetFraction },
                    selected = pager.currentPage, onSelect = { pageScroll.select(it) })
            }
            BookPager(pager, Modifier.fillMaxWidth().weight(1f).testTag("book-pager"), pageScroll) { index ->
                Box(Modifier.fillMaxSize().focusProperties {
                    onEnter = { if (index != pager.currentPage) cancelFocusChange() }
                }.focusGroup()) {
                    BookTabContent(BookTab.entries[index], book, lists[index], motion)
                }
            }
        }
    }
}

@Composable
internal fun BookPager(pager: PagerState, modifier: Modifier = Modifier,
    pageScroll: BookPageScroll,
    page: @Composable (Int) -> Unit) {
    HorizontalPager(pager, modifier.semantics {
        pageLeft { pageScroll.pageBy(-1) }
        pageRight { pageScroll.pageBy(1) }
        scrollBy { x, _ -> x != 0f && pageScroll.pageBy(if (x > 0) 1 else -1) }
        scrollToIndex { pageScroll.select(it) }
    }, userScrollEnabled = false, pageNestedScrollConnection = pageScroll,
        key = { BookTab.entries[it].name }) { page(it) }
}

private val demoDate = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru-RU"))

@Composable
private fun BookTabContent(tab: BookTab, book: BookDetails, list: LazyListState, motion: BookScrollCoordinator) {
    LazyColumn(Modifier.fillMaxSize().testTag("book-content-${tab.name.lowercase()}").semantics {
        // The book owns pointer drags. Keep the lazy container's non-touch scroll actions.
        scrollToIndex { index ->
            require(index in 0 until list.layoutInfo.totalItemsCount)
            motion.semanticScroll { list.scrollToItem(index) }
        }
        scrollBy { _, y -> motion.semanticScroll { list.animateScrollBy(y) } }
        scrollByOffset { delta -> Offset(0f, motion.semanticScrollBy(list, delta.y)) }
    }, state = list, userScrollEnabled = false,
        contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        when (tab) {
            BookTab.READING -> {
                if (book.history.isEmpty()) item("empty") { JournalEmpty("Записей чтения пока нет", "Демонстрационная вкладка") }
                else {
                    item("reading-heading") { TabHeading("Демонстрационная история") }
                    if (book.confirmed.value == null) item("history-explanation") {
                        Text(book.confirmed.explanation.orEmpty(), style = JournalType.secondary)
                    }
                    items(book.history, key = { it.date.toEpochDay() }) { entry ->
                        BookHistoryCard(entry, showContribution = book.confirmed.value != null)
                    }
                }
            }
            BookTab.STATISTICS -> {
                item("statistics-heading") { TabHeading("Демонстрационные показатели") }
                item("reach") { BookSample("Достигнутый рубеж", book.progress.label) }
                item("confirmed") {
                    val count = book.confirmed.value
                    val value = when {
                        count == null -> "—"
                        book.confirmed.explanation != null -> "Не менее ${formatCount(count)} стр."
                        else -> "${formatCount(count)} стр."
                    }
                    BookSample("Подтверждённые страницы", listOfNotNull(value, book.confirmed.explanation).joinToString("\n"))
                }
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
internal fun BookHistoryCard(entry: BookReadingSample, showContribution: Boolean = true) {
    val colors = LocalJournalColors.current
    val count = "+${formatCount(entry.pageCount)}"
    val pages = "Страницы ${entry.range.first}–${entry.range.last}"
    val countStyle = JournalType.card.copy(fontWeight = JournalType.number.fontWeight)
    val measure = rememberTextMeasurer()
    JournalCard(Modifier.fillMaxWidth().testTag("book-history-${entry.date}")) {
        Text(entry.date.format(demoDate), style = JournalType.card)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val countWidth = with(LocalDensity.current) { measure.measure(count, style = countStyle).size.width.toDp() }
            val rangeLabel: @Composable (Modifier) -> Unit = {
                Text(pages, it, style = JournalType.secondary, color = colors.textSecondary)
            }
            val confirmation: @Composable (Modifier) -> Unit = {
                Text(count, it.testTag("book-history-confirmed").clearAndSetSemantics {
                    val unit = plural(entry.pageCount, "страница", "страницы", "страниц")
                    contentDescription = "Подтверждено ${formatCount(entry.pageCount)} $unit"
                }, style = countStyle, color = colors.accent)
            }
            if (!showContribution) {
                rangeLabel(Modifier)
            } else if (countWidth <= maxWidth * .45f) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                    rangeLabel(Modifier.weight(1f))
                    confirmation(Modifier)
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    rangeLabel(Modifier)
                    confirmation(Modifier.align(Alignment.End))
                }
            }
        }
    }
}

@Composable
private fun BookSample(title: String, description: String, modifier: Modifier = Modifier) {
    JournalCard(modifier.fillMaxWidth()) {
        Text(title, style = JournalType.card)
        Text(description, style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
    }
}

/** Vertical deltas belong to the page selected for the contact, including from an empty list. */
internal class BookScrollCoordinator(
    private val visit: MutableState<BookVisit>,
    private val lists: List<LazyListState>,
    private val headers: List<BookHeaderScroll>,
    private val scope: CoroutineScope,
    private val flingBehavior: FlingBehavior,
) {
    var collapsePx = 1f
    var islandPx = 1f
    var allowHide by mutableStateOf(true)
    private var inertia: Job? = null
    private var semanticMotion: Job? = null
    private var pointerDown = false
    private var animation: Job? = null
    private var animated by mutableStateOf<BookChrome?>(null)
    private var pausedTarget: BookChrome? = null
    private var restoringTabChrome = false
    private val atStart: Boolean get() = !lists[visit.value.tab].canScrollBackward
    val visible: BookChrome get() = accessible(animated ?: visit.value.chrome)
    val headerScroll: BookHeaderScroll get() = headers[visit.value.tab]

    fun pointerChanged(pressed: Boolean) {
        if (pointerDown == pressed) return
        pointerDown = pressed
        if (pressed) {
            semanticMotion?.cancel()
            val from = visible
            val to = when {
                animated != null -> visit.value.chrome
                inertia?.isActive == true -> from.settled(atStart, allowHide)
                else -> return
            }
            inertia?.cancel()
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
        inertia?.cancel()
        semanticMotion?.cancel()
        restoringTabChrome = true
        animate(previous, accessible(next.chrome))
    }

    fun beginDragOn(tab: Int) {
        if (visit.value.tab == tab && !restoringTabChrome) return
        // A tab's saved chrome is the starting position for a drag on that tab.
        // A paused interpolation can still be displaying the outgoing tab's chrome.
        visit.value = visit.value.goTo(tab)
        stopChromeAnimation()
    }

    fun semanticScroll(action: suspend () -> Unit): Boolean = launchSemanticScroll(action) != null

    suspend fun semanticScrollBy(state: ScrollableState, delta: Float): Float {
        val scroll = launchSemanticScroll { state.animateScrollBy(delta) } ?: return 0f
        return try {
            scroll.await()
        } catch (cancelled: CancellationException) {
            if (!currentCoroutineContext().isActive) throw cancelled
            0f
        } finally {
            if (!scroll.isCompleted) scroll.cancel()
        }
    }

    private fun <T> launchSemanticScroll(action: suspend () -> T): Deferred<T>? {
        if (pointerDown) return null
        semanticMotion?.cancel()
        if (inertia?.isActive == true) {
            inertia?.cancel()
            settle()
        }
        return scope.async(start = CoroutineStart.UNDISPATCHED) { action() }.also { semanticMotion = it }
    }

    fun drag(delta: Float): Float {
        if (delta == 0f) return 0f
        val beforeChrome = if (delta < 0f) scrollExpandedHeader(delta) else 0f
        val chromeDelta = delta - beforeChrome
        if (chromeDelta == 0f) return beforeChrome
        val beforeList = moveChrome(chromeDelta)
        val listDelta = chromeDelta - beforeList
        val byList = -lists[visit.value.tab].dispatchRawDelta(-listDelta)
        val remaining = listDelta - byList
        val afterList = if (remaining > 0f && atStart) moveChrome(remaining) else 0f
        val afterChrome = if (remaining > afterList && atStart) scrollExpandedHeader(remaining - afterList) else 0f
        return beforeChrome + beforeList + byList + afterList + afterChrome
    }

    private fun scrollExpandedHeader(delta: Float): Float {
        if (visible.header != 0f) return 0f
        val scroll = headerScroll
        if (scroll.maximum == 0) return 0f
        return -scroll.state.dispatchRawDelta(-delta)
    }

    fun scrollFromDevice(delta: Float): Boolean {
        if (pointerDown || delta == 0f) return false
        semanticMotion?.cancel()
        inertia?.cancel()
        return drag(delta) != 0f
    }

    fun endDrag(velocity: Float) {
        inertia?.cancel()
        inertia = scope.launch {
            val scroll = object : ScrollScope {
                override fun scrollBy(pixels: Float) = -drag(-pixels)
            }
            with(flingBehavior) { scroll.performFling(-velocity) }
            settle()
        }
    }

    private fun settle() {
        val previous = visible
        val next = previous.settled(atStart, allowHide)
        visit.value = visit.value.withChrome(next)
        animate(previous, next)
    }

    private fun moveChrome(delta: Float): Float {
        val result = bookPreScroll(visible, delta, collapsePx, islandPx, atStart, allowHide)
        stopChromeAnimation()
        visit.value = visit.value.withChrome(result.chrome)
        return result.consumed
    }

    private fun stopChromeAnimation() {
        animation?.cancel()
        animated = null
        pausedTarget = null
        restoringTabChrome = false
    }

    private fun accessible(chrome: BookChrome) = if (allowHide) chrome else chrome.copy(islands = 0f)

    private fun animate(from: BookChrome, to: BookChrome) {
        animation?.cancel()
        pausedTarget = null
        if (from == to) {
            animated = null
            restoringTabChrome = false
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
            restoringTabChrome = false
        }
    }
}
