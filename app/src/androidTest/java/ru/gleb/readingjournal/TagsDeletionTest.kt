package ru.gleb.readingjournal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import ru.gleb.readingjournal.ui.library.LibraryViewModel
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity

@org.junit.runner.RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
class TagsDeletionTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()
    private fun tag(id: String) = rule.onNodeWithTag(id)
    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
    private fun action(text: String) = rule.onNode(hasContentDescription(text) and hasClickAction()).performClick()
    private fun openTags() {
        tag("library-scroll").performScrollToIndex(0)
        val tags = rule.onNode(hasContentDescription("Теги") and hasClickAction()).assertIsDisplayed()
        org.junit.Assert.assertTrue(tags.fetchSemanticsNode().boundsInRoot.top >= tag("chrome-title").fetchSemanticsNode().boundsInRoot.bottom)
        action("Теги")
    }

    private fun openAtlas() {
        action("Библиотека")
        tag("library-scroll").performScrollToNode(hasTestTag("library-book-library-1"))
        tag("library-book-library-1").performClick()
        tag("book-information").performClick()
    }

    @Test fun cancelBackupAndDeleteThenConfirmOnlyThisEdition() {
        openAtlas()
        val model = ViewModelProvider(rule.activity)[LibraryViewModel::class.java]
        val before = model.state.value
        tap("Удалить книгу")
        rule.onNodeWithText("Циклы — 3").assertExists()
        rule.onNodeWithText("Записи чтения — 5").assertExists()
        tap("Создать резервную копию")
        rule.onNodeWithText("Файл не создан.", substring = true).assertExists()
        tap("Отмена")
        rule.runOnIdle { assertEquals(before, model.state.value) }
        tag("info-title").assertTextEquals("Атлас тихих открытий")
        rule.onNodeWithText("Природа · Путешествия · Карты").assertExists()
        tap("Удалить книгу")
        tap("Подтвердить удаление")
        tag("library-count").assertTextEquals("23 книги")
        tag("library-book-library-1").assertDoesNotExist()
        tag("library-book-library-2").assertExists()
    }

    @Test fun selectCreateRenameAndRemoveWithoutLosingBooks() {
        openAtlas()
        action("Редактировать")
        tap("Выбрать теги")
        tag("pick-science").performScrollTo().performClick()
        tag("tag-query").performScrollTo().performTextReplacement("  Новая   тема ")
        tap("Создать «Новая тема»")
        tap("Применить")
        tag("form-save").performScrollTo().performClick()
        rule.onNodeWithText("Новая тема", substring = true).assertExists()
        rule.onNodeWithText("Наука", substring = true).assertExists()
        action("Назад")
        action("Назад")
        action("Настройки")
        tap("Управление тегами")
        tag("count-tag-1").assertTextEquals("1 книга")
        tag("rename-tag-1").performScrollTo().performClick()
        tag("tag-name").performTextReplacement("  нАука ")
        rule.onNodeWithText("Сохранить").assertIsNotEnabled()
        tag("tag-name").performTextReplacement("Океан")
        tap("Сохранить")
        tag("count-tag-1").assertTextEquals("1 книга")
        action("Назад")
        action("Назад")
        openTags()
        tap("Управление тегами")
        rule.onNodeWithText("Океан").assertExists()
        tag("remove-tag-1").performScrollTo().performClick()
        tap("Отмена")
        tag("count-tag-1").assertTextEquals("1 книга")
        tag("remove-tag-1").performScrollTo().performClick()
        tap("Удалить тег")
        tag("count-tag-1").assertDoesNotExist()
        action("Назад")
        tag("library-count").assertTextEquals("24 книги")
        openTags()
        tap("Без тегов")
        rule.onNodeWithText("Показать ", substring = true).performClick()
        tag("library-book-library-1").assertDoesNotExist()
        tag("library-book-library-3").assertExists()
    }
}
