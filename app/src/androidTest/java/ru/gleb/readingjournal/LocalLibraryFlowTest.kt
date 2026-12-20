package ru.gleb.readingjournal

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Rect as AndroidRect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.runner.intent.IntentStubberRegistry
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import ru.gleb.readingjournal.app.MainActivity
import ru.gleb.readingjournal.ui.book.recordDateInput
import ru.gleb.readingjournal.ui.forms.dateLabel
import kotlinx.coroutines.runBlocking
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.backup.backupSnapshot
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.domain.model.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.math.roundToInt

/** Exercise the launcher and the real local journal. Never run against an existing catalog. */
@RunWith(AndroidJUnit4::class)
class LocalLibraryFlowTest {
    private val rule = createAndroidComposeRule<MainActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val mode = context.getSharedPreferences("integration", Context.MODE_PRIVATE)

    private val test = org.junit.rules.TestName()
    @get:Rule val isolated: RuleChain = RuleChain.outerRule(test).around(object : ExternalResource() {
        override fun before() {
            check(!context.getDatabasePath("journal.db").exists() && !context.filesDir.resolve("covers").exists())
            check(!mode.contains("local"))
            seedBeforeLaunch()
        }
        override fun after() {
            context.deleteDatabase("journal.db")
            check(!mode.contains("local"))
        }
    }).around(rule)

    private fun tag(id: String) = rule.onNodeWithTag(id)
    private fun tap(label: String) = rule.onNodeWithText(label).performScrollTo().performClick()
    private fun button(label: String) = rule.onNode(hasContentDescription(label) and hasClickAction())
    private fun fill(id: String, value: String) = tag(id).performScrollTo().performTextReplacement(value)
    private fun await(matcher: SemanticsMatcher) = rule.waitUntil(15_000) {
        rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }
    private fun back() = button("Назад").performClick()

    private fun startLocal() {
        await(hasTestTag("local-library"))
        tag("reading-empty").assertExists()
        assertTrue(context.getDatabasePath("journal.db").exists())
        assertFalse(mode.contains("local"))
        tag("open-local").assertDoesNotExist()
        rule.onNodeWithText("Атлас тихих открытий").assertDoesNotExist()
        button("Библиотека").performClick()
        rule.onNodeWithText("Библиотека пуста").assertExists()
    }

    private fun add() {
        button("Добавить книгу").performClick()
        fill("form-title", "Тихий меридиан")
        fill("form-author", "Тестовый автор")
        fill("form-pages", "500")
        fill("form-initial", "180")
        tag("status-READING").performScrollTo().performClick()
    }

