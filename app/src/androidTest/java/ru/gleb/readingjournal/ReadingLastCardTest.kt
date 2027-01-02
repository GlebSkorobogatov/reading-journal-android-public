package ru.gleb.readingjournal

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity

@RunWith(AndroidJUnit4::class)
class ReadingLastCardTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun scrollingToTheLastBookLeavesItsOpenButtonTappable() {
        val tabs = rule.onNodeWithTag("chrome-tabs")
        val initialTabs = tabs.fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("reading-feed").performScrollToNode(hasTestTag("open-coast"))

        val open = rule.onNodeWithTag("open-coast").assertIsDisplayed()
        val button = open.fetchSemanticsNode().boundsInRoot
        val island = tabs.fetchSemanticsNode().boundsInRoot
        assertEquals(initialTabs, island)
        assertTrue("Open button $button must be above the navigation island $island", button.bottom <= island.top)

        open.performTouchInput { click(center) }
        rule.onNodeWithTag("book-details-coast").assertIsDisplayed()
        rule.onNodeWithTag("book-tab-reading").assertIsSelected()
    }
}
