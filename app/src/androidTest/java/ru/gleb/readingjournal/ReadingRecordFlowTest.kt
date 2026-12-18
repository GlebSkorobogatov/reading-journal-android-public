package ru.gleb.readingjournal

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.demo.AnalyticsDemo
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import ru.gleb.readingjournal.ui.overview.BookId

@RunWith(AndroidJUnit4::class)
class ReadingRecordFlowTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun sharedFormValidatesAndSavesFromHomeAndReturnsToBookOnCancel() {
        openHome("record-coast")
        node("record-destination-coast-coast-1").assertIsDisplayed()
        node("reading-record-date").assertTextContains(LocalDate.now().format(DateTimeFormatter.ofPattern("dd.MM.uuuu")))
        node("reading-record-first").assertDoesNotExist()
        set("reading-record-page", "181")
        set("reading-record-date", "01.01.2999")
        click("save-reading-record")
        text("Введите целый номер страницы от 1 до 180").assertExists()
        text("Дата чтения не может быть в будущем").assertExists()

        set("reading-record-page", "21")
        set("reading-record-date", "18.05.2020")
        click("save-reading-record")
        openHome("open-coast")
        inReading("book-history-2020-05-18").assertIsDisplayed()
        text("Страницы 19–21", unmerged = true).assertExists()
        inReading("record-book-cycle").performClick()
        node("record-destination-coast-coast-1").assertIsDisplayed()
        node("reading-record-page").assertIsDisplayed()
        set("reading-record-page", "22")
        click("cancel-reading-record")
        node("book-tab-reading").assertIsSelected()
        inReading("book-history-2020-05-18").assertIsDisplayed()
        inReading("book-reading-map").performClick()
        node("reading-map-1-18").assertIsDisplayed()
        node("reading-map-19-21").assertIsDisplayed()
    }

    @Test fun mapAddEditAndDeleteUpdateTheSameHistoryWithConfirmation() = Api35FlowEvidence(rule, "fixture-map").run {
        fun <T> tracedSave(step: String, verify: () -> T): T {
            val control = node("save-reading-record").performScrollTo()
            return observe(step, "save-reading-record", ::fixtureAtlasHistory,
                action = { control.performClick() }, verify = verify)
        }
        openHome("open-atlas")
        inReading("book-reading-map").performClick()
        node("reading-map-1-32").assertIsDisplayed()
        node("reading-map-33-200").assertIsDisplayed()
        rule.onAllNodesWithText("Не подтверждено").assertCountEquals(2)
        click("reading-map-mark")
        node("reading-record-page").assertDoesNotExist()
        set("reading-record-first", "35")
        set("reading-record-last", "30")
        tracedSave("invalid-range") {
            text("Последняя страница должна быть не раньше первой").assertExists()
        }
        set("reading-record-last", "44")
        tracedSave("covered-range") {
            text("Этот диапазон уже подтверждён").assertExists()
        }

        set("reading-record-first", "30")
        set("reading-record-last", "35")
        set("reading-record-date", "18.05.2020")
        tracedSave("add-range") {
            node("reading-map-30-200").assertIsDisplayed()
        }
        back()

        inReading("book-history-2020-05-18").performClick()
        node("reading-record-detail-range").assertTextEquals("Страницы 30–35").assertIsDisplayed()
        text("Вклад записи недоступен в демонстрации").assertExists()
        click("edit-reading-record")
        node("reading-record-first").assertTextContains("30")
        node("reading-record-last").assertTextContains("35")
        set("reading-record-date", "19.05.2020")
        set("reading-record-first", "20")
        set("reading-record-last", "32")
        tracedSave("edit-range") { inReading("book-history-2020-05-19") }.performClick()
        node("reading-record-detail-range").assertTextEquals("Страницы 20–32").assertIsDisplayed()
        click("delete-reading-record")
        text("Отмена").performClick()
        node("reading-record-detail-range").assertTextEquals("Страницы 20–32").assertIsDisplayed()
        click("delete-reading-record")
        text("Удалить запись").performClick()

        inReading("book-reading-map").performClick()
        node("reading-map-1-32").assertIsDisplayed()
        node("reading-map-33-200").assertIsDisplayed()
        back()
        inReading("book-history-2026-11-18").assertIsDisplayed()
        node("book-history-2020-05-19").assertDoesNotExist()
    }

    private fun fixtureAtlasHistory(): String {
        val activity = rule.activity
        return rule.runOnUiThread {
            val models = ViewModelProvider(activity)
            val demo = models[ReadingDemoViewModel::class.java].state.value
            val library = models[LibraryViewModel::class.java].state.value
            val atlas = AnalyticsDemo.edition(demo, library, BookId("atlas")) ?: return@runOnUiThread "fixture atlas absent"
            val records = atlas.readingCycles().flatMap { cycle ->
                cycle.history.filter { it.date.year == 2020 }.map { entry ->
                    "date=${entry.date} pages=${entry.range.first}–${entry.range.last}"
                }
            }
            "fixture atlas 2020 history=$records"
        }
    }

    @Test fun exactPickerAndDraftSurviveActivityRecreationAndBackDiscardsDraft() {
        openHome("record-coast")
        set("reading-record-page", "33")
        click("reading-record-calendar")
        node("reading-record-picker-calendar-year").performScrollTo().assertIsDisplayed()
        pressBack()
        node("reading-record-page").assertTextContains("33")
        rule.activityRule.scenario.recreate()
        node("reading-record-page").assertTextContains("33")
        click("reading-record-calendar")
        node("reading-record-picker-calendar-year").performScrollTo().performTextReplacement("2020")
        click("reading-record-picker-day-1")
        val month = LocalDate.now().monthValue
        node("reading-record-date").assertTextContains("01.${month.toString().padStart(2, '0')}.2020")
        back()
        openHome("record-coast")
        node("reading-record-page").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test fun mapUsesSelectedArchivedCycleAndOffersNoNewRecord() {
        openHome("open-atlas")
        inReading("book-cycle-picker").performClick()
        node("select-cycle-1").performClick()
        inReading("book-reading-map").performClick()
        text("Анна Северная · Цикл 1").assertIsDisplayed()
        node("reading-map-mark").assertDoesNotExist()
        node("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 0")
        back()
        inReading("book-cycle-picker").assertTextEquals("Цикл 1")
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun text(label: String, unmerged: Boolean = false) = rule.onNodeWithText(label, useUnmergedTree = unmerged)
    private fun click(tag: String) { node(tag).performScrollTo().performClick() }
    private fun set(tag: String, value: String) { node(tag).performScrollTo().performTextReplacement(value) }
    private fun inReading(tag: String): SemanticsNodeInteraction {
        node("book-content-reading").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }
    private fun openHome(tag: String) {
        node("reading-feed").performScrollToNode(hasTestTag(tag))
        node(tag).performClick()
    }
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
}
