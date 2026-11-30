package ru.gleb.readingjournal

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.ViewConfiguration
import android.content.res.Configuration
import androidx.core.content.edit
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.MainActivity
import ru.gleb.readingjournal.ui.library.LibraryAction
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import ru.gleb.readingjournal.ui.library.TagMatch
import java.io.File
import android.os.ParcelFileDescriptor
import kotlin.math.abs

class LibraryTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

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
        rule.onNodeWithTag("library-reading-library-10").assertIsDisplayed()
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

    @Test fun focusRestorationKeepsImeClosedAndTappingStillAllowsInput() {
        open()
        val search = rule.onNodeWithTag("library-search")
        search.performTouchInput { click() }
        waitForIme(true)
        search.performTextInput("атлас")
        assertEquals("1 из 24 книг", count())
        back()
        waitForIme(false)
        rule.activityRule.scenario.recreate()
        search.assertIsDisplayed().assertTextContains("атлас")
        search.performSemanticsAction(SemanticsActions.RequestFocus)
        search.assertIsFocused()
        // Settings and the OS may deliver focus separately from Compose idle.
        InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(300, 15_000)
        assertFalse("Restoring editor focus must not show the IME", imeVisible())
        capture("audit-06-ime-restored")
        search.performTouchInput { click() }
        waitForIme(true)
        search.performTextInput("x")
        rule.onNodeWithText("Книги не найдены").assertIsDisplayed()
        back()
        waitForIme(false)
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

    @Test fun bookAddAndManageTagsUseStubsAndReturnToAppliedContext() {
        open()
        query("атлас")
        control("Добавить книгу").performClick()
        rule.onNodeWithText("Форма добавления · UI-05").assertIsDisplayed()
        back()
        assertEquals("1 из 24 книг", count())
        control("Теги").performClick()
        choose("Природа")
        rule.onNodeWithText("Управление тегами").performScrollTo().performClick()
        rule.onNodeWithText("Управление тегами · UI-06").assertIsDisplayed()
        back()
        control("Теги").assert(hasStateDescription("Фильтр не выбран"))
        book(1).performClick()
        rule.onNodeWithText("Чтение").assertIsDisplayed()
        rule.onNodeWithTag("library-reading-library-1").assertIsDisplayed()
        back()
        assertEquals("1 из 24 книг", count())
    }

    @Test fun emptyAndOneBookAreIndependentDemoScenarios() {
        open()
        fixture("Библиотека · пусто")
        rule.onNodeWithText("Библиотека пуста").assertIsDisplayed()
        rule.onNodeWithText("Книги не найдены").assertDoesNotExist()
        rule.onNodeWithText("Добавить книгу").performClick()
        rule.onNodeWithText("Форма добавления · UI-05").assertIsDisplayed()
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

    @Test fun fontScalesSystemThemeLandscapeAndWideWindowKeepControlsUsable() {
        val scale = rule.activity.resources.configuration.fontScale
        val priorDensity = shell("wm density").lineSequence().firstOrNull { it.startsWith("Override density: ") }
            ?.substringAfter("Override density: ") ?: "reset"
        open()
        try {
            for (font in listOf(1f, 1.3f, 1.5f, 2f)) {
                shell("settings put system font_scale $font")
                rule.waitUntil(30_000) { abs(rule.activity.resources.configuration.fontScale - font) < .01f }
                rule.onNodeWithTag("library-search").assertIsDisplayed()
                scroll().performScrollToIndex(2)
                control("Сортировка").performClick()
                rule.onNodeWithText("Применить").assertIsDisplayed()
                back()
                scroll().performScrollToIndex(0)
                if (font == 2f) capture("11-large-font")
            }
            shell("settings put system font_scale 1")
            rule.waitUntil(30_000) { abs(rule.activity.resources.configuration.fontScale - 1f) < .01f }
            theme("Системная")
            shell("cmd uimode night yes")
            rule.onNodeWithTag("theme-true").assertExists()
            shell("cmd uimode night no")
            rule.onNodeWithTag("theme-false").assertExists()
            rule.runOnUiThread { rule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            rule.waitUntil(30_000) { rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
            scroll().performScrollToIndex(0)
            capture("12-landscape")
            shell("wm density 240")
            rule.waitUntil(30_000) { rule.activity.resources.configuration.screenWidthDp >= 700 }
            scroll().performScrollToIndex(3)
            assertTrue(bounds(book(3)).left > bounds(book(2)).left)
            scroll().performScrollToIndex(0)
            capture("13-wide")
        } finally {
            shell("wm density $priorDensity")
            shell("settings put system font_scale $scale")
            shell("cmd uimode night auto")
            rule.runOnUiThread { rule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            rule.waitUntil(30_000) { rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
        }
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
