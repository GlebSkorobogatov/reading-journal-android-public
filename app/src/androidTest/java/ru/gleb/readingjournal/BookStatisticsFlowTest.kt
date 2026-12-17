package ru.gleb.readingjournal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity

class BookStatisticsFlowTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun comparisonOpensTheTypedBookAndReturnsWithThePreviousContext() {
        rule.onNodeWithContentDescription("Статистика").performClick()
        node("period-NEXT").performClick()
        node("overview-ReadingDynamics").performScrollTo().performClick()
        node("group-WEEK").performClick()
        node("chart-previous").performClick()
        node("page-ReadingDynamics").performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, 150f)) }
        val comparison = node("comparison-atlas").performScrollTo()
        val offset = vertical("page-ReadingDynamics")
        assertTrue(offset > 0)
        comparison.performClick()
        node("statistics-atlas").performScrollTo().performClick()
        node("book-details-atlas").assertIsDisplayed()
        node("book-tab-statistics").assertIsSelected()
        node("chrome-tabs").assertDoesNotExist()
        at("book-statistics-pages").assertTextEquals("Подтверждённые страницы · Не менее 168 стр.")
        at("book-statistics-progress").assertTextContains("200 из 300 стр. — 67%", substring = true)
        back()

        comparison.assertIsDisplayed()
        assertEquals(offset, vertical("page-ReadingDynamics"), 1f)
        node("group-WEEK").assertIsSelected()
        node("chart-next").assertIsEnabled()
        node("analytics-period").assertTextEquals("Период обзора: 30 дней")
    }

    @Test fun oneCycleChangesStatisticsAndPreservesReadingAndNotesAcrossRecreation() {
        openActive("atlas")
        tab("statistics").performClick()
        at("book-statistics-all").assertIsSelected()
        selectCycle(1)
        at("book-statistics-selection").assertTextEquals("Цикл 1 · Историческое завершение")
        node("book-progress-label").assertTextEquals("Достигнутый рубеж неизвестен")
        at("book-statistics-pages").assertTextContains("— · нет сведений", substring = true)
        at("chart-empty").assertTextEquals("Нет сохранившихся записей с точной датой.")
        at("book-statistics-cycle-1").assertIsDisplayed()
        rule.onNodeWithText("Завершение · 2025 г.").assertExists()
        at("book-statistics-coverage").assertIsDisplayed()
        rule.onNodeWithText("Циклы с записями чтения · 0 из 1").assertExists()
        rule.activityRule.scenario.recreate()
        tab("statistics").assertIsSelected()
        at("book-statistics-one").assertIsSelected()
        at("book-statistics-selection").assertTextContains("Цикл 1", substring = true)

        tab("notes").performClick().assertIsSelected()
        node("book-content-notes").performScrollToNode(hasTestTag("note-text-atlas:QUOTE:quote"))
        node("note-text-atlas:QUOTE:quote").assertIsDisplayed()
        tab("reading").performClick().assertIsSelected()
        node("book-content-reading").performScrollToNode(hasTestTag("record-book-cycle"))
        node("record-book-cycle").assertHasClickAction()
        tab("statistics").performClick()
        selectCycle(2)
        at("book-statistics-pages").assertTextEquals("Подтверждённые страницы · 168 стр.")
        at("book-statistics-records").assertTextEquals("Записи чтения · 14")
    }

    @Test fun chartsMapAndCoverageStayReachableOnTheLongBookTab() {
        openActive("atlas")
        tab("statistics").performClick()
        selectCycle(2)
        val expandedCover = node("book-cover").fetchSemanticsNode().boundsInRoot.width
        node("book-content-statistics").performTouchInput { swipeUp(durationMillis = 500) }
        assertTrue(node("book-cover").fetchSemanticsNode().boundsInRoot.width < expandedCover)
        at("reading-chart").performTouchInput {
            val distance = Offset(width * .2f, 0f)
            swipe(center + distance, center - distance, durationMillis = 500)
        }
        tab("statistics").assertIsSelected()
        val chart = node("reading-chart").fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(chart.value() > 0f)
        node("chart-bar-6").performScrollTo().performClick()
        node("details-pages").assertTextContains("12 стр.", substring = true)
        node("entry-atlas-atlas-2-0").assertExists()
        node("statistics-atlas").assertDoesNotExist()
        pressBack()

        at("heatmap-scroll").performScrollToIndex(46)
        node("heat-2026-11-17").assertContentDescriptionContains("12 стр., уровень 2", substring = true)
            .performScrollTo().performClick()
        node("entry-atlas-atlas-2-1").assertExists()
        rule.onNodeWithText("Страницы 177–192").assertExists()
        rule.onNodeWithText("Новых · 12 стр.").assertExists()
        pressBack()
        at("book-statistics-map-2").assertIsDisplayed()
        at("reading-map-33-200")
        rule.onNode(hasText("Прочитано") and hasAnyAncestor(hasTestTag("reading-map-33-200")))
            .assertIsDisplayed()
        at("reading-map-201-300")
        rule.onNode(hasText("Не подтверждено") and hasAnyAncestor(hasTestTag("reading-map-201-300")))
            .assertIsDisplayed()
        at("book-statistics-coverage").assertIsDisplayed()
        rule.onNodeWithText("Циклы с записями чтения · 1 из 1").assertExists()
    }

    @Test fun libraryShowsCompletedAndAbsentCyclesSeparately() {
        openFromLibrary("library-3")
        tab("statistics").performClick()
        at("book-statistics-completed").assertTextEquals("Завершённые прочтения · 1")
        at("book-statistics-cycle-1").assertIsDisplayed()
        rule.onNodeWithText("Отзыв · Больше всего запомнились главы о том, как город живёт рядом с рекой.")
            .assertExists()
        back()
        node("library-scroll").performScrollToNode(hasTestTag("library-book-library-2"))
        node("library-book-library-2").performClick()
        tab("reading").assertIsSelected()
        tab("statistics").performClick()
        at("book-statistics-pages").assertTextContains("— · нет сведений", substring = true)
        at("chart-empty").assertTextEquals("У книги пока нет циклов чтения.")
        at("book-statistics-coverage").assertIsDisplayed()
        at("book-statistics-one").assertIsNotEnabled()
    }

    @Test fun confirmedZeroAndMixedArchiveCoverageKeepTheirOwnLabels() {
        openActive("coast")
        tab("statistics").performClick()
        at("book-statistics-pages").assertTextEquals("Подтверждённые страницы · 0 стр.")
        at("book-statistics-records").assertTextEquals("Записи чтения · 0")
        at("chart-empty").assertTextEquals("Записей чтения пока нет.")
        back()
        openFromLibrary("library-1")
        tab("statistics").performClick()
        at("book-statistics-pages").assertTextEquals("Подтверждённые страницы · Не менее 56 стр.")
        at("book-statistics-map-2").assertIsDisplayed()
        at("book-statistics-cycle-2").assertIsDisplayed()
        rule.onNodeWithText("Завершение · Ноябрь 2025 г.").assertExists()
        rule.onNodeWithText("Оценка · 4,5").assertExists()
        at("book-statistics-coverage").assertIsDisplayed()
        rule.onNodeWithText("Циклы с записями чтения · 2 из 3").assertExists()
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun tab(tab: String) = node("book-tab-$tab")
    private fun at(tag: String): SemanticsNodeInteraction {
        node("book-content-statistics").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }

    private fun selectCycle(number: Int) {
        at("book-statistics-one").performClick()
        node("select-cycle-$number").performScrollTo().performClick()
    }

    private fun openActive(id: String) {
        node("reading-feed").performScrollToNode(hasTestTag("open-$id"))
        node("open-$id").performClick()
    }

    private fun openFromLibrary(id: String) {
        rule.onNodeWithContentDescription("Библиотека").performClick()
        node("library-scroll").performScrollToNode(hasTestTag("library-book-$id"))
        node("library-book-$id").performClick()
        tab("reading").assertIsSelected()
    }

    private fun vertical(tag: String) =
        node(tag).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
}
