package ru.gleb.readingjournal.ui.book

import android.view.ViewConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.semantics.Role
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
import java.time.LocalDate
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
import ru.gleb.readingjournal.ui.analytics.EntryUi
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.HistoricalDate
import ru.gleb.readingjournal.ui.notes.*
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.formatCount
import ru.gleb.readingjournal.ui.overview.plural

@Composable
internal fun BookScreen(
    book: BookDetails,
    start: BookTab,
    onBack: () -> Unit,
    onInformation: () -> Unit,
    cycles: List<BookReadingCycle> = listOf(book.readingCycle()),
    onRecord: ((CycleId) -> Unit)? = null,
    onMap: ((CycleId) -> Unit)? = null,
    onEditRecord: ((CycleId, Long) -> Unit)? = null,
    onDeleteRecord: suspend (CycleId, Long) -> Boolean = { _, _ -> false },
    onCycleAction: suspend (CycleId, ReadingCycleAction) -> Boolean = { _, _ -> false },
    onCycleDates: suspend (CycleId, HistoricalDate, HistoricalDate, LocalDate) -> Boolean = { _, _, _, _ -> false },
    notesActive: Boolean = true,
    onEditNote: ((NoteTarget) -> Unit)? = null,
    onDeleteNote: suspend (NoteTarget) -> Boolean = { false },
    catalogOnly: Boolean = false,
    cycleToday: () -> LocalDate = LocalDate::now,
    statisticsEntries: List<EntryUi>? = null,
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val cycle = cycles.firstOrNull { it.id.value == selectedId } ?: cycles.firstOrNull()
    val shownBook = if (cycle == null || cycle.id == book.cycleId && cycle.status == book.status) book else book.copy(
        cycleId = cycle.id, cycleNumber = cycle.number,
        status = cycle.status, progress = cycle.progress, history = cycle.history, confirmed = cycle.confirmed,
    )
    var choosingCycle by rememberSaveable { mutableStateOf(false) }
    var statisticsCycleId by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingStatisticsCycle by rememberSaveable { mutableStateOf(false) }
    val statisticsData = remember(book.id, book.title, cycles, statisticsCycleId, statisticsEntries) {
        BookStatisticsUi(book.id, book.title, cycles, statisticsCycleId?.let(::CycleId), statisticsEntries)
    }
    var recordId by rememberSaveable(cycle?.id?.value) { mutableStateOf<Long?>(null) }
    var editingDates by rememberSaveable { mutableStateOf(false) }
    var pendingAction by rememberSaveable { mutableStateOf<ReadingCycleAction?>(null) }
    val currentCycle = cycle != null && cycle.id == book.cycleId && cycle.status == book.status
    val actions = ReadingCycleAction.entries.filter { action ->
        cycle != null && action.requiredStatus == cycle.status && when (action) {
            ReadingCycleAction.REVOKE -> catalogOnly && cycle.canRevoke && book.status == ReadingStatus.COMPLETE
            ReadingCycleAction.START -> catalogOnly && currentCycle
            else -> currentCycle
        }
    }
    val visit = rememberSaveable(stateSaver = BookVisitSaver) { mutableStateOf(BookVisit.start(start)) }
    // Save the settled tab via BookVisit, never a fractional PagerState offset.
    val pager = remember { PagerState(currentPage = visit.value.tab) { BookTab.entries.size } }
    val reading = rememberLazyListState()
    val statistics = rememberLazyListState()
    val notes = rememberLazyListState()
    val notesFeed = rememberNotesFeedState()
    val noteRows = remember(book.id, book.title, book.author, book.excerpts, cycles) {
        noteRows(book.id, book.title, book.author, book.excerpts, cycles)
    }
    val visibleNotes = notesFeed.visible(noteRows)
    RestoreNotesPosition(notesFeed, notes, visibleNotes, notesActive && visit.value.tab == BookTab.NOTES.ordinal)
    val editNote: (NoteTarget) -> Unit = { target ->
        if (onEditNote != null) {
            notesFeed.rememberReturn(notes)
            onEditNote(target)
        }
    }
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
    val headerBook = if (visit.value.tab == BookTab.STATISTICS.ordinal) {
        statisticsData.progressCycle?.let { book.copy(status = it.status, progress = it.statisticsProgress) } ?: book
    } else shownBook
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
                BookHeader(headerBook, chrome.header, budget, wideAndShort, stackProgress,
                    modifier = overflowActions, overflow = overflow)
                BookTabs(position = { pager.currentPage + pager.currentPageOffsetFraction },
                    selected = pager.currentPage, onSelect = { pageScroll.select(it) })
            }
            BookPager(pager, Modifier.fillMaxWidth().weight(1f).testTag("book-pager"), pageScroll) { index ->
                Box(Modifier.fillMaxSize().focusProperties {
                    onEnter = { if (index != pager.currentPage) cancelFocusChange() }
                }.focusGroup()) {
                    val controls: (@Composable () -> Unit)? = if (cycle != null && (catalogOnly || onRecord != null)) {
                        {
                            BookReadingControls(cycle, actions,
                                showCycles = if (cycles.size > 1) ({ choosingCycle = true }) else null,
                                onRecord = onRecord?.takeIf { currentCycle && cycle.status == ReadingStatus.READING }
                                    ?.let { open -> { open(cycle.id) } }, onAction = { pendingAction = it },
                                onDates = { editingDates = true },
                                onMap = onMap?.let { open -> { open(cycle.id) } })
                        }
                    } else null
                    Column(Modifier.fillMaxSize()) {
                        val tab = BookTab.entries[index]
                        if (tab == BookTab.NOTES && onEditNote != null) NoteCreationButtons(cycle, editNote)
                        BookTabContent(tab, shownBook, lists[index], motion, controls, catalogOnly,
                            statistics = {
                                bookStatistics(statisticsData, onAll = { statisticsCycleId = null },
                                    onOne = { choosingStatisticsCycle = true })
                            },
                            notes = {
                                notesFeedItems(visibleNotes, notesFeed, notes, onEdit = { editNote(it.target) }) {
                                    if (cycle != null) {
                                        if (cycles.size > 1) JournalButton("Отзыв · ${cycle.label}", { choosingCycle = true },
                                            Modifier.testTag("notes-cycle-picker"), kind = ButtonKind.TEXT)
                                        else Text("Отзыв · ${cycle.label}", style = JournalType.secondary)
                                    } else Text("Для отзыва нужен цикл чтения.", style = JournalType.secondary)
                                }
                            },
                            onRecordDetails = if (onEditRecord == null) null else { id -> recordId = id })
                    }
                }
            }
        }
    }
    ConfirmNoteDeletion(noteRows, notesFeed) { onDeleteNote(it.target) }
    if (choosingStatisticsCycle) {
        val selected = statisticsData.selected ?: cycles.firstOrNull()
        if (selected != null) BookCyclePicker(cycles, selected, onSelect = { next ->
            statisticsCycleId = next.id.value
            choosingStatisticsCycle = false
        }, onDismiss = { choosingStatisticsCycle = false })
    }
    if (cycle != null) {
        if (choosingCycle) BookCyclePicker(cycles, cycle, onSelect = { next ->
            choosingCycle = false
            if (next.id != cycle.id) {
                selectedId = next.id.value.takeUnless { next.id == book.cycleId }
                reading.requestScrollToItem(0)
            }
        }, onDismiss = { choosingCycle = false })
        pendingAction?.let { action ->
            ConfirmCycleAction(action, book, onDismiss = { pendingAction = null },
                onConfirm = {
                    val applied = onCycleAction(cycle.id, action)
                    if (applied && action == ReadingCycleAction.REREAD) selectedId = null
                    applied
                })
        }
        if (onEditRecord != null) cycle.history.find { it.id == recordId }?.let { entry ->
            ReadingRecordDetails(entry, book.unknownContribution, onClose = { recordId = null }, onEdit = {
                recordId = null
                onEditRecord(cycle.id, entry.id)
            }, onDelete = {
                val deleted = onDeleteRecord(cycle.id, entry.id)
                if (deleted) recordId = null
                deleted
            })
        }
        if (editingDates) BookCycleDateEditor(cycle, onDismiss = { editingDates = false }, today = cycleToday,
            onSave = { begin, end, today -> onCycleDates(cycle.id, begin, end, today) })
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

private val historyDate = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru-RU"))

@Composable
private fun BookTabContent(tab: BookTab, book: BookDetails, list: LazyListState, motion: BookScrollCoordinator,
    controls: (@Composable () -> Unit)?, catalogOnly: Boolean, statistics: LazyListScope.() -> Unit,
    notes: LazyListScope.() -> Unit, onRecordDetails: ((Long) -> Unit)?) {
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
                if (controls != null) item("cycle-controls") { controls() }
                if (catalogOnly) item("confirmed") {
                    Text(book.confirmed.value?.let { "Подтверждено страниц · ${formatCount(it)}" }
                        ?: "Сведения о страницах неизвестны", style = JournalType.body)
                }
                if (book.history.isEmpty()) item("empty") {
                    when {
                        book.confirmed.value == null -> Text(book.confirmed.explanation.orEmpty(), style = JournalType.secondary)
                        else -> Text("Записей чтения пока нет", style = JournalType.secondary)
                    }
                } else {
                    item("reading-heading") { TabHeading(book.historyTitle) }
                    if (book.confirmed.value == null) item("history-explanation") {
                        Text(book.confirmed.explanation.orEmpty(), style = JournalType.secondary)
                    }
                    val history = book.history.sortedByDescending { it.date }
                    items(history.size, key = { index -> "${book.cycleId.value}-entry-${history[index].id}" }) { index ->
                        val entry = history[index]
                        BookHistoryCard(entry, showContribution = book.confirmed.value != null,
                            onDetails = onRecordDetails?.let { open -> { open(entry.id) } })
                    }
                }
            }
            BookTab.STATISTICS -> statistics()
            BookTab.NOTES -> notes()
        }
    }
}

