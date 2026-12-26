package ru.gleb.readingjournal

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.demo.DemoAction
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoViewModel

@RunWith(AndroidJUnit4::class)
class AchievementsFlowTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun click(tag: String) = node(tag).performScrollTo().performClick()
    private fun press(label: String) = rule.onNodeWithText(label).performScrollTo().performClick()
    private fun set(tag: String, text: String) = node(tag).performScrollTo().performTextReplacement(text)
    private fun offset(tag: String) = node(tag).fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun overview(scenario: DemoScenario = DemoScenario.MULTIPLE) {
        rule.runOnIdle {
            ViewModelProvider(rule.activity)[ReadingDemoViewModel::class.java].onAction(DemoAction.SelectScenario(scenario))
        }
        rule.onNodeWithContentDescription("Статистика").performClick()
    }
    private fun back() = rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun close() = press("Закрыть панель")

    @Test fun onlyXpEntryRetainsOverviewAndSheetRestoresCollectionAfterRecreation() {
        overview()
        click("period-NEXT")
        node("xp-card").performScrollTo()
        val initial = offset("statistics-feed")
        node("xp-card").performClick()
        node("page-Achievements").assertIsDisplayed()
        node("chrome-tabs").assertDoesNotExist()
        node("placeholder-content").assertDoesNotExist()
        node("achievement-total").assertTextEquals("2 620 XP")
        click("achievement-sources")
        node("source-PAGES").assertTextContains("30 дней · 320 XP")
        node("source-FINISH").assertTextContains("Всё время · 500 XP")
        node("source-STAGES").assertTextContains("Всё время · 325 XP")
        node("source-PERSONAL").assertTextContains("Всё время · 0 XP")
        close()
        node("achievement-mine-2").performScrollTo()
        val scroll = offset("page-Achievements")
        assertTrue(scroll > 0)
        node("achievement-completed_cycles").performClick()
        node("stage-completed_cycles-II").assertTextContains("Получено · 22 ноября 2026 г.")
        rule.activityRule.scenario.recreate()
        node("stage-completed_cycles-III").assertTextContains("Не получено")
        pressBack()
        node("stage-completed_cycles-III").assertDoesNotExist()
        assertEquals(scroll, offset("page-Achievements"), 1f)
        back()
        node("selected-period").assertTextEquals("30 дней")
        node("chrome-tabs").assertIsDisplayed()
        assertEquals(initial, offset("statistics-feed"), 1f)
    }

    @Test fun allFiveTiersHaveConditionsDatesOnlyWhenEarnedAndExactBonuses() {
        overview()
        click("xp-card")
        val expected = mapOf(
            "streak" to listOf("3 дня", "7 дней", "14 дней", "30 дней", "100 дней"),
            "reading_pages" to listOf("100 страниц", "1 000 страниц", "3 000 страниц", "10 000 страниц", "30 000 страниц"),
            "completed_cycles" to listOf("1 прочтение", "5 прочтений", "10 прочтений", "25 прочтений", "50 прочтений"),
        )
        for ((key, limits) in expected) {
            val tag = "achievement-$key"
            node(tag).assertHasClickAction().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val progress = rule.onNodeWithTag("progress-$key", true).fetchSemanticsNode()
                .config[SemanticsProperties.ProgressBarRangeInfo]
            assertTrue(progress.current > 0f && progress.current < 1f)
            click(tag)
            for ((i, tier) in listOf("I", "II", "III", "IV", "V").withIndex()) {
                val bonus = listOf(25, 50, 100, 150, 200)[i]
                val row = node("stage-$key-$tier").performScrollTo().assertIsDisplayed()
                row.assertTextContains("$tier · ${limits[i]} · +$bonus XP")
                if (i < (if (key == "streak") 3 else 2)) {
                    row.assertTextContains("Получено · ", substring = true)
                } else row.assertTextContains("Не получено")
            }
            node("stage-$key-VI").assertDoesNotExist()
            close()
        }
    }

    @Test fun unknownHasAnExplanationNoNumericRangeAndNoInventedDate() {
        overview(DemoScenario.HISTORICAL)
        click("xp-card")
        node("achievement-total").assertTextEquals("0 XP")
        val track = rule.onNodeWithTag("progress-reading_pages", true).fetchSemanticsNode().config
        assertFalse(track.contains(SemanticsProperties.ProgressBarRangeInfo))
        assertTrue(track[SemanticsProperties.StateDescription].contains("неизвестно"))
        click("achievement-reading_pages")
        node("stage-reading_pages-I").assertTextEquals("I · 100 страниц · +25 XP", "— · неизвестно")
        close()
        click("achievement-history")
        rule.onNodeWithText("Наград пока нет").assertIsDisplayed()
    }

    @Test fun masteryShowsAllRanksWithCompletedCardsLastAndNoSixthTier() {
        overview(DemoScenario.LONG_TEXT)
        click("xp-card")
        click("achievement-ranks")
        node("rank-20").performScrollTo().assertTextContains("Хранитель знаний").assertIsDisplayed()
        node("rank-30").assertTextContains("Уровень 30 · 26 100 XP")
        node("rank-60").assertTextContains("Мудрец IV").assertTextContains("Ваше звание")
        node("rank-70").assertTextContains("Мудрец V")
        close()
        node("achievement-reading_pages").assertTextContains("Все ступени получены")
        click("achievement-reading_pages")
        node("stage-reading_pages-V").performScrollTo().assertTextContains("Получено · 1 января 2025 г.")
        node("stage-reading_pages-VI").assertDoesNotExist()
    }

    @Test fun createAndRestoreValidatedDraftWithoutPeriodOrAutomaticReceipt() {
        overview(DemoScenario.EMPTY)
        click("xp-card")
        click("personal-create")
        node("personal-save").assertIsNotEnabled()
        set("personal-title", "Читаю на двух языках")
        set("personal-condition", "Прочитать рассказ в оригинале и в переводе")
        for (invalid in listOf("-1", "601", "0.5")) {
            set("personal-points", invalid)
            node("personal-save").assertIsNotEnabled()
            rule.onNodeWithText("Целое число от 0 до 600").assertExists()
        }
        set("personal-points", "0")
        node("personal-save").assertIsEnabled()
        set("personal-points", "600")
        click("icon-MOON")
        click("accent-AMBER")
        rule.activityRule.scenario.recreate()
        node("icon-MOON").assertIsSelected()
        node("accent-AMBER").assertIsSelected()
        click("personal-save")
        node("achievement-mine-1").assertTextContains("Читаю на двух языках").assertTextContains("Не получено")
        node("achievement-total").assertTextEquals("0 XP")
        click("achievement-mine-1")
        click("personal-receive")
        press("Назад")
        close()
        node("achievement-total").assertTextEquals("0 XP")
        click("achievement-mine-1")
        click("personal-receive")
        press("Подтвердить")
        node("achievement-total").assertTextEquals("600 XP")
        back()
        rule.onNodeWithTag("xp-total", true).assertTextEquals("600 XP")
        node("xp-card").assertTextContains("Уровень 3 · Искатель")
    }

    @Test fun editKeptReceiptRevokeReissueDeleteAndAddressDeletedReceipt() {
        overview()
        click("xp-card")
        val card = "achievement-mine-1"
        click(card)
        click("personal-receive")
        press("Подтвердить")
        node("achievement-total").assertTextEquals("2 770 XP")
        click(card)
        node("personal-receive").assertDoesNotExist()
        click("personal-edit")
        set("personal-points", "200")
        click("personal-save")
        node(card).assertTextContains("Моё · 200 XP").assertTextContains("Получено · 23 ноября 2026 г. · +150 XP")
        click(card)
        click("personal-revoke")
        press("Отменить награду")
        node("achievement-total").assertTextEquals("2 620 XP")
        click(card)
        click("personal-receive")
        press("Подтвердить")
        click(card)
        click("personal-delete")
        rule.onNodeWithText("Уже полученные XP сохранятся", substring = true).assertExists()
        press("Удалить карточку")
        node(card).assertDoesNotExist()
        node("achievement-total").assertTextEquals("2 820 XP")
        node("achievement-level").performScrollTo()
        click("achievement-history")
        rule.onNodeWithText("Моё · карточка удалена").assertExists()
        node("revoke-mine-1").assertTextContains("Отменить ошибочную награду №1")
        click("revoke-mine-1")
        rule.onNodeWithText("Награда №1 от 23 ноября 2026 г.", substring = true).assertExists()
        press("Оставить")
        node("revoke-mine-1").assertExists()
        click("revoke-mine-1")
        press("Отменить награду")
        node("achievement-total").assertTextEquals("2 620 XP")
        node("achievement-mine-2").assertTextContains("Получено · 10 ноября 2026 г. · +0 XP")
    }
}
