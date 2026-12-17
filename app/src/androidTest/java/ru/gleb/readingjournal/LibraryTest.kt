package ru.gleb.readingjournal

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.Surface
import android.view.ViewConfiguration
import android.content.res.Configuration
import androidx.core.content.edit
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitor
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.library.LibraryAction
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import ru.gleb.readingjournal.ui.library.TagMatch
import java.io.File
import android.os.ParcelFileDescriptor
import kotlin.math.abs

class LibraryTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @After fun removeFixturePreferences() {
        rule.activity.getSharedPreferences("library_demo", 0).edit(commit = true) { clear() }
    }

    @Test fun twoColumnsFitPortraitAndModeSwitchKeepsBookVisible() {
        open()
        assertEquals("24 книги", count())
        val first = bounds(book(1))
        val second = bounds(book(2))
        assertEquals(first.top, second.top, 1f)
        assertEquals(first.bottom, second.bottom, 1f)
        assertTrue(first.right < second.left)
        assertTrue(first.top >= bounds(control("Список")).top)
        control("Список").performClick().assertIsSelected()
        assertTrue(bounds(book(2)).top > bounds(book(1)).top)
        scroll().performScrollToNode(hasTestTag(tag(10)))
        val before = bounds(book(10))
        book(10).assertIsDisplayed().performClick()
        rule.onNodeWithTag("book-details-library-10").assertIsDisplayed()
        rule.onNodeWithTag("book-tab-reading").assertIsSelected()
        back()
        assertEquals(before.top, bounds(book(10)).top, 2f)
        scroll().performScrollToIndex(0)
        control("Сетка").performClick().assertIsSelected()
        assertEquals(first.left, bounds(book(1)).left, 1f)
        book(1).assertIsDisplayed()
    }

    @Test fun partialScrollKeepsTheSameEditionAndOffsetWhenSwitchingModes() {
        open()
        control("Сетка").performClick().assertIsSelected()
        sorting("Дата добавления", "По убыванию")
        // The author query includes both duplicate editions and enough rows to keep the
        // offset in either layout without clamping at the end of a short list.
        query("Мостова")
        assertEquals("5 из 24 книг", count())
        val start = bounds(book(3)).top
        val offset = 64f * rule.density.density
        scroll().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, offset) }
        val before = bounds(book(3))
        assertTrue("Switch from a partially scrolled library", start - before.top >= offset - 2f)
        control("Список").assertIsDisplayed()
        // These editions have the same visible title and author. Their lazy item keys differ.
        assertTrue(bounds(book(3)).left < bounds(book(8)).left)
        capture("audit-04-anchor-grid")
        control("Список").performTouchInput { click() }
        control("Список").assertIsSelected()
        assertEquals(before.top, bounds(book(3)).top, 2f)
        assertTrue(bounds(book(3)).top < bounds(book(8)).top)
        capture("audit-05-anchor-list")
        control("Сетка").performTouchInput { click() }
        control("Сетка").assertIsSelected()
        assertEquals(before.top, bounds(book(3)).top, 2f)
        assertTrue(bounds(book(3)).left < bounds(book(8)).left)
    }

    @Test fun noTagsDisablesBothMatchModesAndTheViewModelRejectsChanges() {
        open()
        control("Теги").performClick()
        choose("Все теги")
        choose("Без тегов")
        val any = rule.onNodeWithText("Любой тег").performScrollTo()
        val all = rule.onNodeWithText("✓ Все теги").performScrollTo()
        any.assertIsNotEnabled()
        all.assertIsNotEnabled().assertIsSelected()
        val model = ViewModelProvider(rule.activity)[LibraryViewModel::class.java]
        rule.runOnIdle { model.onAction(LibraryAction.MatchTags(TagMatch.ANY)) }
        all.assertIsSelected()
        any.assertIsNotSelected()
        capture("audit-01-no-tags")
        choose("Природа")
        any.assertIsEnabled()
        all.assertIsEnabled().assertIsSelected()
    }

    @Test fun manualReorderExplanationAppearsOnlyWhileManualOrderIsFiltered() {
        open()
        val hint = rule.onNodeWithText("Для перестановки сбрось поиск и фильтры")
        query("атлас")
        hint.assertDoesNotExist()
        query("")
        sorting("Ручной порядок")
        hint.assertDoesNotExist()
        query("атлас")
        hint.assertIsDisplayed()
        control("Очистить поиск").performClick()
        hint.assertDoesNotExist()
        rule.onNodeWithTag("library-status-READING").performClick()
        hint.assertIsDisplayed()
        capture("audit-02-manual-filtered")
        rule.onNodeWithText("Сбросить всё").performClick()
        hint.assertDoesNotExist()
        assertEquals("24 книги", count())
    }

    @Test fun clearingSearchKeepsStatusTagsLayoutSortingAndCustomOrder() {
        open()
        control("Список").performClick()
        sorting("Ручной порядок")
        drag(1, 2)
        assertTrue(bounds(book(2)).top < bounds(book(1)).top)
        rule.onNodeWithTag("library-status-READING").performClick()
        control("Теги").performClick()
        choose("Природа")
        rule.onNodeWithText("Показать 2 книги").performClick()
        query("атлас")
        assertEquals("1 из 24 книг", count())
        val clear = control("Очистить поиск")
        clear.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        capture("audit-03-clear-search")
        clear.performTouchInput { click() }
        clear.assertDoesNotExist()
        assertEquals("2 из 24 книг", count())
        rule.onNodeWithTag("library-status-READING").assertIsSelected()
        control("Теги").assert(hasStateDescription("Выбрано тегов: 1"))
        control("Сортировка").assert(hasStateDescription("Ручной порядок"))
        control("Список").assertIsSelected()
        rule.onNodeWithText("Сбросить всё").performClick()
        assertTrue(bounds(book(2)).top < bounds(book(1)).top)
    }

    @Test fun focusRestorationKeepsImeClosedAndTappingStillAllowsInput() = LibraryTestTrace("focus-restore").use { trace ->
        trace.step("open library") { open() }
        val search = rule.onNodeWithTag("library-search")
        trace.step("show IME and enter initial query") {
            search.performTouchInput { click() }
            waitForIme(true)
            search.performTextInput("атлас")
            assertEquals("1 из 24 книг", count())
        }
        trace.shell("input keyevent KEYCODE_BACK")
        trace.step("wait for IME to hide") { waitForIme(false) }
        trace.step("recreate Activity and restore focus") {
            rule.activityRule.scenario.recreate()
            search.assertIsDisplayed().assertTextContains("атлас")
            search.performSemanticsAction(SemanticsActions.RequestFocus)
            search.assertIsFocused()
        }
        // Settings and the OS may deliver focus separately from Compose idle.
        trace.step("wait for stable restored window") {
            InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(300, 15_000)
            assertFalse("Restoring editor focus must not show the IME", imeVisible())
        }
        trace.capture("audit-06-ime-restored")
        trace.step("tap restored editor and wait for IME") {
            search.performTouchInput { click() }
            waitForIme(true)
        }
        try {
            trace.step("type x into restored editor") { search.performTextInput("x") }
            trace.step("wait for edited query and empty count") {
                rule.waitUntilExactlyOneExists(hasTestTag("library-search") and hasText("атласx"), 5_000)
                rule.waitUntilExactlyOneExists(hasTestTag("library-count") and hasText("0 из 24 книг"), 5_000)
                search.assertIsFocused()
            }
            trace.note("Before revealing the empty results")
            recordSearchState(trace)
            trace.step("reveal and verify empty results with IME open") {
                // The IME shrinks the scroll viewport. The message can start just below it on API 35.
                scroll().performScrollToNode(hasText("Книги не найдены"))
                rule.onNodeWithText("Книги не найдены").assertIsDisplayed()
                assertTrue("The IME must stay open while revealing the result", imeVisible())
            }
            trace.note("After revealing the empty results")
            recordSearchState(trace)
            trace.capture("focus-restore-empty-results-with-ime")
        } catch (failure: Throwable) {
            runCatching { trace.capture("focus-restore-failure") }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { recordSearchState(trace) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        trace.shell("input keyevent KEYCODE_BACK")
        trace.step("wait for IME to hide after editing") { waitForIme(false) }
    }

    private fun recordSearchState(trace: LibraryTestTrace) = trace.step("read search diagnostics") {
        val windowState = rule.runOnUiThread {
            val activity = rule.activity
            val decor = activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            val model = ViewModelProvider(activity)[LibraryViewModel::class.java].state.value
            "api=${android.os.Build.VERSION.SDK_INT} " +
                "window=${decor.width}x${decor.height}px density=${activity.resources.displayMetrics.density} " +
                "imeVisible=${insets?.isVisible(WindowInsetsCompat.Type.ime())} " +
                "ime=${insets?.getInsets(WindowInsetsCompat.Type.ime())} " +
                "bars=${insets?.getInsets(WindowInsetsCompat.Type.systemBars())} " +
                "appliedQuery=${model.filters.query} found=${model.visibleBooks.size}"
        }
        trace.note(windowState)
        val search = rule.onAllNodes(hasTestTag("library-search"), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).singleOrNull()
        trace.note("editor input=${search?.config?.getOrNull(SemanticsProperties.InputText)} " +
            "editable=${search?.config?.getOrNull(SemanticsProperties.EditableText)} " +
            "selection=${search?.config?.getOrNull(SemanticsProperties.TextSelectionRange)} " +
            "bounds=${search?.boundsInWindow}")
        val empty = rule.onAllNodes(hasText("Книги не найдены"), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        trace.note("empty nodes=${empty.map { it.boundsInWindow }} " +
            "displayed=${rule.onNodeWithText("Книги не найдены").isDisplayed()} " +
            "libraryViewport=${scroll().fetchSemanticsNode().boundsInWindow}")
    }

    private fun waitForIme(visible: Boolean) = rule.waitUntil(15_000) { imeVisible() == visible }

    private fun imeVisible(): Boolean {
        var visible = false
        rule.runOnUiThread {
            visible = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return visible
    }

    @Test fun titleAndAuthorSearchAreLiveAndNoResultsCanBeReset() {
        open()
        query("аТлАс")
        assertEquals("1 из 24 книг", count())
        book(1).assertIsDisplayed()
        query("МОСТОВА")
        assertEquals("5 из 24 книг", count())
        query("неизвестное название")
        rule.onNodeWithText("Книги не найдены").assertIsDisplayed()
        rule.onNodeWithText("Библиотека пуста").assertDoesNotExist()
        rule.onNodeWithText("Сбросить всё").performClick()
        assertEquals("24 книги", count())
        query("   ")
        assertEquals("24 книги", count())
    }

    @Test fun statusesAreSingleSelectionAndTheirStripKeepsTheLibraryTab() {
        open()
        val strip = rule.onNodeWithTag("library-statuses")
        strip.performTouchInput { swipeLeft() }
        libraryTab().assertIsSelected()
        for (status in listOf("DEFERRED", "COMPLETE", "WANTED", "READING", "ALL")) {
            val chip = rule.onNodeWithTag("library-status-$status")
            chip.performScrollTo().performClick().assertIsSelected()
            assertEquals(if (status == "ALL") "24 книги" else "6 из 24 книг", count())
        }
        strip.performTouchInput { swipeRight() }
        libraryTab().assertIsSelected()
    }

    @Test fun tagDraftCountTracksStatusAndQueryAndBackDiscardsDraft() {
        open()
        rule.onNodeWithTag("library-status-READING").performClick()
        query("атлас")
        control("Теги").performClick()
        choose("Природа")
        rule.onNodeWithText("Показать 1 книгу").assertIsDisplayed()
        choose("Наука")
        choose("Все теги")
        rule.onNodeWithText("Показать 0 книг").assertIsDisplayed()
        assertEquals("1 из 24 книг", count())
        back()
        control("Теги").assert(hasStateDescription("Фильтр не выбран")).performClick()
        choose("Природа")
        rule.onNodeWithText("Показать 1 книгу").performClick()
        control("Теги").assert(hasStateDescription("Выбрано тегов: 1"))
        rule.onNodeWithTag("library-tag-count", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithText("Сбросить всё").performClick()
        assertEquals("24 книги", count())
    }

    @Test fun noTagsExcludesOrdinaryTagsAndResetKeepsSortAndLayout() {
        open()
        control("Список").performClick()
        sorting("Название", "По возрастанию")
        control("Теги").performClick()
        choose("Природа")
        choose("Без тегов")
        choose("Наука")
        rule.onNodeWithText("Показать 2 книги").assertIsDisplayed()
        choose("Без тегов")
        rule.onNodeWithText("Показать 4 книги").performClick()
        control("Теги").assert(hasStateDescription("Активен фильтр «Без тегов»"))
        assertEquals("4 из 24 книг", count())
        rule.onNodeWithText("Сбросить всё").performClick()
        control("Теги").assert(hasStateDescription("Фильтр не выбран"))
        control("Сортировка").assert(hasStateDescription("Название"))
        control("Список").assertIsSelected()
    }

    @Test fun sortDraftDoesNotApplyUntilConfirmedAndManualDisablesDirection() {
        open()
        control("Сортировка").performClick()
        choose("Ручной порядок")
        val directions = rule.onAllNodes(hasText("По убыванию", substring = true) and hasClickAction())
        directions[0].performScrollTo().assertIsNotEnabled()
        back()
        control("Сортировка").assert(hasStateDescription("Дата добавления"))
        sorting("Дата добавления", "По возрастанию")
        book(24).assertIsDisplayed()
        assertTrue(bounds(book(24)).left < bounds(book(23)).left)
        sorting("Ручной порядок")
        assertTrue(bounds(book(1)).left < bounds(book(2)).left)
    }

    @Test fun gridDragReordersAndUndoRestoresWithoutSwitchingTabs() {
        open()
        sorting("Ручной порядок")
        drag(1, 2)
        libraryTab().assertIsSelected()
        assertTrue(bounds(book(2)).left < bounds(book(1)).left)
        rule.onNodeWithText("Порядок изменён").assertIsDisplayed()
        rule.onNodeWithText("Отменить").performClick()
        assertTrue(bounds(book(1)).left < bounds(book(2)).left)
    }

    @Test fun listDragAndCancelledGestureHaveDifferentResults() {
        open()
        control("Список").performClick()
        sorting("Ручной порядок")
        drag(1, 2, cancelDrag = true)
        assertTrue(bounds(book(1)).top < bounds(book(2)).top)
        rule.onNodeWithText("Порядок изменён").assertDoesNotExist()
        drag(1, 2)
        assertTrue(bounds(book(2)).top < bounds(book(1)).top)
        control("Сортировка").assertIsDisplayed()
        libraryTab().assertIsSelected()
    }

    @Test fun listEdgeDragScrollsToBooksOutsideTheStartingViewport() {
        open()
        control("Список").performClick()
        sorting("Ручной порядок")
        book(2).assertIsDisplayed()
        val start = bounds(book(2)).center - bounds(scroll()).topLeft
        rule.mainClock.autoAdvance = false
        try {
            holdCard(2, start)
            scroll().performTouchInput {
                advanceEventTime(longPressTime)
                moveTo(Offset(start.x, bottom - 8))
            }
            rule.waitUntil(30_000) {
                rule.mainClock.advanceTimeBy(160)
                val range = scroll().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                range.value() > 7f
            }
            scroll().performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.onNodeWithText("Порядок изменён").assertIsDisplayed()
        // The held book should have crossed more than the displayed top three books.
        scroll().performScrollToNode(hasTestTag(tag(2)))
        book(2).assertIsDisplayed()
        scroll().performScrollToIndex(0)
        assertTrue(bounds(book(3)).top > bounds(book(1)).top)
        book(2).assertIsNotDisplayed()
        libraryTab().assertIsSelected()
    }

    @Test fun talkBackActionsMoveOneBookAndAreRemovedWhileFiltered() {
        open()
        sorting("Ручной порядок")
        val first = book(1).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Переместить позже"), first.map { it.label })
        rule.runOnIdle { assertTrue(first.single().action()) }
        assertTrue(bounds(book(2)).left < bounds(book(1)).left)
        rule.onNodeWithText("Отменить").performClick()
        query("атлас")
        assertTrue(book(1).fetchSemanticsNode().config[SemanticsActions.CustomActions].isEmpty())
        rule.onNodeWithText("Отменить").assertDoesNotExist()
    }

    @Test fun scrollingBothModesHidesAndRestoresIslandsAndHiddenPagerStillSwipes() {
        open()
        for (mode in listOf("Сетка", "Список")) {
            control(mode).performClick()
            scroll().performTouchInput { swipeUp(startY = bottom - 32, endY = centerY - 50) }
            libraryTab().assertDoesNotExist()
            scroll().performTouchInput { swipeDown(startY = centerY - 50, endY = bottom - 32) }
            libraryTab().assertIsDisplayed()
            scroll().performScrollToIndex(0)
        }
        scroll().performTouchInput { swipeUp(startY = bottom - 32, endY = centerY - 50) }
        libraryTab().assertDoesNotExist()
        scroll().performTouchInput { swipeRight(startX = left + 20, endX = right - 20) }
        rule.onNodeWithTag("xp-card").assertIsDisplayed()
        rule.onNode(hasContentDescription("Статистика") and hasClickAction()).assertIsSelected()
    }

    @Test fun bookAddAndManageTagsReturnToAppliedContext() {
        open()
        rule.onNodeWithTag("library-search").performTouchInput { click() }
        waitForIme(true)
        query("атлас")
        waitForIme(false)
        control("Добавить книгу").performClick()
        rule.onNodeWithTag("book-form").assertIsDisplayed()
        waitForIme(false)
        rule.onNodeWithTag("form-title").assertIsDisplayed().assert(hasSetTextAction()).assertIsNotFocused()
        rule.onNodeWithTag("form-save").assertTextEquals("Добавить книгу").assertIsEnabled()
        back()
        rule.waitUntilExactlyOneExists(hasTestTag("library-count"), 10_000)
        rule.onNodeWithTag("book-form").assertDoesNotExist()
        assertEquals("1 из 24 книг", count())
        control("Теги").performClick()
        choose("Природа")
        rule.onNodeWithText("Управление тегами").performScrollTo().performClick()
        rule.onNodeWithText("Управление тегами").assertIsDisplayed()
        back()
        control("Теги").assert(hasStateDescription("Фильтр не выбран"))
        book(1).performClick()
        rule.onNodeWithText("Чтение").assertIsDisplayed()
        rule.onNodeWithTag("book-details-library-1").assertIsDisplayed()
        rule.onNodeWithTag("book-tab-reading").assertIsSelected()
        back()
        assertEquals("1 из 24 книг", count())
    }

    @Test fun emptyAndOneBookAreIndependentDemoScenarios() {
        open()
        fixture("Библиотека · пусто")
        rule.onNodeWithText("Библиотека пуста").assertIsDisplayed()
        rule.onNodeWithText("Книги не найдены").assertDoesNotExist()
        rule.onNodeWithText("Добавить книгу").performClick()
        rule.onNodeWithTag("book-form").assertIsDisplayed()
        rule.onNodeWithTag("form-title").assertIsDisplayed().assert(hasSetTextAction())
        rule.onNodeWithTag("form-save").assertTextEquals("Добавить книгу").assertIsEnabled()
        back()
        fixture("Библиотека · одна книга")
        assertEquals("1 книга", count())
        book(1).assertIsDisplayed()
    }

    @Test fun tabBackgroundRotationAndRecreationPreserveState() {
        open()
        control("Список").performClick()
        sorting("Название", "По возрастанию")
        query("в")
        val result = count()
        rootTab("Статистика").performClick()
        libraryTab().performClick()
        assertEquals(result, count())
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.activityRule.scenario.recreate()
        control("Список").assertIsSelected()
        control("Сортировка").assert(hasStateDescription("Название"))
        assertEquals(result, count())
        try {
            rule.runOnUiThread { rule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            rule.waitUntil(30_000) { rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
            libraryTab().assertIsSelected()
            scroll().performScrollToIndex(2)
            assertEquals(result, count())
            control("Список").assertIsSelected()
        } finally {
            rule.runOnUiThread { rule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            rule.waitUntil(30_000) { rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
        }
    }

    @Test fun firstAndLastCardsRemainAboveIslandsAtRest() {
        open()
        for (mode in listOf("Сетка", "Список")) {
            control(mode).performClick()
            val first = bounds(book(1))
            assertTrue(first.top >= bounds(rule.onNodeWithTag("chrome-title")).bottom)
            scroll().performScrollToIndex(26)
            val last = bounds(book(24))
            val island = bounds(rule.onNodeWithTag("chrome-tabs"))
            assertTrue("Last card must clear the island at the end: $last, $island", last.bottom <= island.top)
            assertTrue(last.height > 48)
            scroll().performScrollToIndex(0)
        }
    }

    @Test fun reducedMotionStillAllowsLibraryGesturesAndControls() {
        val original = shell("settings get global animator_duration_scale").trim()
        try {
            shell("settings put global animator_duration_scale 0")
            open()
            scroll().performTouchInput { swipeUp() }
            libraryTab().assertDoesNotExist()
            scroll().performTouchInput { swipeDown() }
            libraryTab().assertIsDisplayed()
            scroll().performScrollToIndex(0)
            control("Сортировка").performClick()
            rule.onNodeWithText("Применить").assertIsDisplayed()
        } finally {
            if (original == "null") shell("settings delete global animator_duration_scale")
            else shell("settings put global animator_duration_scale $original")
        }
    }

    @Test fun evidencePortraitThemesMenusFiltersAndEmptyStates() {
        open()
        theme("Светлая")
        capture("01-grid-light")
        theme("Тёмная")
        capture("02-grid-dark")
        control("Список").performClick()
        capture("04-list-dark")
        theme("Светлая")
        capture("03-list-light")
        control("Теги").performClick()
        choose("Природа")
        capture("05-tags")
        rule.onNodeWithText("Показать 3 книги").performClick()
        capture("07-filtered")
        rule.onNodeWithText("Сбросить всё").performClick()
        control("Сортировка").performClick()
        capture("06-sort")
        back()
        fixture("Библиотека · пусто")
        capture("08-empty")
        fixture("Библиотека · 24 книги")
        query("нет такой книги")
        capture("09-no-results")
    }

    @Test fun evidenceScrollCapturesIslandsBeforeAndAfter() {
        open()
        capture("10a-islands-before")
        scroll().performTouchInput { swipeUp(startY = bottom - 24, endY = centerY - 80) }
        libraryTab().assertDoesNotExist()
        capture("10b-islands-hidden")
        scroll().performTouchInput { swipeDown(startY = centerY - 80, endY = bottom - 24) }
        libraryTab().assertIsDisplayed()
        capture("10c-islands-restored")
    }

    @Test fun fontScalesSystemThemeLandscapeAndWideWindowKeepControlsUsable() = LibraryTestTrace("library-configuration").use { trace ->
        val original = trace.step("read original Activity configuration") {
            rule.runOnUiThread { Configuration(rule.activity.resources.configuration) }
        }
        val settings = listOf("accelerometer_rotation", "user_rotation", "font_scale").associateWith {
            trace.shell("settings get system $it").trim()
        }
        val priorDensity = trace.shell("wm density").lineSequence().firstOrNull { it.startsWith("Override density: ") }
            ?.substringAfter("Override density: ") ?: "reset"
        val nightMode = trace.shell("cmd uimode night").lineSequence().first { it.startsWith("Night mode: ") }
            .substringAfter("Night mode: ").trim()
        val lifecycle = ActivityLifecycleMonitorRegistry.getInstance()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is FixtureActivity) {
                val configuration = activity.resources.configuration
                trace.note("Activity ${System.identityHashCode(activity)} $stage " +
                    "font=${configuration.fontScale} orientation=${configuration.orientation} " +
                    "widthDp=${configuration.screenWidthDp} density=${configuration.densityDpi} uiMode=${configuration.uiMode}")
            }
        }
        trace.step("observe Activity lifecycle") { rule.runOnUiThread { lifecycle.addLifecycleCallback(callback) } }
        var testFailure: Throwable? = null
        try {
            trace.step("open library") { open() }
            val search = rule.onNodeWithTag("library-search")
            for (font in listOf(1f, 1.3f, 1.5f, 2f)) {
                trace.note("START fontScale=$font")
                trace.shell("settings put system font_scale $font")
                waitForResumedConfiguration(trace, lifecycle, "fontScale=$font") { abs(it.fontScale - font) < .01f }
                trace.step("search is visible at fontScale=$font") {
                    rule.waitUntil("Search is displayed after font configuration changed", 5_000) { search.isDisplayed() }
                    search.assertIsDisplayed()
                }
                trace.step("reveal sorting at fontScale=$font") { scroll().performScrollToIndex(2) }
                trace.step("open sorting at fontScale=$font") { control("Сортировка").performClick() }
                trace.step("Apply is visible at fontScale=$font") { rule.onNodeWithText("Применить").assertIsDisplayed() }
                trace.shell("input keyevent KEYCODE_BACK")
                trace.step("verify sorting closed at fontScale=$font") {
                    rule.waitUntilDoesNotExist(hasText("Применить"), 5_000)
                }
                trace.step("return to search at fontScale=$font") {
                    scroll().performScrollToIndex(0)
                    rule.waitUntil("Search is displayed after scrolling to the top", 5_000) { search.isDisplayed() }
                }
                if (font == 2f) captureConfiguration(trace, "11-large-font")
                trace.note("END fontScale=$font")
            }
            trace.shell("settings put system font_scale 1")
            waitForResumedConfiguration(trace, lifecycle, "baseline fontScale") { abs(it.fontScale - 1f) < .01f }
            trace.step("select system theme") {
                control("Настройки").performClick()
                choose("Системная")
            }
            trace.shell("input keyevent KEYCODE_BACK")
            trace.shell("cmd uimode night yes")
            waitForResumedConfiguration(trace, lifecycle, "dark system theme") {
                it.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            }
            trace.step("assert dark system theme") { rule.onNodeWithTag("theme-true").assertExists() }
            trace.shell("cmd uimode night no")
            waitForResumedConfiguration(trace, lifecycle, "light system theme") {
                it.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_NO
            }
            trace.step("assert light system theme") { rule.onNodeWithTag("theme-false").assertExists() }
            // The window must stay landscape when the density change recreates the Activity.
            trace.shell("settings put system accelerometer_rotation 0")
            trace.shell("settings put system user_rotation ${Surface.ROTATION_90}")
            waitForResumedConfiguration(trace, lifecycle, "landscape") {
                it.orientation == Configuration.ORIENTATION_LANDSCAPE
            }
            trace.step("show landscape library") { scroll().performScrollToIndex(0) }
            captureConfiguration(trace, "12-landscape")
            trace.shell("wm density 240")
            waitForResumedConfiguration(trace, lifecycle, "wide landscape at 240 dpi") {
                it.orientation == Configuration.ORIENTATION_LANDSCAPE && it.densityDpi == 240 && it.screenWidthDp >= 700
            }
            trace.step("assert wide grid columns") {
                scroll().performScrollToIndex(3)
                assertTrue(bounds(book(3)).left > bounds(book(2)).left)
            }
            trace.step("show wide library") { scroll().performScrollToIndex(0) }
            captureConfiguration(trace, "13-wide")
        } catch (failure: Throwable) {
            testFailure = failure
            throw failure
        } finally {
            trace.note("START restore original configuration")
            val cleanup = listOf<() -> Unit>(
                { trace.shell("wm density $priorDensity") },
                { restoreSystemSetting(trace, "font_scale", settings.getValue("font_scale")) },
                { trace.shell("cmd uimode night $nightMode") },
                { restoreSystemSetting(trace, "user_rotation", settings.getValue("user_rotation")) },
                { restoreSystemSetting(trace, "accelerometer_rotation", settings.getValue("accelerometer_rotation")) },
                {
                    waitForResumedConfiguration(trace, lifecycle, "original configuration") {
                        it.orientation == original.orientation && it.densityDpi == original.densityDpi &&
                            abs(it.fontScale - original.fontScale) < .01f &&
                            (it.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                            (original.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                    }
                },
                { trace.step("remove Activity lifecycle observer") { rule.runOnUiThread { lifecycle.removeLifecycleCallback(callback) } } },
            )
            var failure = testFailure
            for (restore in cleanup) {
                val cleanupError = runCatching(restore).exceptionOrNull() ?: continue
                if (failure == null) failure = cleanupError else failure.addSuppressed(cleanupError)
            }
            trace.note("END restore original configuration")
            if (testFailure == null) failure?.let { throw it }
        }
    }

    private fun waitForResumedConfiguration(
        trace: LibraryTestTrace,
        lifecycle: ActivityLifecycleMonitor,
        description: String,
        matches: (Configuration) -> Boolean,
    ) = trace.step("wait for resumed Activity: $description") {
        rule.waitUntil(30_000) {
            rule.runOnUiThread {
                val resumed = lifecycle.getActivitiesInStage(Stage.RESUMED).filterIsInstance<FixtureActivity>().singleOrNull()
                resumed != null && matches(resumed.resources.configuration)
            }
        }
        rule.waitForIdle()
    }

    private fun restoreSystemSetting(trace: LibraryTestTrace, name: String, previous: String) {
        if (previous == "null") trace.shell("settings delete system $name")
        else trace.shell("settings put system $name $previous")
    }

    private fun captureConfiguration(trace: LibraryTestTrace, name: String) {
        trace.step("wait for Compose idle before $name") { rule.waitForIdle() }
        trace.capture(name)
    }

    private fun theme(label: String) {
        control("Настройки").performClick()
        choose(label)
        back()
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        val directory = File(rule.activity.filesDir, "screenshots/ui03/${BuildConfig.SOURCE_SHA}")
        directory.mkdirs()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val file = File(directory, "$name.png")
        val bitmap = automation.takeScreenshot()
        if (bitmap != null) {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } else {
            // A display configuration change can temporarily leave UiAutomation without a surface.
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("screencap -p")).use { png ->
                file.outputStream().use { png.copyTo(it) }
            }
            val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, dimensions)
            check(dimensions.outWidth > 0 && dimensions.outHeight > 0) { "Android capture unavailable: $name" }
        }
    }

    private fun open() {
        libraryTab().performClick()
        rule.onNodeWithTag("library-search").assertIsDisplayed()
    }

    private fun fixture(label: String) {
        control("Настройки").performClick()
        rule.onNodeWithText("Наборы демонстрации · debug").performScrollTo().performClick()
        choose(label)
        back()
        back()
    }

    private fun query(text: String) {
        rule.onNodeWithTag("library-search").performTextReplacement(text)
        rule.runOnUiThread {
            androidx.core.view.WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        rule.onNodeWithTag("library-search").assertIsDisplayed()
    }

    private fun sorting(key: String, direction: String? = null) {
        control("Сортировка").performClick()
        choose(key)
        direction?.let(::choose)
        rule.onNodeWithText("Применить").performClick()
        control("Сортировка").assert(hasStateDescription(key))
    }

    private fun choose(label: String) =
        rule.onNode((hasText(label) or hasText("✓ $label")) and hasClickAction()).performScrollTo().performClick()

    private fun drag(from: Int, to: Int, cancelDrag: Boolean = false) {
        val viewport = bounds(scroll())
        val start = bounds(book(from)).center - viewport.topLeft
        val end = bounds(book(to)).center - viewport.topLeft
        scroll().performTouchInput {
            down(start)
            advanceEventTime(longPressTime)
            repeat(8) { index -> moveTo(start + (end - start) * ((index + 1) / 8f)) }
            if (cancelDrag) cancel() else up()
        }
    }

    private val longPressTime get() = ViewConfiguration.getLongPressTimeout().toLong() + 16

    private fun holdCard(number: Int, position: Offset) {
        scroll().performTouchInput { down(position) }
        rule.mainClock.advanceTimeBy(longPressTime)
        rule.waitUntilExactlyOneExists(hasTestTag(tag(number)) and hasStateDescription("Перемещается"), 8_000)
    }

    private fun back() { shell("input keyevent KEYCODE_BACK") }
    private fun count() = rule.onNodeWithTag("library-count").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
    private fun book(number: Int) = rule.onNodeWithTag(tag(number))
    private fun tag(number: Int) = "library-book-library-$number"
    private fun scroll() = rule.onNodeWithTag("library-scroll")
    private fun control(label: String) = rule.onNode(hasContentDescription(label) and hasClickAction())
    private fun libraryTab() = rootTab("Библиотека")
    private fun rootTab(label: String) = rule.onNode(hasContentDescription(label) and hasClickAction())
    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot
}

internal fun shell(command: String): String =
    ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }
