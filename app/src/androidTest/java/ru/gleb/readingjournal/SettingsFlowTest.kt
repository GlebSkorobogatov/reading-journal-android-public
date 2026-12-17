package ru.gleb.readingjournal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity
import ru.gleb.readingjournal.app.FixtureShellViewModel
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.ReadingDemoViewModel
import ru.gleb.readingjournal.ui.library.LibraryViewModel

class SettingsFlowTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun themesAndSharedTagsReturnToTheOriginatingRoot() {
        action("Библиотека")
        openSettings()
        for ((theme, dark) in listOf(ThemeMode.DARK to true, ThemeMode.LIGHT to false)) {
            val option = rule.onNode(hasText(theme.label, substring = true) and hasClickAction())
            option.performScrollTo().performClick()
            option.assertIsSelected()
            rule.onNodeWithTag("theme-$dark").assertIsDisplayed()
        }
        val system = rule.onNode(hasText("Системная", substring = true) and hasClickAction())
        system.performScrollTo().performClick().assertIsSelected()
        tap("Управление тегами")
        rule.onNodeWithTag("manage-tags").assertIsDisplayed()
        rule.onNodeWithTag("count-nature").performScrollTo().assertTextEquals("3 книги")
        action("Назад")
        rule.onNodeWithTag("settings-content").assertIsDisplayed()
        action("Назад")
        rule.onNodeWithTag("library-search").assertIsDisplayed()
        action("Теги")
        tap("Управление тегами")
        rule.onNodeWithTag("count-nature").performScrollTo().assertTextEquals("3 книги")
        action("Назад")
        rule.onNodeWithTag("library-search").assertIsDisplayed()
    }

    @Test fun namedZoneIsLockedOrEditableInItsFixtureWithoutChangingThePhoneZone() {
        val systemZone = TimeZone.getDefault().id
        openSettings()
        rule.onNodeWithTag("journal-zone").performScrollTo().assertTextEquals("Москва · Europe/Moscow")
        rule.onNodeWithTag("journal-zone-state").performScrollTo().assertTextEquals("Закреплён")
        rule.onNodeWithText("Изменить пояс").performScrollTo().assertIsNotEnabled()

        selectScenario("История без числа страниц")
        rule.onNodeWithTag("journal-zone-state").performScrollTo().assertTextEquals("Можно изменить")
        tap("Изменить пояс")
        tap("Отмена")
        rule.onNodeWithTag("journal-zone").performScrollTo().assertTextEquals("Москва · Europe/Moscow")
        tap("Изменить пояс")
        tap("Екатеринбург · Asia/Yekaterinburg")
        rule.onNodeWithTag("journal-zone").performScrollTo().assertTextEquals("Екатеринбург · Asia/Yekaterinburg")
        action("Назад")
        openSettings()
        rule.onNodeWithTag("journal-zone").performScrollTo().assertTextEquals("Екатеринбург · Asia/Yekaterinburg")
        selectScenario("Несколько книг")
        rule.onNodeWithTag("journal-zone").performScrollTo().assertTextEquals("Москва · Europe/Moscow")
        rule.onNodeWithText("Изменить пояс").performScrollTo().assertIsNotEnabled()
        assertEquals(systemZone, TimeZone.getDefault().id)
    }

    @Test fun manualExportPresentsSuccessErrorAndCancellationWithoutChangingData() {
        openSettings()
        val before = snapshots()
        rule.onNodeWithText("Любой, у кого есть файл", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("данные дневника без обложек", substring = true).assertIsDisplayed()

        for ((choice, title) in listOf(
            "Показать успех" to "Пример успешного экспорта",
            "Показать ошибку экспорта" to "Пример ошибки экспорта",
            "Отмена" to "Экспорт отменён в демо",
        )) {
            tap("Экспортировать Markdown")
            tap(choice)
            textVisible(title)
            textVisible("Файл не создан.", substring = true)
            tap("Закрыть")
            assertEquals(before, snapshots())
        }
    }

    @Test fun importVerificationFailureAndEarlyCancelNeverReachConfirmation() {
        openSettings()
        val before = snapshots()
        tap("Импортировать Markdown")
        tap("Показать ошибку проверки")
        rule.onNodeWithText("Подтвердить в демо").assertDoesNotExist()
        textVisible("Пример ошибки проверки")
        textVisible("Файл не прочитан. Данные не изменились.", substring = true)
        tap("Закрыть")
        tap("Импортировать Markdown")
        tap("Отмена")
        textVisible("Импорт отменён в демо")
        tap("Закрыть")
        assertEquals(before, snapshots())
    }

    @Test fun compatibleImportRequiresExplicitConfirmationAndBothOutcomesKeepData() {
        openSettings()
        val before = snapshots()
        for ((choice, title) in listOf(
            "Отмена" to "Импорт отменён в демо",
            "Подтвердить в демо" to "Пример успешного восстановления",
        )) {
            tap("Импортировать Markdown")
            tap("Продолжить с совместимым примером")
            textVisible("Подтвердить полную замену?")
            textVisible("полностью заменены текущие данные дневника", substring = true)
            textVisible("Копия не содержит обложек.", substring = true)
            assertEquals(before, snapshots())
            tap(choice)
            textVisible(title)
            textVisible("Файл не прочитан. Данные и настройки дневника не изменились.")
            tap("Закрыть")
            assertEquals(before, snapshots())
        }
    }

    private fun openSettings() = action("Настройки")
    private fun action(label: String) = rule.onNode(hasContentDescription(label) and hasClickAction()).performClick()
    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
    private fun textVisible(text: String, substring: Boolean = false) =
        rule.onNodeWithText(text, substring = substring).performScrollTo().assertIsDisplayed()

    private fun selectScenario(label: String) {
        tap("Наборы демонстрации · debug")
        rule.onNode(hasText(label, substring = true) and hasClickAction()).performScrollTo().performClick()
        action("Назад")
    }

    private fun snapshots() = rule.runOnIdle {
        val models = ViewModelProvider(rule.activity)
        val shell = models[FixtureShellViewModel::class.java]
        listOf(
            models[LibraryViewModel::class.java].state.value,
            models[ReadingDemoViewModel::class.java].state.value,
            shell.state.value,
            shell.demoZone.value,
        )
    }
}
