package ru.gleb.readingjournal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import ru.gleb.readingjournal.ui.overview.BookId

@RunWith(AndroidJUnit4::class)
class BookReadingCyclesTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun bothEntryPointsReachTheSameCurrentCycleAndBackKeepsTheBook() {
        rule.onNodeWithTag("record-atlas").performScrollTo().performClick()
        node("record-destination-atlas-atlas-2").assertIsDisplayed()
        back()
        openAtlas()
        inReading("record-book-cycle").performClick()
        node("record-destination-atlas-atlas-2").assertIsDisplayed()
        back()
        node("book-details-atlas").assertIsDisplayed()
        node("book-tab-reading").assertIsSelected()
    }

    @Test fun postponementCanBeCancelledAndTheSameEditionCanResumeFromTheLibrary() {
        openAtlas()
        inReading("book-cycle-postpone").performClick()
        rule.onNodeWithText("Отложить?").assertIsDisplayed()
        rule.onNodeWithText("Отмена").performClick()
        inReading("record-book-cycle").assertIsDisplayed()

        inReading("book-cycle-postpone").performClick()
        confirm()
        inReading("book-cycle-continue").assertIsDisplayed()
        node("record-book-cycle").assertDoesNotExist()
        back()
        rule.onNodeWithTag("record-atlas").assertDoesNotExist()
        rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
        node("library-scroll").performScrollToNode(hasTestTag("library-book-atlas"))
        node("library-book-atlas").performClick()
        node("book-details-atlas").assertIsDisplayed()
        inReading("book-cycle-continue").performClick()
        confirm()
        inReading("record-book-cycle").performClick()
        node("record-destination-atlas-atlas-2").assertIsDisplayed()
    }

    @Test fun completeAndRereadPreserveTheOldCycleAndStartTheNewRecordAtZero() {
        openAtlas()
        inReading("book-cycle-complete").performClick()
        rule.onNodeWithText("Завершить прочтение?").assertIsDisplayed()
        pressBack()
        inReading("record-book-cycle").assertIsDisplayed()
        inReading("book-cycle-complete").performClick()
        confirm()
        node("reading-completion").assertIsDisplayed()
        rule.onNodeWithText("Подтверждённые страницы · 168").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Записи чтения · 14").assertIsDisplayed()
        node("close-reading-completion").performScrollTo().performClick()

        inReading("book-cycle-reread").performClick()
        confirm()
        node("book-progress-label").assertTextEquals("0 из 300 стр. — 0%")
        inReading("book-cycle-picker").performClick()
        node("select-cycle-2").performScrollTo().performClick()
        node("record-book-cycle").assertDoesNotExist()
        val overlap = inReading("book-history-2026-11-17")
        overlap.assertIsDisplayed()
        rule.onNode(hasText("Страницы 177–192") and hasAnyAncestor(hasTestTag("book-history-2026-11-17")), useUnmergedTree = true)
            .assertIsDisplayed()
        rule.onNode(hasContentDescription("Подтверждено 12 страниц") and
            hasAnyAncestor(hasTestTag("book-history-2026-11-17")), useUnmergedTree = true).assertIsDisplayed()
        node("book-tab-statistics").performClick()
        node("book-content-statistics").performScrollToNode(hasTestTag("book-statistics-one"))
        node("book-statistics-one").performClick()
        node("select-cycle-2").performClick()
        node("book-content-statistics").performScrollToNode(hasTestTag("book-statistics-pages"))
        node("book-statistics-pages").assertTextEquals("Подтверждённые страницы · 168 стр.").assertIsDisplayed()
        node("book-tab-reading").performClick()
        inReading("book-cycle-picker").performClick()
        node("select-cycle-3").performClick()
        inReading("record-book-cycle").performClick()
        node("record-destination-atlas-atlas-3").assertIsDisplayed()
    }

    @Test fun libraryBookCanResumeInPlaceAndUsesTheSameRecordFromTheRoot() {
        rule.onNode(hasContentDescription("Библиотека") and hasClickAction()).performClick()
        node("library-scroll").performScrollToNode(hasTestTag("library-book-library-4"))
        node("library-book-library-4").performClick()
        inReading("book-cycle-continue").performClick()
        confirm()
        inReading("record-book-cycle").performClick()
        node("record-destination-library-4-library-4-3").assertIsDisplayed()
        back()
        back()
        rule.onNode(hasContentDescription("Читаю сейчас") and hasClickAction()).performClick()
        node("reading-feed").performScrollToNode(hasTestTag("record-library-4"))
        node("record-library-4").performClick()
        node("record-destination-library-4-library-4-3").assertIsDisplayed()
    }

    @Test fun changingAnArchivedCyclesYearKeepsTheSameSelectionAndEmptyHistory() {
        openAtlas()
        inReading("book-cycle-picker").performClick()
        node("select-cycle-1").performClick()
        inReading("book-cycle-picker").assertTextEquals("Цикл 1")
        val reading = node("book-content-reading")
        reading.performScrollToNode(hasText("Завершение · 2025 г."))
        rule.onNodeWithText("Завершение · 2025 г.").assertIsDisplayed()

        inReading("book-cycle-dates").performClick()
        node("start-YEAR").performScrollTo().performClick()
        node("start-year").performScrollTo().performTextReplacement("2024")
        rule.withSaveFailureEvidence("archived dates", hasTestTag("book-content-reading") or
            hasTestTag("book-cycle-picker") or hasTestTag("save-cycle-dates") or hasTestTag("start-year") or
            hasText("Начало ·", substring = true) or hasText("Завершение ·", substring = true), model = {
            rule.runOnUiThread {
                val editions = ViewModelProvider(rule.activity)[LibraryViewModel::class.java].state.value.editions
                val published = editions[BookId("atlas")]?.earlierCycles?.map { cycle ->
                    "${cycle.id.value} ${cycle.start.label}–${cycle.end.label} records=${cycle.history.size}"
                }
                "published archive=$published"
            }
        }) {
            rule.onNodeWithText("Сохранить даты").performScrollTo().performClick()
            node("book-details-atlas").assertIsDisplayed()
            inReading("book-cycle-picker").assertTextEquals("Цикл 1")
            reading.performScrollToNode(hasText("Начало · 2024 г."))
            rule.onNodeWithText("Начало · 2024 г.").assertIsDisplayed()
            val missingHistory = hasText("Сведения о подтверждённых страницах не сохранились")
            reading.performScrollToNode(missingHistory)
            rule.onNode(missingHistory and hasAnyAncestor(hasTestTag("book-content-reading"))).assertIsDisplayed()
        }
        node("book-information").performClick()
        back()
        inReading("book-cycle-picker").assertTextEquals("Цикл 1")
    }

    private fun openAtlas() {
        node("reading-feed").performScrollToNode(hasTestTag("open-atlas"))
        node("open-atlas").performClick()
    }
    private fun confirm() = node("confirm-cycle-action").performScrollTo().performClick()
    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun inReading(tag: String): SemanticsNodeInteraction {
        node("book-content-reading").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
}
