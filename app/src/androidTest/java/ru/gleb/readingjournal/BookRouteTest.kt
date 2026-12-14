package ru.gleb.readingjournal

import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.BookInformation
import ru.gleb.readingjournal.app.BookReading
import ru.gleb.readingjournal.app.BookStatistics
import ru.gleb.readingjournal.app.EditBook
import ru.gleb.readingjournal.app.JournalApp
import ru.gleb.readingjournal.app.openBook
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.StatisticsDestination

class BookRouteTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController
    private val demo = ReadingDemoViewModel(androidx.lifecycle.SavedStateHandle())

    private fun start() = rule.setContent {
        val controller = rememberNavController()
        JournalApp(demo = demo, nav = controller)
        SideEffect { nav = controller }
    }

    @Test fun statisticsRouteOpensTheRequestedIdAndReturnsToTheSameSourceEntry() {
        start()
        val source = rule.runOnIdle {
            nav.navigate(StatisticsDestination.DYNAMICS.route)
            checkNotNull(nav.currentBackStackEntry)
        }
        rule.onNodeWithText("Динамика чтения").assertIsDisplayed()
        rule.runOnIdle { nav.openBook(BookStatistics(BookId("library-8"))) }
        rule.onNodeWithTag("book-details-library-8").assertIsDisplayed()
        rule.onNodeWithTag("book-tab-statistics").assertIsSelected()
        rule.onNodeWithTag("book-back").performClick()
        rule.onNodeWithText("Динамика чтения").assertIsDisplayed()
        rule.runOnIdle { assertSame(source, nav.currentBackStackEntry) }
    }

    @Test fun anUnknownOrBlankIdKeepsThePreviousScreenUsable() {
        start()
        rule.runOnIdle { nav.openBook(BookReading(BookId("missing/%book"))) }
        rule.onNodeWithTag("reading-feed").assertIsDisplayed()
        rule.runOnIdle { nav.openBook(BookStatistics(BookId(" "))) }
        rule.onNodeWithTag("reading-feed").assertIsDisplayed()
        rule.onNodeWithTag("open-atlas").assertHasClickAction()
        rule.runOnIdle { nav.openBook(BookReading(BookId("atlas"))) }
        rule.onNodeWithTag("book-tab-notes").performClick().assertIsSelected()
        rule.runOnIdle { nav.openBook(BookReading(BookId("another/missing"))) }
        rule.onNodeWithTag("book-details-atlas").assertIsDisplayed()
        rule.onNodeWithTag("book-tab-notes").assertIsSelected()
        val visit = rule.runOnIdle { checkNotNull(nav.currentBackStackEntry) }
        val missing = BookId("missing/%book")
        for (destination in listOf(BookInformation(missing), EditBook(missing), EditBook(BookId(" ")))) {
            rule.runOnIdle { nav.openBook(destination) }
            rule.onNodeWithTag("book-info").assertDoesNotExist()
            rule.onNodeWithTag("book-form").assertDoesNotExist()
            rule.onNodeWithTag("book-tab-notes").assertIsSelected()
            rule.runOnIdle { assertSame(visit, nav.currentBackStackEntry) }
        }
    }

    @Test fun exhaustedCycleAndUnknownProgressStayDistinctFromZero() {
        start()
        rule.runOnIdle { nav.openBook(BookReading(BookId("library-2"))) }
        rule.onNodeWithTag("book-progress-label").assertTextEquals("0 из 243 стр. — 0%")
        rule.onNodeWithTag("book-back").performClick()
        rule.runOnIdle { demo.onAction(DemoAction.SelectScenario(DemoScenario.UNKNOWN_PROGRESS)) }
        rule.onNodeWithText("Тетрадь северного ветра").assertIsDisplayed()
        rule.runOnIdle { nav.openBook(BookReading(BookId("unknown-progress"))) }
        rule.onNodeWithTag("book-progress-label").assertTextEquals("Достигнутый рубеж неизвестен")
        rule.onNodeWithTag("book-progress-track").assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.ProgressBarRangeInfo),
        )
        rule.onNodeWithTag("book-back").performClick()
        rule.runOnIdle { nav.openBook(BookReading(BookId("library-9"))) }
        rule.onNodeWithText("Читаю").assertExists()
        rule.onNodeWithTag("book-progress-label").assertTextContains("100%", substring = true)
    }
}