@Composable
private fun TabHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = JournalType.section)
}

@Composable
internal fun BookHistoryCard(
    entry: BookReadingSample,
    showContribution: Boolean = true,
    onDetails: (() -> Unit)? = null,
) {
    val colors = LocalJournalColors.current
    val pages = "Страницы ${entry.range.recordLabel()}"
    val action = if (onDetails == null) Modifier
        else Modifier.clickable(onClickLabel = "Детали записи", role = Role.Button, onClick = onDetails)
    JournalCard(Modifier.fillMaxWidth().testTag("book-history-${entry.date}").then(action)) {
        Text(entry.date.format(historyDate), style = JournalType.card)
        val contribution = entry.pageCount
        if (!showContribution || contribution == null) {
            Text(pages, style = JournalType.secondary, color = colors.textSecondary)
            return@JournalCard
        }
        val count = "+${formatCount(contribution)}"
        val countStyle = JournalType.card.copy(fontWeight = JournalType.number.fontWeight)
        val measure = rememberTextMeasurer()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val countWidth = with(LocalDensity.current) { measure.measure(count, style = countStyle).size.width.toDp() }
            val rangeLabel: @Composable (Modifier) -> Unit = {
                Text(pages, it, style = JournalType.secondary, color = colors.textSecondary)
            }
            val confirmation: @Composable (Modifier) -> Unit = {
                Text(count, it.testTag("book-history-confirmed").clearAndSetSemantics {
                    val unit = plural(contribution, "страница", "страницы", "страниц")
                    contentDescription = "Подтверждено ${formatCount(contribution)} $unit"
                }, style = countStyle, color = colors.accent)
            }
            if (countWidth <= maxWidth * .45f) {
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