    @Test fun restorePickerAndUnreadableDocumentLeaveTheLocalLibraryUntouched() {
        startLocal()
        add()
        fill("form-initial", "0")
        tag("form-save").performScrollTo().performClick()
        await(hasTestTag("library-search"))
        val db = JournalDatabase.open(context)
        val before = runBlocking { db.backupSnapshot() }
        val version = runBlocking { db.journal().version() }
        val requests = mutableListOf<Intent>()
        IntentStubberRegistry.load { intent ->
            requests.add(intent)
            if (requests.size == 1) Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            else Instrumentation.ActivityResult(Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://synthetic.invalid/not-readable")))
        }
        try {
            button("Настройки").performClick()
            for (expected in listOf("Импорт отменён", "Не удалось проверить копию")) {
                tap("Импортировать Markdown")
                await(hasText(expected))
                rule.onNodeWithText("Заменить всю библиотеку").assertDoesNotExist()
                rule.onNodeWithText("Закрыть").performClick()
                assertEquals(before, runBlocking { db.backupSnapshot() })
                assertEquals(version, runBlocking { db.journal().version() })
                tag("achievement-notice").assertDoesNotExist()
            }
            assertEquals(2, requests.size)
            requests.forEach { intent ->
                assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
                assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                assertFalse(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, true))
                assertTrue("text/markdown" in checkNotNull(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)))
            }
            back()
            rule.onNodeWithText("Тихий меридиан").assertExists()
        } finally {
            IntentStubberRegistry.reset()
            db.close()
        }
    }

    @Test fun manualMarkdownFromSettingsAndBeforeDeletionUsesOnlyNewDocuments() {
        startLocal()
        add()
        fill("form-initial", "0")
        tag("form-save").performScrollTo().performClick()
        await(hasTestTag("library-search"))
        rule.onNodeWithText("Тихий меридиан").assertExists()
        val requests = mutableListOf<Intent>()
        IntentStubberRegistry.load { intent ->
            requests.add(intent)
            if (requests.size == 1) Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            else Instrumentation.ActivityResult(Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://synthetic.invalid/not-writable")))
        }
        try {
            button("Настройки").performClick()
            rule.onNodeWithText("без обложек и ссылок", substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Импортировать Markdown").assertIsEnabled()
            assertTrue(requests.isEmpty())
            tap("Экспортировать Markdown")
            await(hasText("Экспорт отменён"))
            rule.onNodeWithText("Закрыть").performClick()
            back()
            tag("library-scroll").performScrollToNode(hasText("Тихий меридиан"))
            rule.onNodeWithText("Тихий меридиан").performScrollTo().assertIsDisplayed().performClick()
            await(hasTestTag("book-information"))
            tag("book-information").performClick()
            tap("Удалить книгу")
            rule.onNodeWithText("Циклы — 1").assertExists()
            rule.onNodeWithText("Подтвердить удаление").assertIsEnabled()
            rule.onNodeWithText("заменяет всю библиотеку", substring = true).assertExists()
            assertEquals(1, requests.size)
            tap("Создать резервную копию")
            await(hasText("Копия не подтверждена"))
            rule.onNodeWithText("Закрыть").performClick()
            tap("Отмена")
            tag("info-title").assertTextEquals("Тихий меридиан")
            assertEquals(2, requests.size)
            assertEquals(2, requests.map { intent ->
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
                assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                assertEquals("text/markdown", intent.type)
                checkNotNull(intent.getStringExtra(Intent.EXTRA_TITLE)).also { assertTrue(it.endsWith(".md")) }
            }.distinct().size)
        } finally {
            IntentStubberRegistry.reset()
        }
    }

    @Test fun saveReopenEditCancelWithoutMixingFixtures() {
        startLocal()
        add()
        tap("Выбрать теги")
        fill("tag-query", "  Тихий   лес  ")
        tap("Создать «Тихий лес»")
        tap("Применить")
        tag("form-save").performScrollTo().performClick()
        await(hasText("Позже"))
        tap("Позже")
        rule.onNodeWithText("180 / 500").assertExists()
        rule.onNodeWithText("Без оценки").assertExists()
        rule.onNodeWithText("Тихий меридиан").performScrollTo().assertIsDisplayed().performClick()
        tag("book-content-reading").performScrollToIndex(1)
        rule.onNodeWithText("Подтверждено страниц · 0").assertExists()
        tag("book-information").performClick()
        rule.onNodeWithText("Тихий лес").assertExists()
        button("Редактировать").performClick()
        fill("form-title", "Отмена")
        back()
        tap("Выйти без сохранения")
        tag("info-title").assertTextEquals("Тихий меридиан")
        button("Редактировать").performClick()
        fill("form-title", "Иное издание")
        tag("form-save").performScrollTo().performClick()
        await(hasTestTag("info-title") and hasText("Иное издание"))
        back()
        back()
        tag("library-scroll").performScrollToIndex(0)
        fill("library-search", "аВТоР")
        rule.onNodeWithText("Иное издание").assertExists()
        tag("library-scroll").performScrollToIndex(0)
        fill("library-search", "нет совпадений")
        rule.onNodeWithText("Книги не найдены").assertExists()
        // The text can already be composed behind the floating navigation island.
        // Scroll to the empty result itself before touching its action.
        tag("library-scroll").performScrollToIndex(3)
        val reset = rule.onNodeWithText("Сбросить всё").performScrollTo().assertIsDisplayed()
        val tabs = tag("chrome-tabs").fetchSemanticsNode().boundsInRoot
        val rect = reset.fetchSemanticsNode().boundsInRoot
        assertTrue("Reset $rect above tabs $tabs", rect.bottom <= tabs.top)
        reset.performTouchInput { click(center) }
        await(hasText("Иное издание"))
        tag("library-scroll").performScrollToIndex(0)
        button("Список").assertIsDisplayed().performClick()
        await(hasContentDescription("Список") and isSelected())
        button("Сортировка").performClick()
        rule.onNodeWithText("Оценка").assertIsEnabled()
        tap("Ручной порядок")
        rule.onNodeWithText("Применить").performClick()
        await(hasStateDescription("Ручной порядок"))
        rule.activityRule.scenario.recreate()
        await(hasTestTag("library-search"))
        button("Список").assertIsSelected()
        rule.onNodeWithText("Иное издание").assertExists()
        button("Читаю сейчас").performClick()
        rule.onNodeWithText("Иное издание").assertIsDisplayed()
        button("Настройки").performClick()
        tap("Управление тегами")
        tap("Переименовать")
        fill("tag-name", "Новый лес")
        tap("Сохранить")
        await(hasText("Новый лес"))
        tap("Удалить")
        tap("Удалить тег")
        await(hasText("Тегов пока нет"))
        back()
        tag("open-demo").assertDoesNotExist()
        rule.onNodeWithText("Наборы демонстрации · debug").assertDoesNotExist()
        back()
        tag("local-library").assertExists()
        rule.onNodeWithText("Иное издание").assertExists()
        assertFalse(mode.contains("local"))
    }

    @Test fun lastCardAndTagManagementUseTheActualEditionOnSmallScreens() {
        startLocal()
        add()
        fill("form-initial", "0")
        tap("Выбрать теги")
        fill("tag-query", "Наука")
        tap("Создать «Наука»")
        tap("Применить")
        tag("form-save").performScrollTo().performClick()
        await(hasTestTag("library-search"))
        val before = JournalDatabase.open(context).let { db -> try { runBlocking { db.backupSnapshot() } } finally { db.close() } }
        val id = before.books.single().id
        val label = before.tags.single().id
        button("Теги").assertIsDisplayed().performClick()
        tap("Управление тегами")
        tag("count-$label").assertTextEquals("1 книга")
        tag("rename-$label").performScrollTo().performClick()
        fill("tag-name", "Океан")
        tap("Сохранить")
        await(hasText("Океан"))
        tag("remove-$label").performScrollTo().performClick()
        tap("Отмена")
        tag("count-$label").assertTextEquals("1 книга")
        back()
        button("Читаю сейчас").performClick()
        tag("pin-menu-$id").performClick()
        rule.onNodeWithText("Закрепить книгу").performClick()
        await(hasTestTag("pin-position-$id"))
        val island = tag("chrome-tabs").fetchSemanticsNode().boundsInRoot
        tag("reading-feed").performScrollToNode(hasTestTag("open-$id"))
        val open = tag("open-$id").assertIsDisplayed()
        assertEquals(island, tag("chrome-tabs").fetchSemanticsNode().boundsInRoot)
        assertTrue(open.fetchSemanticsNode().boundsInRoot.bottom <= island.top)
        open.performTouchInput { click(center) }
        tag("book-details-$id").assertIsDisplayed()
        tag("book-tab-reading").assertIsSelected()
        tag("book-information").performClick()
        rule.onNodeWithText("Океан").assertExists()
        tap("Удалить книгу")
        tap("Подтвердить удаление")
        await(hasTestTag("reading-empty"))
        rule.activityRule.scenario.recreate()
        await(hasTestTag("reading-empty"))
        val after = JournalDatabase.open(context).let { db -> try { runBlocking { db.backupSnapshot() } } finally { db.close() } }
        assertTrue(after.books.isEmpty() && after.bookTags.isEmpty())
        assertEquals(label, after.tags.single().id)
        assertEquals("Океан", after.tags.single().label)
    }

    @Test fun filteredManualOrderMoveAndUndoAcrossLayouts() {
        startLocal()
        for (title in listOf("Север", "Юг")) {
            add()
            fill("form-initial", "0")
            fill("form-title", title)
            tag("form-save").performScrollTo().performClick()
            await(hasTestTag("library-search"))
            rule.onNodeWithText(title).assertExists()
        }
        button("Сортировка").performClick()
        tap("Ручной порядок")
        rule.onNodeWithText("Применить").performClick()
        await(hasStateDescription("Ручной порядок"))
        val first = rule.onNode(hasText("Юг") and !hasSetTextAction())
        val second = rule.onNodeWithText("Север")
        val move = first.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Переместить позже", move.label)
        rule.runOnIdle { assertTrue(move.action()) }
        await(hasTestTag("library-undo"))
        assertTrue(second.fetchSemanticsNode().boundsInRoot.left < first.fetchSemanticsNode().boundsInRoot.left)
        rule.onNodeWithText("Отменить").performClick()
        rule.waitUntil(10_000) {
            first.fetchSemanticsNode().boundsInRoot.left < second.fetchSemanticsNode().boundsInRoot.left
        }
        tag("library-scroll").performScrollToIndex(0)
        button("Список").assertIsDisplayed().performClick()
        await(hasContentDescription("Список") and isSelected())
        // The list may now need a scroll before both items have even been composed.
        tag("library-scroll").performScrollToIndex(3)
        assertTrue(first.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top <
            second.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top)
        tag("library-scroll").performScrollToIndex(0)
        fill("library-search", "Юг")
        assertTrue(first.fetchSemanticsNode().config[SemanticsActions.CustomActions].isEmpty())
        second.assertDoesNotExist()
    }

    @Test fun themeZoneAndHistoricalCompletion() {
        startLocal()
        button("Настройки").performClick()
        tap("Тёмная")
        await(hasTestTag("theme-true"))
        tap("Изменить пояс")
        fill("zone-query", "Yekaterinburg")
        tap("Asia/Yekaterinburg")
        await(hasTestTag("journal-zone") and hasText("Asia/Yekaterinburg"))
        back()
        button("Добавить книгу").performClick()
        fill("form-title", "История")
        fill("form-author", "Синтетика")
        fill("form-pages", "250")
        tag("status-COMPLETE").performScrollTo().performClick()
        tag("end-YEAR").performScrollTo().performClick()
        fill("end-year", "2001")
        tag("form-save").performScrollTo().performClick()
        await(hasTestTag("library-search"))
        button("Настройки").performClick()
        tag("journal-zone-state").performScrollTo().assertTextEquals("Можно изменить")
        back()
        rule.onNodeWithText("История").performClick()
        tag("book-information").performClick()
        rule.onNodeWithText("2001 г.").assertExists()
    }

    @Test fun cycleActionsFromTheLauncherKeepTheArchiveAndApplyOnlyAfterConfirmation() {
        startLocal()
        button("Добавить книгу").performClick()
        fill("form-title", "Тест циклов")
        fill("form-author", "Синтетика")
        fill("form-pages", "120")
        fill("form-initial", "120")
        tag("status-WANTED").performScrollTo().performClick()
        tag("form-save").performScrollTo().performClick()
        await(hasText("Позже"))
        tap("Позже")
        rule.onNodeWithText("Тест циклов").performScrollTo().assertIsDisplayed().performClick()
        await(hasTestTag("book-content-reading"))

        fun action(name: String) {
            inReading("book-cycle-$name").performScrollTo().assertIsDisplayed().performClick()
            tag("confirm-cycle-action").performScrollTo().performClick()
        }

        action("start")
        await(hasTestTag("book-cycle-postpone"))
        tag("book-progress-label").assertTextEquals("120 из 120 стр. — 100%")
        tag("book-cycle-postpone").performScrollTo().performClick()
        tap("Отмена")
        tag("book-cycle-complete").assertExists()
        action("postpone")
        await(hasTestTag("book-cycle-continue"))
        tag("book-back").performClick()
        button("Читаю сейчас").performClick()
        tag("reading-empty").assertExists()
        button("Библиотека").performClick()
        rule.onNodeWithText("Тест циклов").performScrollTo().assertIsDisplayed().performClick()
        await(hasTestTag("book-content-reading"))
        action("continue")
        await(hasTestTag("book-cycle-complete"))
        action("complete")
        await(hasTestTag("reading-completion"))
        rule.onNodeWithText("Подтверждённые страницы · 0").assertExists()
        rule.onNodeWithText("За завершение · +100 XP").assertExists()
        rule.onNodeWithText("Награды · Путь читателя · I · +25 XP").assertExists()
        tag("achievement-notice").assertTextEquals("Путь читателя · I · +25 XP")
        tag("close-reading-completion").performScrollTo().performClick()
        await(hasTestTag("book-cycle-revoke"))

        action("revoke")
        await(hasTestTag("book-cycle-complete"))
        tag("achievement-notice").assertDoesNotExist()
        action("complete")
        await(hasTestTag("reading-completion"))
        rule.onNodeWithText("Награды · Путь читателя · I · +25 XP").assertExists()
        tag("achievement-notice").assertDoesNotExist()
        tag("close-reading-completion").performScrollTo().performClick()
        await(hasTestTag("book-cycle-reread"))

        tag("book-cycle-dates").performScrollTo().performClick()
        tag("end-YEAR").performScrollTo().performClick()
        val year = LocalDate.now().year.toString()
        fill("end-year", year)
        tag("save-cycle-dates").performScrollTo().performClick()
        await(hasText("Завершение · $year г."))
        action("reread")
        await(hasText("Цикл 2"))
        tag("book-progress-label").assertTextEquals("0 из 120 стр. — 0%")
        tag("book-cycle-picker").performScrollTo().performClick()
        tag("select-cycle-1").performScrollTo().performClick()
        await(hasText("Завершение · $year г."))
        tag("book-cycle-revoke").assertDoesNotExist()
        rule.activityRule.scenario.recreate()
        await(hasText("Завершение · $year г."))
        tag("book-progress-label").assertTextEquals("120 из 120 стр. — 100%")
    }

    private fun clickRecordControl(id: String) = tag(id).performScrollTo().performClick()

    private fun inReading(id: String): SemanticsNodeInteraction {
        tag("book-content-reading").performScrollToNode(hasTestTag(id))
        return tag(id)
    }

    private fun saveReading(destination: String) {
        clickRecordControl("save-reading-record")
        await(hasTestTag(destination))
    }

    @Test fun localRecordFromHomeLocksTheSelectedZoneAndLastDeleteDoesNotUnlockIt() {
        startLocal()
        // Choose a journal day different from the device even if the test runs near midnight.
        val zone = listOf("Pacific/Kiritimati", "Pacific/Pago_Pago").map(ZoneId::of)
            .first { LocalDate.now(it) != LocalDate.now() }
        val today = LocalDate.now(zone)
        button("Настройки").performClick()
        tap("Изменить пояс")
        fill("zone-query", zone.id.substringAfter("/"))
        tap(zone.id)
        await(hasTestTag("journal-zone") and hasText(zone.id))
        back()
        add()
        clickRecordControl("form-save")
        await(hasText("Указать страницы"))
        tap("Указать страницы")
        tag("reading-record-date").assertTextContains(today.recordDateInput())
        fill("reading-record-first", "1")
        fill("reading-record-last", "180")
        clickRecordControl("cancel-reading-record")
        tag("reading-record-first").assertDoesNotExist()
        button("Настройки").performClick()
        tag("journal-zone-state").performScrollTo().assertTextEquals("Можно изменить")
        back()

        button("Читаю сейчас").performClick()
        tag("reading-feed").performScrollToNode(hasText("Записать чтение"))
        rule.onNodeWithText("Записать чтение").performClick()
        tag("reading-record-date").assertTextContains(today.recordDateInput())
        fill("reading-record-page", "200")
        fill("reading-record-date", today.plusDays(1).recordDateInput())
        clickRecordControl("save-reading-record")
        rule.onNodeWithText("Дата чтения не может быть в будущем").assertExists()
        fill("reading-record-date", today.recordDateInput())
        rule.activityRule.scenario.recreate()
        tag("reading-record-page").assertTextContains("200")
        saveReading("reading-feed")
        rule.onNodeWithContentDescription("Подтверждённые страницы текущего цикла, 20 страниц").assertExists()
        button("Настройки").performClick()
        tag("journal-zone-state").performScrollTo().assertTextEquals("Закреплён")
        rule.onNodeWithText("Изменить пояс").assertIsNotEnabled()
        back()

        tag("reading-feed").performScrollToNode(hasText("Открыть книгу"))
        val openBook = rule.onNodeWithText("Открыть книгу")
        val navigation = tag("chrome-tabs")
        if (openBook.fetchSemanticsNode().boundsInRoot.bottom > navigation.fetchSemanticsNode().boundsInRoot.top) {
            // The compact profile may still need a real drag beyond the automatic show-on-screen scroll.
            tag("reading-feed").performTouchInput { swipeUp() }
        }
        openBook.assertIsDisplayed().performClick()
        inReading("record-book-cycle").performClick()
        tag("reading-record-date").assertTextContains(today.recordDateInput())
        fill("reading-record-page", "225")
        clickRecordControl("cancel-reading-record")
        inReading("book-history-$today").performClick()
        tag("reading-record-detail-range").assertTextEquals("Страницы 181–200")
        rule.onNodeWithText("Вклад записи · 20 стр.").assertExists()
        clickRecordControl("delete-reading-record")
        tap("Отмена")
        tag("reading-record-detail-range").assertTextEquals("Страницы 181–200")
        clickRecordControl("delete-reading-record")
        tap("Удалить запись")
        await(hasText("Записей чтения пока нет"))
        tag("book-history-$today").assertDoesNotExist()
        inReading("book-reading-map").performClick()
        tag("reading-map-1-500").assertExists()
        tag("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 0")
        pressBack()
        pressBack()
        tag("reading-feed").performTouchInput { swipeDown() }
        button("Настройки").performClick()
        tag("journal-zone").performScrollTo().assertTextEquals(zone.id)
        tag("journal-zone-state").performScrollTo().assertTextEquals("Закреплён")
    }

    @Test fun xpFromTheLauncherFollowsTodayEditAndDeletionWithoutReplayingNotices() {
        startLocal()
        add()
        clickRecordControl("form-save")
        await(hasText("Позже"))
        tap("Позже")
        val today = LocalDate.now()
        fun openBook() {
            rule.onNodeWithText("Тихий меридиан").performScrollTo().performClick()
            await(hasTestTag("book-content-reading"))
        }
        fun overview(total: String) {
            tag("book-back").performClick()
            button("Статистика").performClick()
            rule.onNodeWithTag("xp-total", true).assertTextEquals("$total XP")
            clickRecordControl("xp-card")
            tag("achievement-total").assertTextEquals("$total XP")
            tag("personal-create").assertHasClickAction()
            tag("achievement-notice").assertDoesNotExist()
        }
        fun returnToBook() {
            back()
            button("Библиотека").performClick()
            openBook()
        }
        openBook()
        inReading("record-book-cycle").performClick()
        fill("reading-record-page", "280")
        saveReading("book-content-reading")
        tag("achievement-notice").assertTextEquals("Страница за страницей · I · +25 XP")
        rule.activityRule.scenario.recreate()
        await(hasTestTag("book-content-reading"))
        tag("achievement-notice").assertDoesNotExist()
        overview("125")
        clickRecordControl("achievement-reading_pages")
        tag("stage-reading_pages-I").assertTextContains("Получено · ${today.dateLabel()}")
        tag("stage-reading_pages-II").assertTextContains("Не получено")
        pressBack()
        returnToBook()

        fun edit(last: String) {
            inReading("book-history-$today").performClick()
            clickRecordControl("edit-reading-record")
            fill("reading-record-last", last)
            saveEditWithOpenKeyboard()
            await(hasTestTag("book-content-reading"))
            tag("achievement-notice").assertDoesNotExist()
        }
        edit("279")
        overview("99")
        clickRecordControl("achievement-reading_pages")
        tag("stage-reading_pages-I").assertTextEquals("I · 100 страниц · +25 XP", "Не получено")
        pressBack()
        returnToBook()
        edit("280")
        overview("125")
        returnToBook()
        inReading("book-history-$today").performClick()
        clickRecordControl("delete-reading-record")
        tap("Удалить запись")
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("book-history-$today").fetchSemanticsNodes().isEmpty() }
        overview("0")
        clickRecordControl("achievement-history")
        rule.onNodeWithText("Наград пока нет").assertExists()
    }

    private fun saveEditWithOpenKeyboard() {
        val ime = WindowInsetsCompat.Type.ime()
        tag("reading-record-last").assertIsFocused()
        rule.waitUntil("Keyboard open for record edit", 15_000) {
            rule.runOnUiThread {
                val decor = rule.activity.window.decorView
                ViewCompat.getRootWindowInsets(decor)?.isVisible(ime) == true && decor.hasWindowFocus()
            }
        }
        val form = rule.onNode(SemanticsMatcher("Reading record form") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("record-destination-") == true
        })
        val save = tag("save-reading-record").assertIsEnabled()

        fun viewportWithOpenKeyboard(): RecordEditViewport {
            val formNode = form.fetchSemanticsNode()
            val saveNode = save.fetchSemanticsNode()
            return rule.runOnUiThread {
                val activity = rule.activity
                val decor = activity.window.decorView
                val insets = checkNotNull(ViewCompat.getRootWindowInsets(decor))
                val imeBottom = insets.getInsets(ime).bottom
                assertTrue("The form must stay focused with the keyboard open",
                    decor.hasWindowFocus() && insets.isVisible(ime) && imeBottom > 0)
                val frame = AndroidRect().also { decor.getWindowVisibleDisplayFrame(it) }
                val windowBottom = activity.windowManager.currentWindowMetrics.bounds.bottom
                val aboveIme = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(),
                    minOf(frame.bottom, windowBottom - imeBottom).toFloat())
                val viewport = formNode.clippedScreenBounds().intersect(aboveIme)
                val button = Rect(saveNode.positionOnScreen, saveNode.size.toSize())
                val visible = saveNode.clippedScreenBounds().intersect(viewport)
                RecordEditViewport(viewport, button, visible)
            }
        }

        // Use Android's touchscreen input path for both gestures. Stop before tapping if the
        // whole button cannot be brought above the IME with the keyboard still visible.
        var state = viewportWithOpenKeyboard()
        var swipes = 0
        while (!state.buttonVisible && swipes < 6) {
            val area = state.viewport
            assertFalse("No visible form area for a swipe: $state", area.isEmpty)
            val x = area.center.x.roundToInt()
            val startY = (area.top + area.height * .85f).roundToInt()
            val endY = (area.top + area.height * .2f).roundToInt()
            recordEditorTouch("swipe $x $startY $x $endY 400")
            swipes++
            state = viewportWithOpenKeyboard()
        }

        assertTrue("Save must be fully above the open keyboard after $swipes swipe(s): $state", state.buttonVisible)
        val tap = state.button.center
        recordEditorTouch("tap ${tap.x.roundToInt()} ${tap.y.roundToInt()}")
    }

    private fun SemanticsNode.clippedScreenBounds(): Rect =
        boundsInWindow.translate(positionOnScreen - positionInWindow)

    private fun recordEditorTouch(gesture: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val output = ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input touchscreen $gesture"),
        ).bufferedReader().use { it.readText().trim() }
        assertEquals("Android touchscreen input: $gesture", "", output)
    }

    private data class RecordEditViewport(
        val viewport: Rect,
        val button: Rect,
        val visibleButton: Rect,
    ) {
        val buttonVisible: Boolean get() = !visibleButton.isEmpty &&
            visibleButton.width >= button.width - 1f && visibleButton.height >= button.height - 1f
    }

    @Test fun localRecordFromBookAndMapKeepTheFirstOwnerAcrossBackdateEditAndDelete() {
        startLocal()
        add()
        fill("form-initial", "120")
        clickRecordControl("form-save")
        await(hasText("Позже"))
        tap("Позже")
        rule.onNodeWithText("Тихий меридиан").performClick()
        inReading("record-book-cycle").performClick()
        fill("reading-record-page", "150")
        fill("reading-record-date", "12.11.2020")
        saveReading("book-content-reading")
        inReading("book-reading-map").performClick()
        tag("reading-map-1-120").assertExists()
        tag("reading-map-121-150").assertExists()
        clickRecordControl("reading-map-mark")
        fill("reading-record-first", "125")
        fill("reading-record-last", "130")
        clickRecordControl("save-reading-record")
        rule.onNodeWithText("Этот диапазон уже подтверждён").assertExists()
        fill("reading-record-first", "111")
        fill("reading-record-date", "10.11.2020")
        saveReading("reading-map")
        tag("reading-map-111-150").assertExists()
        tag("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 40")
        pressBack()

        fun details(day: String, range: String, count: Int) {
            inReading("book-history-$day").performClick()
            tag("reading-record-detail-range").assertTextEquals("Страницы $range")
            rule.onNodeWithText("Вклад записи · $count стр.").assertExists()
        }
        details("2020-11-10", "111–130", 10)
        pressBack()
        details("2020-11-12", "121–150", 30)
        clickRecordControl("edit-reading-record")
        tag("reading-record-first").assertTextContains("121")
        tag("reading-record-last").assertTextContains("150")
        tag("reading-record-date").assertTextContains("12.11.2020")
        fill("reading-record-date", "11.11.2020")
        fill("reading-record-first", "125")
        saveReading("book-content-reading")
        tag("book-history-2020-11-12").assertDoesNotExist()
        details("2020-11-10", "111–130", 14)
        pressBack()
        details("2020-11-11", "125–150", 26)
        clickRecordControl("delete-reading-record")
        tap("Удалить запись")
        rule.waitUntil(15_000) {
            rule.onAllNodesWithTag("reading-record-detail-range").fetchSemanticsNodes().isEmpty()
        }
        details("2020-11-10", "111–130", 20)
        pressBack()
        inReading("record-book-cycle").performClick()
        fill("reading-record-page", "500")
        fill("reading-record-date", "01.11.2020")
        saveReading("book-content-reading")
        inReading("record-book-cycle").assertIsEnabled()
        details("2020-11-01", "131–500", 370)
        pressBack()
        inReading("book-reading-map").performClick()
        tag("reading-map-111-500").assertExists()
        tag("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 390")
    }

    @Test fun localRecordRetainsDraftOnRollbackAndAcceptsACorrectionAfterAConcurrentSave() {
        val book = Book(UUID(0, 81), "Озеро", "Синтетика", 500)
        val cycle = ReadingCycle(UUID(0, 82), book.id, 1, CycleStatus.READING, initialAnchor = 120, reachedMax = 120)
        val db = JournalDatabase.open(context) { ZoneId.of("UTC") }
        try {
            val journal = RoomJournal(db, Clock.systemUTC())
            await(hasTestTag("local-library"))
            tag("reading-feed").performScrollToNode(hasText("Записать чтение"))
            rule.onNodeWithText("Записать чтение").performClick()
            fill("reading-record-page", "150")
            fill("reading-record-date", "12.11.2020")

            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_receipt BEFORE INSERT ON page_commands BEGIN SELECT RAISE(ABORT, 'test'); END")
            clickRecordControl("save-reading-record")
            await(hasText("Не удалось сохранить изменения. Проверьте данные и свободное место."))
            rule.onNodeWithText("Закрыть").performClick()
            tag("reading-record-page").assertTextContains("150")
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_receipt")
            runBlocking {
                assertTrue(journal.records(cycle.id).isEmpty())
                assertFalse(journal.settings().zoneLocked)
                journal.applyPages(PageCommand(UUID(0, 83), book.id, cycle.id,
                    PageChange.Position(150, LocalDate.of(2020, 11, 11))))
            }
            clickRecordControl("save-reading-record")
            await(hasText("Запись не добавлена. Проверьте уже подтверждённые страницы на карте."))
            rule.onNodeWithText("Закрыть").performClick()
            tag("reading-record-date").assertTextContains("12.11.2020")
            fill("reading-record-page", "155")
            saveReading("reading-feed")
            runBlocking {
                val records = journal.records(cycle.id)
                assertEquals(listOf(121..150, 151..155), records.map { it.input.pages })
                assertEquals(LocalDate.of(2020, 11, 12), records.last().input.readingDate)
                assertTrue(journal.settings().zoneLocked)
            }
        } finally {
            db.close()
        }
    }

    private fun openLocalNotes() {
        startLocal()
        add()
        rule.runOnIdle {
            val window = rule.activity.window
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        rule.waitUntil("IME hidden before saving the book", 15_000) {
            rule.runOnUiThread {
                ViewCompat.getRootWindowInsets(rule.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
        }
        tag("form-save").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        await(hasText("Позже"))
        tap("Позже")
        tag("library-scroll").performScrollToNode(hasText("Тихий меридиан"))
        rule.onNodeWithText("Тихий меридиан").performClick()
        tag("book-tab-notes").performClick().assertIsSelected()
    }

    private fun saveNote() {
        tag("note-save").assertIsDisplayed().assertIsEnabled().performClick()
        await(hasTestTag("note-create-note"))
        tag("book-tab-notes").assertIsSelected()
    }

    private fun editorText(id: String, text: String) {
        val value = tag(id).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertEquals(text, value)
    }

    @Test fun localNotesSearchCopyDiscardAndConfirmedDeletionThroughLauncher() {
        openLocalNotes()
        val body = "Первый абзац.\n\nВторой абзац."
        tag("note-create-note").performClick()
        editorText("note-editor-page", "")
        tag("note-save").assertIsNotEnabled()
        fill("note-editor-text", body)
        saveNote()
        tag("note-create-quote").performClick()
        editorText("note-editor-page", "")
        fill("note-editor-text", "Синяя река")
        for (invalid in listOf("0", "501")) {
            fill("note-editor-page", invalid)
            tag("note-save").assertIsNotEnabled()
        }
        fill("note-editor-page", "500")
        saveNote()
        val feed = tag("book-content-notes")
        feed.performScrollToIndex(0)
        fill("notes-query", "РЕКА")
        feed.performScrollToNode(hasText("Синяя река"))
        rule.onNodeWithText("Синяя река").assertTextContains("Страница 500", substring = true)
        tag("book-back").performClick()
        tag("library-scroll").performScrollToIndex(0)
        tag("library-scroll").performScrollToNode(hasTestTag("library-search-notes"))
        tag("library-search-notes").performClick()
        fill("notes-query", "АБЗАЦ")
        val global = tag("library-notes-list")
        fun menu() {
            global.performScrollToNode(hasText(body))
            rule.onNodeWithText(body).assertTextContains("Тихий меридиан", substring = true)
            button("Действия с записью").performScrollTo().performClick()
        }
        menu()
        tag("note-copy").performClick()
        rule.runOnUiThread {
            val clipboard = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            assertEquals(body, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        menu()
        val draft = "Не сохранять"
        fun textState(text: String?) = when (text) {
            body -> "original"
            draft -> "replacement"
            null -> "unavailable"
            else -> "other"
        }
        fun reportText(phase: String, text: String?) {
            Log.i("NoteDraftDiagnostic", "sha=${BuildConfig.SOURCE_SHA} $phase: ${textState(text)}")
        }
        fun observeEditor(phase: String, waitForReplacement: Boolean): String? {
            var observed: String? = null
            try {
                rule.waitUntil(phase, 15_000) {
                    observed = rule.onAllNodesWithTag("note-editor-text").fetchSemanticsNodes()
                        .singleOrNull()?.config?.getOrNull(SemanticsProperties.EditableText)?.text
                    observed != null && (!waitForReplacement || observed == draft)
                }
            } catch (error: ComposeTimeoutException) {
                throw AssertionError("$phase: ${textState(observed)}", error)
            } finally {
                reportText(phase, observed)
            }
            return observed
        }
        tag("note-edit").performClick()
        await(hasTestTag("note-editor-text") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
        fill("note-editor-text", draft)
        observeEditor("before recreate", waitForReplacement = true)
        rule.activityRule.scenario.recreate()
        assertEquals("Editor text after recreate", draft, observeEditor("after recreate", waitForReplacement = false))
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("Продолжить редактирование").performClick()
        editorText("note-editor-text", "Не сохранять")
        tag("note-editor-back").performClick()
        rule.onNodeWithText("Выйти без сохранения").performClick()
        await(hasTestTag("library-notes-list"))
        val db = JournalDatabase.open(context)
        val savedBody = try {
            runBlocking { db.journal().allNotes().singleOrNull { it.note.kind == BookNoteKind.NOTE }?.note?.text }
        } finally {
            db.close()
        }
        reportText("saved note after discard", savedBody)
        assertEquals("Saved note after discard", "original", textState(savedBody))
        menu()
        tag("note-delete").performClick()
        rule.onNodeWithText("Отмена").performClick()
        menu()
        tag("note-delete").performClick()
        rule.onNodeWithText("Удалить").performClick()
        await(hasText("Записи не найдены"))
        global.performScrollToIndex(0)
        fill("notes-query", "синяя")
        global.performScrollToNode(hasText("Синяя река"))
        rule.onNodeWithText(body).assertDoesNotExist()
    }

    @Test fun localReviewUsesSelectedCycleAndLibraryKeepsLatestRatedCycle() {
        openLocalNotes()
        fun rate(star: Int, fraction: Float, points: Int) {
            tag("note-star-$star").performScrollTo().performTouchInput {
                click(androidx.compose.ui.geometry.Offset(width * fraction, height * .5f))
            }
            tag("note-rating-value").assertTextEquals("$points из 10")
        }
        tag("note-create-review").performClick()
        tag("note-editor-page").assertDoesNotExist()
        fill("note-editor-text", "Первое чтение")
        rate(1, .25f, 1)
        rate(5, .75f, 10)
        saveNote()
        tag("note-create-review").performClick()
        editorText("note-editor-text", "Первое чтение")
        tag("note-rating-value").assertTextEquals("10 из 10")
        fill("note-editor-text", "Перечитать весной")
        rate(5, .25f, 9)
        saveNote()
        tag("book-tab-statistics").performClick()
        tag("book-tab-statistics").assertIsSelected()
        tag("book-content-statistics").performScrollToNode(hasText("Отзыв · Перечитать весной"))
        rule.onNode(hasText("Оценка · 9 из 10") and
            hasAnyAncestor(hasTestTag("book-statistics-cycle-1"))).assertIsDisplayed()
        tag("book-tab-reading").performClick()
        fun action(name: String) {
            inReading("book-cycle-$name").performClick()
            tag("confirm-cycle-action").performScrollTo().performClick()
        }
        action("complete")
        await(hasTestTag("reading-completion"))
        tag("close-reading-completion").performScrollTo().performClick()
        await(hasTestTag("book-cycle-reread"))
        action("reread")
        await(hasText("Цикл 2"))
        tag("book-tab-notes").performClick()
        tag("note-create-review").performClick()
        editorText("note-editor-text", "")
        tag("note-rating-value").assertTextEquals("Без оценки")
        tag("note-editor-back").performClick()
        tag("book-content-notes").performScrollToIndex(0)
        tag("notes-cycle-picker").performScrollTo().performClick()
        tag("select-cycle-1").performScrollTo().performClick()
        tag("note-create-review").performClick()
        editorText("note-editor-text", "Перечитать весной")
        tag("note-rating-value").assertTextEquals("9 из 10")
        tag("note-editor-back").performClick()
        tag("book-back").performClick()
        tag("library-scroll").performScrollToNode(hasText("☆ 4,5"))
        rule.onNodeWithText("☆ 4,5").assertExists()
    }

    @Test fun archivedMapAndVolumeWizardRequireReviewAndConfirmation() {
        // Only seed synthetic page facts. Navigation, cancellation and the final write go through MainActivity.
        val book = Book(UUID(0, 10), "Река", "Тест", 500)
        val cycle = ReadingCycle(UUID(0, 11), book.id, 1, CycleStatus.READING, initialAnchor = 180, reachedMax = 470)
        val record = UUID(0, 12)
        val note = UUID(0, 15)
        val quote = UUID(0, 16)
        fun click(id: String) = tag(id).performScrollTo().performClick()
        fun openMap(active: Boolean = false) {
            tag("book-content-reading").performScrollToNode(hasTestTag("book-reading-map"))
            tag("book-reading-map").performClick()
            if (active) tag("reading-map-mark").assertIsEnabled()
            else tag("reading-map-mark").assertDoesNotExist()
        }

        await(hasTestTag("local-library"))
        button("Библиотека").performClick()
        tag("library-scroll").performScrollToNode(hasText("Река"))
        rule.onNodeWithText("Река").performClick()
        openMap(active = true)
        tag("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 0")
        back()
        click("book-cycle-picker")
        click("select-cycle-1")
        openMap()
        tag("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 20")
        tag("reading-map-1-180").assertExists()
        tag("reading-map-181-200").assertExists()
        back()
        tag("book-information").performClick()
        button("Редактировать").performClick()
        fill("form-pages", "190")
        click("form-save")
        tag("conflict-review").assertIsNotEnabled()
        tap("Вернуться к редактированию")
        back()
        tap("Выйти без сохранения")
        tag("info-pages").assertTextEquals("500 стр.")
        button("Редактировать").performClick()
        fill("form-pages", "190")
        click("form-save")
        click("conflict-edit-${cycle.id}-reached")
        fill("conflict-value-${cycle.id}-reached", "185")
        click("conflict-edit-$record-range")
        fill("conflict-value-$record-range", "181")
        fill("conflict-end-$record-range", "188")
        tag("conflict-review").assertIsNotEnabled()
        fill("conflict-value-${cycle.id}-reached", "189")
        tag("conflict-review").assertIsNotEnabled()
        click("conflict-edit-$note-note")
        fill("conflict-value-$note-note", "190")
        tag("conflict-review").assertIsNotEnabled()
        click("conflict-remove-$quote-note")
        click("conflict-review")
        rule.onNodeWithText("Цикл 1 · Подтверждено страниц · 20 → 8").assertExists()
        rule.onNodeWithText("490 → 190").assertExists()
        rule.onNodeWithText("485 → без номера страницы").assertExists()
        rule.activityRule.scenario.recreate()
        await(hasTestTag("conflict-summary"))
        click("conflict-confirm")
        await(hasTestTag("info-pages") and hasText("190 стр."))
        back()
        tag("book-progress-label").assertTextEquals("189 из 190 стр. — 99%")
        openMap()
        tag("reading-map-confirmed").assertTextEquals("Подтверждённые страницы по карте · 8")
        tag("reading-map-181-188").assertExists()
        tag("reading-map-189-190").assertExists()
        back()
        tag("book-tab-notes").performClick()
        val feed = tag("book-content-notes")
        feed.performScrollToNode(hasText("Берег"))
        rule.onNodeWithText("Берег").assertTextContains("Страница 190", substring = true)
        feed.performScrollToNode(hasText("Мост"))
        tag("note-menu-${book.id}:QUOTE:$quote").performScrollTo().performClick()
        tag("note-edit").performClick()
        editorText("note-editor-page", "")
    }
    // Pre-existing synthetic facts must be in Room before the launcher reads its first snapshot.
    private fun seedBeforeLaunch() {
        when (test.methodName) {
            "archivedMapAndVolumeWizardRequireReviewAndConfirmation" -> seedArchivedMap()
            "localRecordRetainsDraftOnRollbackAndAcceptsACorrectionAfterAConcurrentSave" -> seedRollback()
        }
    }

    private fun seedArchivedMap() {
        // Only seed synthetic page facts. Navigation, cancellation and the final write go through MainActivity.
        val book = Book(UUID(0, 10), "Река", "Тест", 500)
        val cycle = ReadingCycle(UUID(0, 11), book.id, 1, CycleStatus.READING, initialAnchor = 180, reachedMax = 470)
        val record = UUID(0, 12)
        val note = UUID(0, 15)
        val quote = UUID(0, 16)
        val db = JournalDatabase.open(context) { ZoneId.of("UTC") }
        try {
            runBlocking {
                val clock = Clock.fixed(Instant.parse("2020-10-15T10:00:00Z"), ZoneOffset.UTC)
                val journal = RoomJournal(db, clock)
                journal.insertBook(book, cycle)
                journal.applyPages(PageCommand(record, book.id, cycle.id,
                    PageChange.Position(200, LocalDate.of(2020, 10, 15))))
                journal.change(CycleCommand(UUID(0, 13), book.id, cycle.id, 1, CycleTransition.COMPLETE))
                journal.change(CycleCommand(UUID(0, 14), book.id, cycle.id, 2, CycleTransition.REREAD))
                val catalog = RoomCatalog(db, journal, CoverFiles(context.filesDir.resolve("covers")))
                catalog.applyNote(NoteCommand(note, book.id, NoteChange.Write(BookNoteKind.NOTE, "Берег", 490)))
                catalog.applyNote(NoteCommand(quote, book.id, NoteChange.Write(BookNoteKind.QUOTE, "Мост", 485)))
            }
        } finally {
            db.close()
        }
    }

    private fun seedRollback() {
        val book = Book(UUID(0, 81), "Озеро", "Синтетика", 500)
        val cycle = ReadingCycle(UUID(0, 82), book.id, 1, CycleStatus.READING, initialAnchor = 120, reachedMax = 120)
        val db = JournalDatabase.open(context) { ZoneId.of("UTC") }
        try {
            runBlocking { RoomJournal(db, Clock.systemUTC()).insertBook(book, cycle) }
        } finally { db.close() }
    }
}
