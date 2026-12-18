package ru.gleb.readingjournal

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.toSize
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.designsystem.Metric
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.designsystem.Space
import ru.gleb.readingjournal.ui.forms.BookFormat

/** Exercise the real child destinations and their parent entries, including the demo write boundary. */
class BookFormsTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    private fun tag(id: String) = rule.onNodeWithTag(id)
    private fun text(label: String) = rule.onNodeWithText(label)
    private fun action(label: String) = rule.onNode(hasContentDescription(label) and hasClickAction())
    private fun tap(id: String) = tag(id).performScrollTo().assertIsDisplayed().performClick()
    private fun replace(id: String, value: String) = tag(id).performScrollTo().also { it.performTextReplacement(value) }
    private fun value(id: String) = tag(id).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun back() = action("Назад").performClick()
    private fun systemBack() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    private fun capture(name: String) {
        rule.waitForIdle()
        LibraryTestTrace("ui05-$name", stage = "ui05").use { it.capture("ui05-$name") }
    }

    // Text replacement can queue an asynchronous IME request on API 26. Settle the viewport
    // before the next correction or screenshot. Real IME input has a separate layout test.
    private fun dismissKeyboard() {
        rule.runOnIdle {
            val window = rule.activity.window
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        rule.waitUntil(20_000) {
            rule.runOnUiThread {
                ViewCompat.getRootWindowInsets(rule.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
        }
    }

    private fun openLibrary() {
        action("Библиотека").performClick().assertIsSelected()
        tag("library-search").assertIsDisplayed()
    }

    private fun openBook(id: String) {
        val key = "library-book-$id"
        tag("library-scroll").performScrollToNode(hasTestTag(key))
        tag(key).assertIsDisplayed().performClick()
        tag("book-details-$id").assertIsDisplayed()
    }

    private fun add() {
        openLibrary()
        action("Добавить книгу").performClick()
        tag("book-form").assertIsDisplayed()
        action("Библиотека").assertDoesNotExist()
    }

    private fun SemanticsNodeInteraction.screenBounds(): Rect {
        val node = fetchSemanticsNode()
        return rule.runOnUiThread { Rect(node.positionOnScreen, node.size.toSize()) }
    }

    private fun showSection(id: String) {
        val form = tag("book-form")
        val delta = tag(id).screenBounds().top - form.screenBounds().top - Space.md.value * rule.density.density
        val range = form.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val offset = range.value()
        val target = (offset + delta).coerceIn(0f, range.maxValue())
        if (kotlin.math.abs(target - offset) > 1f) {
            form.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, target - offset)) }
        }
        tag(id).assertIsDisplayed()
    }

    @Test fun emptyFormValidatesOnDemandAndBackProtectsOnlyTheChangedDraft() {
        add()
        val hasError = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)
        val noError = SemanticsMatcher.keyNotDefined(SemanticsProperties.Error)
        for (field in listOf("form-title", "form-author", "form-pages", "form-initial")) {
            tag(field).assert(hasSetTextAction()).assert(noError)
        }
        assertEquals("0", value("form-initial"))
        ReadingStatus.entries.forEach { tag("status-${it.name}").assertIsNotSelected() }
        tag("form-history").assertDoesNotExist()
        tag("form-publisher").assertDoesNotExist()
        capture("01-empty")
        tag("form-save").assertIsEnabled().performScrollTo().assertIsDisplayed().performClick()
        tag("form-title").assertIsDisplayed().assert(hasError)
        tag("form-author").assert(hasError)
        tag("form-pages").assert(hasError)
        tag("form-initial").assert(noError)
        capture("09-errors")
        replace("form-title", "   ").assert(hasError)
        replace("form-title", "«42» острова").assert(noError)
        tag("form-cover").assert(hasStateDescription("Заглушка обложки: О"))
        replace("form-author", "Ада Мостова").assert(noError)
        replace("form-pages", "2147483648").assert(hasError)
        replace("form-pages", "400").assert(noError)
        replace("form-initial", "401").assert(hasError)
        replace("form-initial", "400").assert(noError)
        tap("form-save")
        tag("status-WANTED").assertIsDisplayed().assertIsNotSelected()
        tap("status-READING").assertIsSelected()
        tap("status-DEFERRED").assertIsSelected()
        tag("status-READING").assertIsNotSelected()
        back()
        text("Несохранённые изменения").assertIsDisplayed()
        capture("12-unsaved")
        text("Продолжить редактирование").performClick()
        assertEquals("«42» острова", value("form-title"))
        systemBack()
        text("Выйти без сохранения").assertIsDisplayed().performClick()
        tag("library-count").assertTextEquals("24 книги")
        action("Добавить книгу").performClick()
        assertEquals("", value("form-title"))
        systemBack()
        text("Несохранённые изменения").assertDoesNotExist()
        tag("library-search").assertIsDisplayed()
    }

    @Test fun duplicateEditionKeepsItsOwnMetadataAndPartialDatesWithoutReadingRecords() {
        add()
        // The library already includes two independent editions with this exact pair.
        replace("form-title", "Голоса воды")
        replace("form-author", "Ада Мостова")
        replace("form-pages", "500")
        replace("form-initial", "180")
        capture("02-filled")
        tap("status-COMPLETE").assertIsSelected()
        dismissKeyboard()
        tag("form-history").assert(hasStateDescription("Развёрнуто"))
        showSection("status-WANTED")
        capture("03-status")
        tag("start-UNKNOWN").assertIsSelected()
        tag("end-UNKNOWN").assertIsSelected()
        tap("start-DAY")
        tap("start-day")
        tap("start-day-1")
        tag("start-DAY").assertIsSelected()
        tap("start-MONTH")
        tap("start-month")
        tap("start-month-8")
        replace("start-year", "2020")
        tag("end-UNKNOWN").assertIsSelected()
        tap("end-YEAR")
        replace("end-year", "2021")
        dismissKeyboard()
        tag("start-MONTH").assertIsSelected()
        showSection("form-history")
        capture("05-history")
        tap("form-history")
        tag("start-year").assertDoesNotExist()
        tap("form-extras")
        tag("format-UNSPECIFIED").assertIsSelected()
        for (format in BookFormat.entries) tap("format-${format.name}").assertIsSelected()
        tap("format-BOTH").assertIsSelected()
        replace("form-publisher", "Белые реки")
        replace("form-year", "2016")
        replace("form-translator", "Вера Светлова")
        replace("form-isbn", "0-306-40615-X")
        replace("form-edition", "Второе издание, дополненное")
        dismissKeyboard()
        showSection("form-extras")
        capture("04-extras")
        tap("form-extras")
        tag("form-isbn").assertDoesNotExist()
        tap("form-extras")
        assertEquals("0-306-40615-X", value("form-isbn"))
        tap("form-save")
        text("Указать уже прочитанные страницы?").assertIsDisplayed()
        rule.onNodeWithText("Книга добавлена в демоверсию", substring = true).assertIsDisplayed()
        capture("13-range-offer")
        text("Позже").performScrollTo().performClick()
        tag("library-count").assertTextEquals("25 книг")
        openBook("demo-1")
        tag("book-progress-label").assertTextEquals("180 из 500 стр. — 36%")
        tag("book-tab-reading").assertIsSelected()
        val reading = tag("book-content-reading")
        val emptyHistory = hasText("Записей чтения пока нет")
        reading.performScrollToNode(emptyHistory)
        rule.onNode(emptyHistory and hasAnyAncestor(hasTestTag("book-content-reading"))).assertIsDisplayed()
        reading.performScrollToNode(hasTestTag("book-reading-map"))
        tag("book-reading-map").assertIsDisplayed().performClick()
        tag("reading-map-confirmed").performScrollTo().assertIsDisplayed()
            .assertTextEquals("Подтверждённые страницы по карте · 0")
        tag("reading-map-mark").assertDoesNotExist()
        back()
        tag("book-details-demo-1").assertIsDisplayed()
        tag("book-information").performClick()
        for (label in listOf("Голоса воды", "Ада Мостова", "Оба формата", "Белые реки", "0-306-40615-X",
            "Август 2020 г.", "2021 г.")) text(label).assertExists()
        back()
        tag("book-back").performClick()
        text("Указать уже прочитанные страницы?").assertDoesNotExist()
        openBook("library-3")
        tag("book-information").performClick()
        text("Дополнительные сведения").assertDoesNotExist()
        text("Цикл не завершён").assertDoesNotExist()
        action("Редактировать").performClick()
        tag("form-publisher").assertDoesNotExist()
        tag("form-history").assertExists()
        tag("status-COMPLETE").assertDoesNotExist()
    }

    @Test fun previewFitsBothImagesAndCancelKeepsTheDraftThroughRecreation() {
        add()
        replace("form-title", "Стекло и облака")
        dismissKeyboard()
        tap("form-extras")
        rule.waitUntilExactlyOneExists(hasTestTag("form-isbn"), timeoutMillis = 10_000)
        tag("form-extras").assert(hasStateDescription("Развёрнуто"))
        replace("form-isbn", "000-01-X")
        dismissKeyboard()
        tap("cover-add")
        tap("cover-select-1")
        assertPreviewRatio(320f / 245f)
        capture("06-preview")
        rule.activityRule.scenario.recreate()
        assertPreviewRatio(320f / 245f)
        systemBack()
        tag("cover-add").assertIsDisplayed()
        assertEquals("000-01-X", value("form-isbn"))
        assertEquals("Стекло и облака", value("form-title"))
        tap("cover-add")
        tap("cover-select-0")
        assertPreviewRatio(2f / 3)
        tag("cover-use").performClick()
        tag("cover-add").assertDoesNotExist()
        val button = tag("cover-menu").assertIsDisplayed()
        val anchor = button.screenBounds()
        val density = rule.density.density
        assertTrue(anchor.width >= Metric.touch.value * density - 1f && anchor.height >= Metric.touch.value * density - 1f)
        button.performTouchInput { click(center) }
        rule.waitUntilExactlyOneExists(isPopup(), timeoutMillis = 10_000)
        text("Заменить обложку").assertIsDisplayed()
        text("Удалить обложку").assertIsDisplayed()
        val popup = rule.onNode(isPopup()).screenBounds()
        capture("07-cover-menu")
        assertEquals("The menu is anchored to the button", anchor.right, popup.right, 2f)
        assertEquals("The menu starts below the button, not below the cover",
            anchor.bottom + Space.xs.value * density, popup.top, 2f)
        text("Заменить обложку").performClick()
        tap("cover-select-1")
        tag("cover-use").performClick()
        tag("cover-menu").performClick()
        text("Удалить обложку").performClick()
        tag("cover-add").assertIsDisplayed()
        tag("form-cover").assert(hasStateDescription("Заглушка обложки: С"))
    }

    private fun assertPreviewRatio(expected: Float) {
        val image = tag("cover-preview").assertIsDisplayed().screenBounds()
        assertEquals("The fixture retains its aspect ratio", expected, image.width / image.height, .01f)
        tag("cover-use").assertIsDisplayed().assertHasClickAction()
    }

    @Test fun discardingACoverDeletionLeavesTheOriginalAndMetadataOnlyEditPreservesTheVisit() {
        openLibrary()
        openBook("library-1")
        tag("book-tab-notes").performClick().assertIsSelected()
        tag("book-information").performClick()
        tag("info-title").assertTextEquals("Атлас тихих открытий")
        tag("info-author").assertTextEquals("Мира Севрина")
        text("Северный свет").assertExists()
        text("Цикл не завершён").assertExists()
        capture("08-information")
        action("Редактировать").performClick()
        tag("format-PAPER").assertIsSelected()
        tag("status-READING").assertDoesNotExist()
        tag("cover-menu").performClick()
        text("Заменить обложку").performClick()
        tap("cover-select-1")
        back()
        tag("cover-menu").assertIsDisplayed().performClick()
        text("Удалить обложку").performClick()
        tag("form-cover").assert(hasStateDescription("Заглушка обложки: А"))
        back()
        text("Выйти без сохранения").performClick()
        tag("info-cover").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        action("Редактировать").performClick()
        tag("cover-menu").assertExists()
        replace("form-title", "Атлас весенних открытий")
        tap("form-save")
        tag("info-title").assertTextEquals("Атлас весенних открытий")
        systemBack()
        tag("book-tab-notes").assertIsSelected()
        tag("book-title").assertTextEquals("Атлас весенних открытий")
        tag("book-back").performClick()
        tag("library-book-library-1").assertTextContains("Атлас весенних открытий")
    }

    @Test fun conflictWizardChecksEachCorrectionAndCommitsOnlyOnExplicitConfirmation() {
        openLibrary()
        openBook("library-1")
        tag("book-information").performClick()
        action("Редактировать").performClick()
        replace("form-pages", "400")
        tap("form-save")
        tag("conflicts").assertIsDisplayed()
        tag("conflict-review").assertIsNotEnabled()
        dismissKeyboard()
        capture("10-conflicts")
        systemBack()
        assertEquals("400", value("form-pages"))
        back()
        text("Выйти без сохранения").performClick()
        tag("info-pages").assertTextContains("500", substring = true)
        action("Редактировать").performClick()
        assertEquals("500", value("form-pages"))
        replace("form-pages", "400")
        assertEquals("400", value("form-pages"))
        tap("form-save")
        rule.waitUntilExactlyOneExists(hasTestTag("conflicts"), timeoutMillis = 10_000)
        tag("conflicts").assertIsDisplayed()
        fun correct(id: String, number: String) {
            replace(id, number)
            assertEquals(number, value(id))
            dismissKeyboard()
        }
        fun openAndCorrect(key: String, conflict: String, number: String) {
            // Exercise the named correction action while IME/viewport changes can still move touch targets.
            tag("conflict-edit-$key").performScrollTo().assertIsDisplayed()
                .assertContentDescriptionEquals("Исправить · $conflict")
                .performSemanticsAction(SemanticsActions.OnClick) { click -> assertTrue(click()) }
            val field = "conflict-value-$key"
            tag(field).assert(hasSetTextAction())
            correct(field, number)
        }
        openAndCorrect("anchor", "Цикл 1 · Начальная опора", "300")
        openAndCorrect("first", "Цикл 1 · Достигнутый рубеж", "360")
        openAndCorrect("second", "Цикл 2 · Достигнутый рубеж", "390")
        openAndCorrect("range", "Цикл 2 · Диапазон чтения", "350")
        correct("conflict-end-range", "300")
        tap("conflict-remove-note")
        openAndCorrect("quote", "Цитата · Страница", "380")
        tag("conflict-review").assertIsNotEnabled()
        correct("conflict-end-range", "390")
        tag("conflict-review").assertIsEnabled()
        tap("conflict-review")
        tag("conflict-confirm").assertIsEnabled()
        rule.onNodeWithText("После правки диапазонов текущего цикла", substring = true).assertDoesNotExist()
        dismissKeyboard()
        capture("11-summary")
        tag("conflict-confirm").performScrollTo().assertIsDisplayed()
        capture("19-confirmation")
        systemBack()
        assertEquals("390", value("conflict-end-range"))
        tap("conflict-review")
        tap("conflict-confirm")
        tag("info-pages").assertTextContains("400", substring = true)
        text("Читаю").assertExists()
        back()
        tag("book-progress-label").assertTextEquals("180 из 400 стр. — 45%")
    }

    @Test fun offerOpensOnlyTheRangePlaceholderAndDoesNotRepeatOnRecreation() {
        add()
        replace("form-title", "Огни на реке")
        replace("form-author", "Анна Северная")
        replace("form-pages", "250")
        replace("form-initial", "5")
        tap("status-READING")
        tap("form-save")
        text("Указать страницы").performScrollTo().performClick()
        text("Диапазон чтения · UI-08").assertIsDisplayed()
        back()
        rule.activityRule.scenario.recreate()
        tag("library-count").assertTextEquals("25 книг")
        text("Указать уже прочитанные страницы?").assertDoesNotExist()
    }
}
