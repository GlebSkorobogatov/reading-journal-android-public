package ru.gleb.readingjournal

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect as AndroidRect
import android.os.SystemClock
import android.view.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import ru.gleb.readingjournal.testing.FixtureActivity

class NotesFlowTest {
    init { FixtureActivity.render = { ru.gleb.readingjournal.app.JournalApp() } }
    @get:Rule val rule = createAndroidComposeRule<FixtureActivity>()

    @Test fun bookSearchFilterOrderAndExpansionUseTheSameFeed() {
        openAtlas()
        listOf("note", "quote", "review").forEach { node("note-create-$it").assertIsDisplayed() }
        val notes = node("book-content-notes")
        val quote = "atlas:QUOTE:quote"
        val note = "atlas:NOTE:note"
        notes.performScrollToIndex(1)
        node("note-text-$quote").assertIsDisplayed()
        notes.performScrollToIndex(0)
        node("notes-order").performScrollTo().performClick()
        notes.performScrollToIndex(1)
        node("note-text-$note").assertIsDisplayed()
        notes.performScrollToIndex(0)
        node("notes-type").performScrollTo().performClick()
        node("notes-filter-quote").performClick()
        notes.performScrollToNode(hasTestTag("note-text-$quote"))
        node("note-text-$note").assertDoesNotExist()
        node("note-text-$quote").performClick()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Текст развёрнут"))
        node("note-text-$quote").performClick()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Предпросмотр"))
        notes.performScrollToIndex(0)
        node("notes-query").performTextInput("маршрута")
        notes.performScrollToNode(hasText("Записи не найдены"))
        node("notes-type").performScrollTo().performClick()
        node("notes-filter-all").performClick()
        notes.performScrollToNode(hasTestTag("note-text-$note"))
        node("note-text-$quote").assertDoesNotExist()
    }

