package ru.gleb.readingjournal

import android.content.Context
import android.graphics.Rect as AndroidRect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import ru.gleb.readingjournal.app.MainActivity
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.book.recordDateInput
import ru.gleb.readingjournal.ui.forms.dateLabel
import java.time.Clock
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class LocalAnalyticsFlowTest {
    private val rule = createAndroidComposeRule<MainActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val mode = context.getSharedPreferences("integration", Context.MODE_PRIVATE)

    private val test = org.junit.rules.TestName()
    @get:Rule val isolated: RuleChain = RuleChain.outerRule(test).around(object : ExternalResource() {
        override fun before() {
            check(!context.getDatabasePath("journal.db").exists() && !context.filesDir.resolve("covers").exists())
            check(!mode.contains("local"))
            seedBeforeLaunch()
        }
        override fun after() {
            context.deleteDatabase("journal.db")
            check(!mode.contains("local"))
        }
    }).around(rule)

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun click(tag: String) {
        val target = node(tag).performScrollTo()
        if (tag.startsWith("overview-") &&
            target.fetchSemanticsNode().boundsInRoot.bottom > node("chrome-tabs").fetchSemanticsNode().boundsInRoot.top
        ) {
            // On a compact screen show-on-screen can leave the link underneath the floating navigation.
            node("statistics-feed").performTouchInput { swipeUp() }
        }
        target.assertIsDisplayed().performClick()
    }
    private fun await(matcher: SemanticsMatcher) = rule.waitUntil(15_000) {
        rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun overview() {
        await(hasTestTag("local-library"))
        rule.onNodeWithContentDescription("Статистика").performClick()
        node("xp-card").assertExists()
        node("overview-ReadingRecords").assertExists()
    }
    private fun metric(key: String, expected: String) =
        rule.onNodeWithTag("overview-$key-value", useUnmergedTree = true).assertTextEquals(expected)

    @Test fun emptyLibraryHasNoDemoFiguresOrExamples() {
        overview()
        for (key in listOf("pages", "cycles", "streak")) metric(key, "0")
        click("overview-ReadingDynamics")
        node("chart-empty").assertTextEquals("Нет записей чтения за этот период")
        node("reading-chart").assertDoesNotExist()
        node("comparison-atlas").assertDoesNotExist()
        back()
        click("overview-ReadingRecords")
        repeat(4) { node("record-$it").assertExists() }
        node("record-4").assertDoesNotExist()
        rule.onAllNodesWithText("За всё время · —").assertCountEquals(4)
        node("records-coverage").assertTextContains("Рекордов пока нет.", substring = true)
        back()
        click("overview-ActivityCalendar")
        node("year-previous").assertIsNotEnabled()
        node("year-next").assertIsNotEnabled()
        node("heatmap-scroll").performScrollToIndex(0)
        val year = node("year-interval").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        click("heat-$year-01-01")
        node("details-pages").assertTextContains("0 стр.", substring = true)
        rule.onNodeWithText("Нет записей чтения за этот период").assertExists()
    }

    @Test fun personalGrantFromLauncherNeedsConfirmationSurvivesBackAndCanBeRevokedAfterDeletion() {
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        fun press(label: String) = rule.onNodeWithText(label).performScrollTo().performClick()
        fun set(tag: String, value: String) = node(tag).performScrollTo().performTextReplacement(value)
        fun total(amount: Int) = await(hasTestTag("achievement-total") and hasText("$amount XP"))
        val card = "achievement-mine-1"
        overview()
        click("xp-card")
        total(250)
        click("personal-create")
        set("personal-title", "Вслух")
        set("personal-condition", "Прочитать рассказ")
        for (invalid in listOf("-1", "601", "0.5")) {
            set("personal-points", invalid)
            node("personal-save").assertIsNotEnabled()
        }
        set("personal-points", "0")
        node("personal-save").assertIsEnabled()
        set("personal-points", "600")
        node("personal-save").assertIsEnabled()
        set("personal-points", "150")
        click("icon-LEAF")
        click("accent-GREEN")
        click("personal-save")
        await(hasTestTag(card) and hasText("Не получено"))
        click(card)
        click("personal-receive")
        press("Назад")
        press("Закрыть панель")
        total(250)
        node("achievement-notice").assertDoesNotExist()
        click(card)
        click("personal-receive")
        press("Подтвердить")
        total(400)
        await(hasTestTag("achievement-notice") and hasText("Награда получена · +150 XP"))
        rule.activityRule.scenario.recreate()
        total(400)
        node("achievement-notice").assertDoesNotExist()
        click(card)
        node("personal-receive").assertDoesNotExist()
        click("personal-edit")
        node("icon-LEAF").assertIsSelected()
        node("accent-GREEN").assertIsSelected()
        set("personal-title", "Читаем вместе")
        set("personal-points", "200")
        click("personal-save")
        await(hasTestTag(card) and hasText("Моё · 200 XP"))
        node(card).assertTextContains("Получено · ${today.dateLabel()} · +150 XP")
        total(400)
        click(card)
        click("personal-revoke")
        press("Отменить награду")
        total(250)
        click(card)
        click("personal-receive")
        press("Подтвердить")
        total(450)
        click(card)
        click("personal-delete")
        rule.onNodeWithText("Уже полученные XP сохранятся", substring = true).assertExists()
        press("Удалить карточку")
        rule.waitUntil(15_000) { rule.onAllNodesWithTag(card).fetchSemanticsNodes().isEmpty() }
        total(450)
        // Bring the whole level card into view so its actions clear the floating title after scrolling up.
        node("achievement-level").performScrollTo()
        click("achievement-sources")
        node("source-PAGES").assertTextContains("7 дней · 0 XP")
        node("source-FINISH").assertTextContains("7 дней · 100 XP")
        node("source-STAGES").assertTextContains("7 дней · 25 XP")
        node("source-PERSONAL").assertTextContains("7 дней · 200 XP")
        pressBack()
        back()
        node("xp-card").assertTextContains("450 XP").assertTextContains("Уровень 3 · Искатель")
        click("period-NEXT")
        await(hasTestTag("selected-period") and hasText("30 дней"))
        click("xp-card")
        total(450)
        node("achievement-notice").assertDoesNotExist()
        click("achievement-sources")
        node("source-PAGES").assertTextContains("30 дней · 100 XP")
        node("source-STAGES").assertTextContains("30 дней · 50 XP")
        node("source-PERSONAL").assertTextContains("30 дней · 200 XP")
        pressBack()
        click("achievement-history")
        rule.onNodeWithText("Моё · карточка удалена").assertTextContains("${today.dateLabel()} · +200 XP")
        click("revoke-mine-1")
        press("Отменить награду")
        total(250)
        click("achievement-history")
        rule.onNodeWithText("Моё · карточка удалена").assertDoesNotExist()
        rule.onNodeWithText("Путь читателя · I").assertExists()
        pressBack()
        back()
        node("selected-period").assertTextEquals("30 дней")
        node("xp-card").assertTextContains("250 XP").assertTextContains("Уровень 2 · Искатель")
        node("achievement-notice").assertDoesNotExist()
    }

    @Test fun coldCatalogHasOneGlobalLevelAndDatedSourcesAcrossPeriodChanges() {
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        val prior = today.minusDays(15)
        overview()
        node("achievement-notice").assertDoesNotExist()
        metric("cycles", "0")
        metric("pages", "0")
        fun levels() {
            node("xp-card").assertTextContains("Уровень 9 · Ученик").assertTextContains("3 300 XP")
                .assertTextContains("300 / 600 XP")
            click("xp-card")
            node("achievement-total").assertTextEquals("3 300 XP")
            node("achievement-ranks").assertTextContains("Уровень 9 · Ученик")
            node("achievement-notice").assertDoesNotExist()
        }
        levels()
        click("achievement-sources")
        node("source-PAGES").assertTextContains("7 дней · 0 XP").assertTextContains("Всё время · 3 000 XP")
        node("source-FINISH").assertTextContains("7 дней · 100 XP")
        node("source-STAGES").assertTextContains("7 дней · 25 XP").assertTextContains("Всё время · 200 XP")
        node("source-PERSONAL").assertTextContains("7 дней · 0 XP").assertTextContains("Всё время · 0 XP")
        pressBack()
        click("achievement-completed_cycles")
        node("stage-completed_cycles-I").assertTextContains("Получено · ${today.dateLabel()}")
        pressBack()
        click("achievement-reading_pages")
        for (tier in listOf("I", "II", "III")) {
            node("stage-reading_pages-$tier").assertTextContains("Получено · ${prior.dateLabel()}")
        }
        node("stage-reading_pages-IV").assertTextContains("Не получено")
        rule.activityRule.scenario.recreate()
        await(hasTestTag("stage-reading_pages-III"))
        node("achievement-notice").assertDoesNotExist()
        pressBack()
        back()
        node("selected-period").assertTextEquals("7 дней")
        click("period-NEXT")
        await(hasTestTag("selected-period") and hasText("30 дней"))
        levels()
        click("achievement-sources")
        node("source-PAGES").assertTextContains("30 дней · 3 000 XP")
        node("source-STAGES").assertTextContains("30 дней · 200 XP")
        pressBack()
        click("achievement-history")
        rule.onNodeWithText("Завершение · Лунная тропа · Цикл 1").assertExists()
        rule.onNodeWithText("Путь читателя · I").assertExists()
        rule.onNodeWithText("Страница за страницей · III").assertExists()
        node("achievement-notice").assertDoesNotExist()
    }

    @Test fun actualPeriodsAndCalendarEditUseOneRoomSnapshotThroughMainActivity() {
        // Keep the test clock far from midnight while the launcher uses the actual system clock.
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        val book = Book(UUID(0, 21), "Тихий берег", "Первый автор", 500)
        val cycle = ReadingCycle(UUID(0, 22), book.id, 1, CycleStatus.READING)

        overview()
        node("selected-period").assertTextEquals("7 дней")
        metric("pages", "21")
        metric("cycles", "0")
        metric("streak", "2")
        click("period-PREVIOUS")
        await(hasTestTag("selected-period") and hasText("Сегодня"))
        metric("pages", "11")
        metric("streak", "2")
        click("overview-ReadingDynamics")
        node("analytics-period").assertTextEquals("Период обзора: Сегодня")
        click("group-WEEK")
        click("group-MONTH")
        click("chart-bar-0")
        node("details-pages").assertTextContains("11 стр.", substring = true)
        rule.onNodeWithText("Первый автор").assertExists()
        rule.onNodeWithText("Второй автор").assertExists()
        pressBack()
        back()
        click("overview-ActivityCalendar")
        click("year-previous")
        node("heatmap-scroll").performScrollToIndex(22)
        node("heat-${today.year - 1}-06-10").assertContentDescriptionContains("50 стр., уровень 4", substring = true)
        click("year-next")
        rule.activityRule.scenario.recreate()
        await(hasTestTag("heat-$today"))
        node("heat-$today").assertContentDescriptionContains("11 стр., уровень 2", substring = true)
        click("heat-$today")
        click("edit-${book.id}-${cycle.id}-1")
        node("reading-record-date").assertTextContains(today.recordDateInput())
        node("reading-record-first").performScrollTo().performTextReplacement("14")
        tapSaveWithOpenKeyboard("record-destination-${book.id}-${cycle.id}")
        await(hasTestTag("details-pages") and hasText("8 стр.", substring = true))
        node("details-pages").assertTextEquals("Новые подтверждённые страницы · 8 стр.")
        node("details-heading").assertTextEquals(today.dateLabel())
        pressBack()
        if (today.dayOfYear == 1) click("year-previous")
        click("heat-${today.minusDays(1)}")
        node("details-pages").assertTextContains("13 стр.", substring = true)
        rule.onNodeWithText("Страницы 1–15").assertExists()
        rule.onNodeWithText("Учтены страницы 1–13").assertExists()
        pressBack()
        back()
        node("selected-period").assertTextEquals("Сегодня")
        metric("pages", "8")
        metric("streak", "2")
        for (label in listOf("7 дней", "30 дней", "90 дней", "Год", "Всё время")) {
            click("period-NEXT")
            await(hasTestTag("selected-period") and hasText(label))
            metric("streak", "2")
            metric("cycles", when (label) {
                "Год" -> "1"
                "Всё время" -> "2"
                else -> "0"
            })
        }
        metric("pages", "71")
        node("period-NEXT").assertIsNotEnabled()
        val db = JournalDatabase.open(context, "journal.db") { zone }
        try {
            val records = runBlocking { db.journal().records(cycle.id) }
            val savedRanges = records.associate { row ->
                val input = row.input
                row.savedOrder to (input.readingDate to (input.rangeStart..input.rangeEnd))
            }
            val expectedRanges = mapOf(
                1L to (today to (14..20)),
                2L to (today.minusDays(1) to (1..15)),
            )
            assertEquals(expectedRanges, savedRanges)
        } finally {
            db.close()
        }
    }

    private fun tapSaveWithOpenKeyboard(formTag: String) {
        val activity = rule.activity
        val form = node(formTag)
        val save = node("save-reading-record")
        val ime = WindowInsetsCompat.Type.ime()

        fun readViewport(): EditorViewport? {
            val formNode = form.fetchSemanticsNode()
            val saveNode = save.fetchSemanticsNode()
            return rule.runOnUiThread {
                val decor = activity.window.decorView
                val insets = ViewCompat.getRootWindowInsets(decor)
                val imeBottom = insets?.getInsets(ime)?.bottom ?: 0
                if (insets?.isVisible(ime) != true || imeBottom <= 0 ||
                    !decor.hasWindowFocus() || decor.isLayoutRequested) return@runOnUiThread null
                val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame)
                val aboveIme = minOf(frame.bottom, activity.windowManager.currentWindowMetrics.bounds.bottom - imeBottom)
                val visibleFrame = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), aboveIme.toFloat())
                val viewport = formNode.clippedScreenBounds().intersect(visibleFrame)
                val button = Rect(saveNode.positionOnScreen, saveNode.size.toSize())
                val visibleButton = saveNode.clippedScreenBounds().intersect(viewport)
                val clickable = SemanticsProperties.Disabled !in saveNode.config && SemanticsActions.OnClick in saveNode.config
                EditorViewport(imeBottom, viewport, button, visibleButton, clickable)
            }
        }

        fun awaitSettledViewport(): EditorViewport {
            var last: EditorViewport? = null
            var stableSince = SystemClock.uptimeMillis()
            rule.waitUntil("Focused form viewport stable with the IME visible", 15_000) {
                val current = readViewport()
                val now = SystemClock.uptimeMillis()
                if (current != last) {
                    last = current
                    stableSince = now
                }
                current != null && !current.viewport.isEmpty && now - stableSince >= 350
            }
            return checkNotNull(last)
        }

        var state = awaitSettledViewport()
        var swipes = 0
        while (!state.buttonVisible && swipes < 6) {
            val area = state.viewport
            val x = area.center.x.roundToInt()
            val startY = (area.top + area.height * .85f).roundToInt()
            val endY = (area.top + area.height * .2f).roundToInt()
            assertTrue("Both swipe points must be inside the visible form",
                area.contains(Offset(x.toFloat(), startY.toFloat())) && area.contains(Offset(x.toFloat(), endY.toFloat())))
            touchscreen("swipe $x $startY $x $endY 400")
            swipes++
            state = awaitSettledViewport()
        }

        assertEquals("Save geometry and IME must stay stable immediately before the tap", state, readViewport())
        assertTrue("Save must be fully visible with the IME open after $swipes swipe(s): $state", state.buttonVisible)
        val x = state.button.center.x.roundToInt()
        val y = state.button.center.y.roundToInt()
        assertTrue("Rounded tap position must be inside the visible button",
            state.visibleButton.contains(Offset(x.toFloat(), y.toFloat())))
        touchscreen("tap $x $y")
    }

    private fun touchscreen(gesture: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val output = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input touchscreen $gesture"),
        ).bufferedReader().use { it.readText().trim() }
        assertEquals("Android touchscreen input: $gesture", "", output)
    }

    private fun SemanticsNode.clippedScreenBounds(): Rect =
        boundsInWindow.translate(positionOnScreen - positionInWindow)

    private data class EditorViewport(
        val imeBottom: Int,
        val viewport: Rect,
        val button: Rect,
        val visibleButton: Rect,
        val clickable: Boolean,
    ) {
        val buttonVisible: Boolean get() = clickable && !button.isEmpty && visibleButton == button
    }

    @Test fun recordsComparisonAndBookCyclesUseTheLocalCatalogAndRestoreScroll() {
        val main = Book(UUID(0, 50), "Вымышленный архив", "Первый автор", 200)
        val other = main.copy(id = UUID(0, 60), author = "Второй автор")
        val cycle = ReadingCycle(UUID(0, 51), main.id, 2, CycleStatus.READING)
        val zero = UUID(0, 70)

        overview()
        click("overview-ReadingRecords")
        repeat(4) { node("record-$it").assertExists() }
        node("record-4").assertDoesNotExist()
        rule.onNodeWithText("Книга с наибольшим количеством прочитанных страниц").assertExists()
        rule.onNodeWithText("За всё время · Вымышленный архив · Первый автор · 20 стр.").assertExists()
        rule.onNodeWithText("7 дней · 2 дня").assertExists()
        node("records-coverage").assertTextContains("0 из 1", substring = true)
        back()
        click("overview-ReadingDynamics")
        click("group-WEEK")
        val first = node("comparison-${main.id}")
        val second = node("comparison-${other.id}")
        first.assertTextContains("Первый автор · 20 стр.")
        second.assertTextContains("Второй автор · 20 стр.")
        assertTrue(first.fetchSemanticsNode().positionInRoot.y < second.fetchSemanticsNode().positionInRoot.y)
        val page = node("page-ReadingDynamics")
        fun offset() = page.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        page.performTouchInput { swipeUp(startY = height * .8f, endY = height * .55f, durationMillis = 400) }
        assertTrue(offset() > 0)
        val target = node("comparison-$zero").performScrollTo().assertIsDisplayed()
        val before = offset()
        assertTrue(before > 0)
        target.performClick()
        node("details-pages").assertTextContains("0 стр.", substring = true)
        rule.onNodeWithText("60 из 200 стр. — 30%").assertExists()
        click("statistics-$zero")
        node("book-details-$zero").assertIsDisplayed()
        node("book-tab-statistics").assertIsSelected()
        val stats = node("book-content-statistics")
        fun pages(expected: String) {
            // The summary is the second lazy item and can start below a compact viewport.
            stats.performScrollToIndex(1)
            node("book-statistics-pages").performScrollTo().assertIsDisplayed()
                .assertTextEquals("Подтверждённые страницы · $expected")
        }
        fun scope(tag: String) {
            stats.performScrollToIndex(0)
            click(tag)
        }
        pages("0 стр.")
        back()
        node("comparison-$zero").assertIsDisplayed()
        assertEquals(before, offset(), 1f)
        node("group-WEEK").assertIsSelected()
        click("comparison-${main.id}")
        node("details-pages").assertTextContains("20 стр.", substring = true)
        rule.onNodeWithText("Учтены страницы 1–10").assertExists()
        click("statistics-${main.id}")
        pages("Не менее 20 стр.")
        scope("book-statistics-one")
        click("select-cycle-1")
        pages("— · нет сведений")
        scope("book-statistics-one")
        click("select-cycle-2")
        pages("20 стр.")
        scope("book-statistics-all")
        pages("Не менее 20 стр.")
        back()
        back()
        node("selected-period").assertTextEquals("7 дней")
    }
    // Pre-existing synthetic facts must be in Room before the launcher reads its first snapshot.
    private fun seedBeforeLaunch() {
        when (test.methodName) {
            "recordsComparisonAndBookCyclesUseTheLocalCatalogAndRestoreScroll" -> seedComparison()
            "actualPeriodsAndCalendarEditUseOneRoomSnapshotThroughMainActivity" -> seedCalendar()
            "coldCatalogHasOneGlobalLevelAndDatedSourcesAcrossPeriodChanges" -> seedLevels()
            "personalGrantFromLauncherNeedsConfirmationSurvivesBackAndCanBeRevokedAfterDeletion" -> seedPersonalGrant()
        }
    }

    private fun seedComparison() {
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        val main = Book(UUID(0, 50), "Вымышленный архив", "Первый автор", 200)
        val other = main.copy(id = UUID(0, 60), author = "Второй автор")
        val cycle = ReadingCycle(UUID(0, 51), main.id, 2, CycleStatus.READING)
        val rival = cycle.copy(id = UUID(0, 61), bookId = other.id, ordinal = 1)
        val zero = UUID(0, 70)
        val db = JournalDatabase.open(context, "journal.db") { zone }
        try {
            val journal = RoomJournal(db, Clock.systemUTC())
            runBlocking {
                journal.insertBook(main, ReadingCycle(UUID(0, 52), main.id, 1, CycleStatus.COMPLETE,
                    historical = true, endedOn = DateValue.YearOnly(Year.of(today.year - 1)), rating = 7))
                journal.insertCycle(cycle)
                journal.insertBook(other, rival)
                journal.applyPages(PageCommand(UUID(0, 53), main.id, cycle.id, PageChange.Range(11..20, today)))
                journal.applyPages(PageCommand(UUID(0, 54), main.id, cycle.id,
                    PageChange.Range(1..15, today.minusDays(1))))
                journal.applyPages(PageCommand(UUID(0, 63), other.id, rival.id, PageChange.Range(1..20, today)))
                journal.insertBook(Book(zero, "Нулевая книга", "Третий автор", 200),
                    cycle.copy(id = UUID(0, 71), bookId = zero, ordinal = 1, initialAnchor = 60, reachedMax = 60))
                repeat(12) { index ->
                    val filler = UUID(0, index + 100L)
                    journal.insertBook(Book(filler, "Книга ${index + 1}", "Тестовый автор", 200),
                        cycle.copy(id = UUID(1, index.toLong()), bookId = filler, ordinal = 1))
                }
            }
        } finally { db.close() }
    }

    private fun seedCalendar() {
        // Keep the test clock far from midnight while the launcher uses the actual system clock.
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        val book = Book(UUID(0, 21), "Тихий берег", "Первый автор", 500)
        val cycle = ReadingCycle(UUID(0, 22), book.id, 1, CycleStatus.READING)
        val db = JournalDatabase.open(context, "journal.db") { zone }
        try {
            val journal = RoomJournal(db, Clock.systemUTC())
            runBlocking {
                journal.insertBook(book, cycle)
                journal.applyPages(PageCommand(UUID(0, 31), book.id, cycle.id, PageChange.Range(11..20, today)))
                journal.applyPages(PageCommand(UUID(0, 32), book.id, cycle.id, PageChange.Range(1..15, today.minusDays(1))))
                val other = book.copy(id = UUID(0, 23), author = "Второй автор")
                journal.insertBook(other, cycle.copy(id = UUID(0, 24), bookId = other.id))
                journal.applyPages(PageCommand(UUID(0, 33), other.id, UUID(0, 24), PageChange.Range(1..1, today)))
                journal.applyPages(PageCommand(UUID(0, 34), other.id, UUID(0, 24),
                    PageChange.Range(2..51, LocalDate.of(today.year - 1, 6, 10))))
                val archive = book.copy(id = UUID(0, 41), title = "Архив")
                journal.insertBook(archive, ReadingCycle(UUID(0, 42), archive.id, 1, CycleStatus.COMPLETE,
                    historical = true, endedOn = DateValue.YearOnly(Year.from(today))))
                journal.insertCycle(ReadingCycle(UUID(0, 43), archive.id, 2, CycleStatus.COMPLETE, historical = true))
            }
        } finally { db.close() }
    }

    private fun seedLevels() {
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        val prior = today.minusDays(15)
        val book = Book(UUID(0, 81), "Лунная тропа", "Синтетика", 3000)
        val cycle = ReadingCycle(UUID(0, 82), book.id, 1, CycleStatus.READING)
        val db = JournalDatabase.open(context, "journal.db") { zone }
        try {
            val journal = RoomJournal(db, Clock.systemUTC())
            runBlocking {
                journal.insertBook(book, cycle)
                journal.applyPages(PageCommand(UUID(0, 83), book.id, cycle.id, PageChange.Range(1..3000, prior)))
                journal.change(CycleCommand(UUID(0, 84), book.id, cycle.id, 1, CycleTransition.COMPLETE))
                journal.change(CycleCommand(UUID(0, 85), book.id, cycle.id, 2,
                    CycleChange.Dates(DateValue.Unknown, DateValue.Day(prior))))
            }
        } finally { db.close() }
    }

    private fun seedPersonalGrant() {
        val zone = listOf("Asia/Yekaterinburg", "America/New_York", "UTC").map(ZoneId::of)
            .first { ZonedDateTime.now(it).hour in 2..21 }
        val today = LocalDate.now(zone)
        val db = JournalDatabase.open(context, "journal.db") { zone }
        try {
            val journal = RoomJournal(db, Clock.systemUTC())
            val book = Book(UUID(7, 1), "Сад", "Синтетика", 100)
            val cycle = ReadingCycle(UUID(7, 2), book.id, 1, CycleStatus.READING)
            runBlocking {
                journal.insertBook(book, cycle)
                journal.applyPages(PageCommand(UUID(7, 3), book.id, cycle.id, PageChange.Range(1..100, today.minusDays(10))))
                journal.change(CycleCommand(UUID(7, 4), book.id, cycle.id, 1, CycleTransition.COMPLETE))
            }
        } finally { db.close() }
    }
}
