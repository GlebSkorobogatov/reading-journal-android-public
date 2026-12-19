package ru.gleb.readingjournal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PreviousPagesIntegrationTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun click(tag: String) = node(tag).performScrollTo().performClick()
    private fun set(tag: String, value: String) = node(tag).performScrollTo().performTextReplacement(value)
    private fun state() = rule.runOnIdle {
        ViewModelProvider(rule.activity)[LibraryViewModel::class.java].state.value
    }

    private fun add(status: ReadingStatus) {
        rule.onNodeWithContentDescription("Добавить книгу").performClick()
        set("form-title", "Огни на реке")
        set("form-author", "Анна Северная")
        set("form-pages", "500")
        set("form-initial", "180")
        click("status-${status.name}")
        click("form-save")
        rule.onNodeWithText("Указать страницы").performScrollTo().performClick()
        node("placeholder-content").assertDoesNotExist()
        assertNull(state().rangeOffer)
    }

    @Test fun previousRangeRequiresExplicitSaveOnTheOfferedEditionAndAnExactDay() {
        rule.onNodeWithContentDescription("Библиотека").performClick()
        add(ReadingStatus.READING)
        node("record-destination-demo-1-demo-1-1").assertIsDisplayed()
        click("cancel-reading-record")
        node("library-search").assertIsDisplayed()
        assertTrue(state().editions.values.single().details.history.isEmpty())

        add(ReadingStatus.READING)
        node("record-destination-demo-2-demo-2-1").assertIsDisplayed()
        set("reading-record-first", "5")
        set("reading-record-last", "12")
        set("reading-record-date", "11.2025")
        click("save-reading-record")
        rule.onNodeWithText("Введите точную дату в формате ДД.ММ.ГГГГ").assertExists()
        assertTrue(state().editions.values.all { it.details.history.isEmpty() })
        rule.activityRule.scenario.recreate()
        node("reading-record-first").assertTextContains("5")
        set("reading-record-date", "15.11.2025")
        click("save-reading-record")
        node("library-search").assertIsDisplayed()
        val books = state().editions.values.map { it.details }.associateBy { it.id.value }
        assertTrue(books.getValue("demo-1").history.isEmpty())
        val book = books.getValue("demo-2")
        assertEquals(180, book.progress.reached)
        val record = book.history.single()
        assertEquals(5..12, record.range)
        assertEquals(LocalDate.of(2025, 11, 15), record.date)
        rule.onNodeWithText("Указать уже прочитанные страницы?").assertDoesNotExist()
    }

    @Test fun inactiveOffersExplainTheRestrictionWithoutCreatingARecordOrChangingStatus() {
        rule.onNodeWithContentDescription("Библиотека").performClick()
        for (status in listOf(ReadingStatus.DEFERRED, ReadingStatus.COMPLETE, ReadingStatus.WANTED)) {
            rule.withSaveFailureEvidence("inactive previous pages status=$status", bookFormSaveNodes, model = {
                val fixture = state()
                val editions = fixture.editions.values.map {
                    "${it.id.value} ${it.details.status} initial=${it.draft.initial} records=${it.details.history.size}"
                }
                "offer=${fixture.rangeOffer} fixtureEditions=$editions"
            }) {
                add(status)
            }
            rule.onNodeWithText("Страницы не добавлены").assertIsDisplayed()
            node("save-reading-record").assertDoesNotExist()
            rule.onNodeWithText("Закрыть").performClick()
            node("library-search").assertIsDisplayed()
            val book = state().editions.values.single { it.details.status == status }.details
            assertEquals(180, book.progress.reached)
            assertTrue(book.history.isEmpty())
        }
    }
}