    @Test fun manualSaveCopyCancelAndDeleteKeepTheNotesVisit() {
        openAtlas()
        create("note")
        val body = "Первый абзац.\n\n" + "Строка длинной записи.\n".repeat(12) + "Последний абзац."
        assertEditText("note-editor-page", "")
        node("note-save").assertIsNotEnabled()
        node("note-editor-text").performTextInput(body)
        pressBack()
        rule.onNodeWithText("Продолжить редактирование").performClick()
        assertEditText("note-editor-text", body)
        node("note-save").performClick()
        node("book-tab-notes").assertIsSelected()
        val key = "atlas:NOTE:entry-1"
        val notes = node("book-content-notes")
        notes.performScrollToNode(hasTestTag("note-text-$key"))
        node("note-text-$key").performClick()
        notes.performScrollToNode(hasTestTag("note-menu-$key"))
        node("note-menu-$key").performClick()
        node("note-copy").performClick()
        rule.runOnUiThread {
            val clipboard = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(body, clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
        notes.performScrollToNode(hasTestTag("note-menu-$key"))
        val menu = node("note-menu-$key")
        val header = node("book-header")
        fun menuTopOnScreen(): Float {
            val semantics = menu.assertIsDisplayed().fetchSemanticsNode()
            return rule.runOnUiThread { semantics.positionOnScreen.y }
        }
        fun menuOffsetInFeed() = menu.getUnclippedBoundsInRoot().top - notes.getUnclippedBoundsInRoot().top
        fun firstVisibleNote() = rule.onAllNodes(SemanticsMatcher("note cards") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("note-card-") == true
        }).fetchSemanticsNodes()
            .filter { it.boundsInWindow.height > 0f }
            .minByOrNull { it.boundsInWindow.top }
            ?.config?.getOrNull(SemanticsProperties.TestTag)

        // Activity recreation can change the Compose root's origin around the system bars.
        val beforeTop = menuTopOnScreen()
        val beforeOffset = menuOffsetInFeed()
        val beforeHeaderHeight = header.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals("note-card-$key", firstVisibleNote())
        node("note-menu-$key").performClick()
        node("note-edit").performClick()
        assertEditText("note-editor-page", "")
        node("note-editor-text").performTextReplacement("Несохранённая правка")
        rule.activityRule.scenario.recreate()
        assertEditText("note-editor-text", "Несохранённая правка")
        node("note-editor-back").performClick()
        rule.onAllNodesWithText("Выйти без сохранения").onLast().performClick()
        node("book-tab-notes").assertIsSelected()
        node("note-text-$key").assertTextContains(body).assert(hasStateDescription("Текст развёрнут"))
        assertEquals("First visible note", "note-card-$key", firstVisibleNote())
        header.assertHeightIsEqualTo(beforeHeaderHeight)
        assertEquals("Menu offset in notes feed (dp)", beforeOffset.value, menuOffsetInFeed().value, 2f)
        assertEquals("Menu position on screen (px)", beforeTop, menuTopOnScreen(), 2f * rule.density.density)
        node("note-menu-$key").performClick()
        node("note-edit").performClick()
        node("note-editor-text").performTextReplacement("Сохранённая правка")
        node("note-editor-page").performScrollTo().performTextInput("301")
        node("note-save").assertIsNotEnabled()
        node("note-editor-page").performTextReplacement("300")
        node("note-save").performClick()
        notes.performScrollToNode(hasTestTag("note-text-$key"))
        node("note-text-$key").assertTextContains("Страница 300", substring = true)
            .assertTextContains("Сохранённая правка")
        node("note-menu-$key").performClick()
        node("note-delete").performClick()
        rule.onNodeWithText("Отмена").performClick()
        node("note-text-$key").assertExists()
        node("note-menu-$key").performClick()
        node("note-delete").performClick()
        rule.onNodeWithText("Удалить", substring = false).performClick()
        notes.performScrollToIndex(0)
        node("note-text-$key").assertDoesNotExist()
    }

    @Test fun bookReviewEditsTheSameCycleAndStarsHaveBothHalves() {
        openAtlas()
        create("review")
        node("note-editor-page").assertDoesNotExist()
        typeReview("Отзыв второго цикла")
        star(1, .25f, 1)
        star(1, .75f, 2)
        star(5, .25f, 9)
        star(5, .75f, 10)
        node("note-save").performClick()
        create("review")
        assertEditText("note-editor-text", "Отзыв второго цикла")
        node("note-rating-value").performScrollTo().assertTextEquals("10 из 10")
        node("note-rating-clear").performScrollTo().performClick()
        node("note-save").performClick()
        val notes = node("book-content-notes")
        notes.performScrollToIndex(0)
        node("notes-cycle-picker").performScrollTo().performClick()
        node("select-cycle-1").performClick()
        create("review")
        assertEditText("note-editor-text", "")
        typeReview("Отзыв первого цикла")
        star(2, .25f, 3)
        node("note-save").performClick()
        notes.performScrollToNode(hasTestTag("note-text-atlas:REVIEW:atlas-2"))
        node("note-text-atlas:REVIEW:atlas-2").assertTextContains("Отзыв второго цикла")
        notes.performScrollToNode(hasTestTag("note-text-atlas:REVIEW:atlas-1"))
        node("note-text-atlas:REVIEW:atlas-1").assertTextContains("Отзыв первого цикла")
        notes.performScrollToNode(hasTestTag("note-text-atlas:QUOTE:quote"))
        node("book-tab-statistics").performClick().assertIsSelected()
        node("book-content-statistics").performScrollToNode(hasTestTag("book-statistics-cycle-1"))
        rule.onNodeWithText("Оценка · 3 из 10").assertExists()
        node("book-tab-reading").performClick().assertIsSelected()
        node("book-content-reading").performScrollToNode(hasTestTag("book-cycle-picker"))
        node("book-cycle-picker").assertTextContains("Цикл 1")
    }

    @Test fun librarySearchIgnoresBookFiltersAndReturnsToTheResults() {
        rule.onNodeWithContentDescription("Библиотека").performClick()
        node("library-scroll").performScrollToNode(hasTestTag("library-search-notes"))
        node("library-search-notes").performClick()
        node("notes-query").performTextInput(" дорога ")
        val list = node("library-notes-list")
        list.performScrollToNode(hasTestTag("note-text-library-1:QUOTE:quote"))
        node("note-text-library-1:QUOTE:quote").assertTextContains("Мира Севрина", substring = true)
        list.performScrollToNode(hasTestTag("note-text-atlas:QUOTE:quote"))
        node("note-text-atlas:QUOTE:quote").assertTextContains("Анна Северная", substring = true)
        list.performScrollToNode(hasTestTag("note-menu-atlas:QUOTE:quote"))
        node("note-menu-atlas:QUOTE:quote").performClick()
        node("note-edit").performClick()
        node("note-editor-page").performScrollTo().assertIsDisplayed()
        pressBack()
        node("library-notes").assertIsDisplayed()
        list.performScrollToIndex(0)
        assertEditText("notes-query", " дорога ")
        node("notes-query").performTextReplacement("рекой")
        list.performScrollToNode(hasTestTag("note-text-library-3:REVIEW:library-3-1"))
        node("note-text-library-3:REVIEW:library-3-1").assertTextContains("Голоса воды", substring = true)
        pressBack()
        node("library-screen").assertIsDisplayed()
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun openAtlas() {
        node("open-atlas").performScrollTo().performClick()
        node("book-tab-notes").performClick().assertIsSelected()
    }

    private fun create(kind: String) {
        node("note-create-$kind").performClick()
        node("note-editor").assertIsDisplayed()
    }

    private fun pressBack() {
        rule.waitForIdle()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    }

    private fun assertEditText(tag: String, text: String) {
        val value = node(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText]
        assertEquals(text, value.text)
    }

    private fun typeReview(text: String) {
        node("note-editor-text").performTextInput(text)
        val host = rule.activity
        // Scroll against the resized editor after Android has shown the keyboard.
        awaitStable("Review viewport with the IME visible") {
            rule.runOnUiThread { reviewViewport(host, requireIme = true) }
        }
    }

    private fun star(star: Int, fraction: Float, points: Int) {
        val host = rule.activity
        val target = node("note-star-$star").performScrollTo()
        fun readTarget(): StarTap? {
            val semantics = target.fetchSemanticsNode()
            return rule.runOnUiThread {
                val viewport = reviewViewport(host) ?: return@runOnUiThread null
                val bounds = Rect(semantics.positionOnScreen, semantics.size.toSize())
                val visible = bounds.intersect(semantics.clippedScreenBounds()).intersect(viewport)
                val x = (bounds.left + bounds.width * fraction).roundToInt()
                val y = bounds.center.y.roundToInt()
                val correctHalf = if (fraction < .5f) x < bounds.center.x else x > bounds.center.x
                if (correctHalf && visible.contains(Offset(x.toFloat(), y.toFloat()))) {
                    StarTap(viewport, bounds, visible, x, y)
                } else null
            }
        }

        val tap = awaitStable("Visible tap point for review star $star") { readTarget() }
        assertEquals("Star geometry immediately before the tap", tap, readTarget())
        touchscreen("tap ${tap.x} ${tap.y}")
        node("note-rating-value").assertTextEquals("$points из 10")
    }

    private fun reviewViewport(host: FixtureActivity, requireIme: Boolean = false): Rect? {
        val decor = host.window.decorView
        val insets = decor.rootWindowInsets ?: return null
        val ime = WindowInsets.Type.ime()
        val imeBottom = insets.getInsets(ime).bottom
        if (!decor.hasWindowFocus() || decor.isLayoutRequested ||
            (requireIme && (!insets.isVisible(ime) || imeBottom <= 0))
        ) return null
        val frame = AndroidRect().also(decor::getWindowVisibleDisplayFrame)
        val bottom = minOf(frame.bottom, host.windowManager.currentWindowMetrics.bounds.bottom - imeBottom)
        return Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), bottom.toFloat())
            .takeUnless { it.isEmpty }
    }

    private fun <T : Any> awaitStable(description: String, sample: () -> T?): T {
        var previous: T? = null
        var changedAt = SystemClock.uptimeMillis()
        rule.waitUntil(description, 5_000) {
            val current = sample()
            val now = SystemClock.uptimeMillis()
            if (current != previous) {
                previous = current
                changedAt = now
            }
            current != null && now - changedAt >= 350
        }
        return checkNotNull(previous)
    }

    private data class StarTap(val viewport: Rect, val bounds: Rect, val visible: Rect, val x: Int, val y: Int)
}
