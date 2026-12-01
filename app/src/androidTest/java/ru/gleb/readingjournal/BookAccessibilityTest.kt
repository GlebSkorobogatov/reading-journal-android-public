package ru.gleb.readingjournal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.ui.book.*
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.designsystem.LocalJournalDark
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryScenario

class BookAccessibilityTest {
    @get:Rule val rule = createComposeRule(ComposeUiTestConfig(effectContext = object : MotionDurationScale {
        override val scaleFactor = 0f
    }))

    private val source = LibraryFixtures.books(LibraryScenario.MANY)
    private val book = checkNotNull(findBookDetails(source[5].id, source, emptyList()))
    private val scale = mutableFloatStateOf(1f)
    private val theme = mutableStateOf(ThemeMode.SYSTEM)

    private fun start() = rule.setContent {
        val density = Density(LocalDensity.current.density, scale.floatValue)
        CompositionLocalProvider(LocalDensity provides density) {
            JournalTheme(theme.value) {
                Box(Modifier.fillMaxSize().testTag("book-theme-${LocalJournalDark.current}")) {
                    BookScreen(book, BookTab.READING, onBack = {}, onInformation = {})
                }
            }
        }
    }

    @Test fun fullTitleAndActionsStayAccessibleInAllThemesAndLargeCompactLayout() {
        start()
        for ((mode, tag) in listOf(ThemeMode.LIGHT to "book-theme-false", ThemeMode.DARK to "book-theme-true")) {
            rule.runOnIdle { theme.value = mode }
            rule.onNodeWithTag(tag).assertIsDisplayed()
            rule.onNodeWithTag("book-title").assertTextEquals(book.title)
        }
        rule.runOnIdle {
            theme.value = ThemeMode.SYSTEM
            scale.floatValue = 2f
        }
        rule.onNodeWithTag("book-header").performTouchInput {
            down(center)
            moveBy(Offset(0f, -210.dp.toPx()), delayMillis = 200)
            moveBy(Offset(0f, -1f), delayMillis = 400)
            up()
        }
        val cover = rule.onNodeWithTag("book-cover").fetchSemanticsNode().boundsInWindow
        val progress = rule.onNodeWithTag("book-progress-label").fetchSemanticsNode().boundsInWindow
        assertTrue("At large font scale the progress starts below the miniature", progress.top >= cover.bottom)
        rule.onNodeWithTag("book-title").assertTextEquals(book.title)
        rule.onNodeWithTag("book-information").assertHasClickAction()
        rule.onNodeWithTag("book-tab-statistics").assertTextEquals("Статистика").performClick().assertIsSelected()
    }

    @Test fun zeroMotionFinishesTheHeaderAndTabWithoutAnIntermediateRestState() {
        start()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("book-header").performTouchInput {
                down(center)
                moveBy(Offset(0f, -190.dp.toPx()), delayMillis = 100)
                moveBy(Offset(0f, -1f), delayMillis = 400)
                up()
            }
            repeat(3) { rule.mainClock.advanceTimeByFrame() }
            rule.onNodeWithTag("book-cover").assertWidthIsEqualTo(40.dp)
            rule.onNodeWithTag("book-tab-statistics").performClick()
            repeat(3) { rule.mainClock.advanceTimeByFrame() }
            rule.onNodeWithTag("book-tab-statistics").assertIsSelected()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }
}
