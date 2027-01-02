package ru.gleb.readingjournal.ui.book

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import java.time.LocalDate
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.overview.BookId
@Preview(name = "Записать чтение", widthDp = 393, heightDp = 851)
@Composable
private fun ReadingRecordPreview() {
    val book = checkNotNull(findBookDetails(BookId("atlas"), emptyList(),
        ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books))
    JournalTheme(ThemeMode.LIGHT) {
        ReadingRecordForm(book, book.readingCycle(), rangeInput = false, original = null,
            today = { LocalDate.of(2026, 12, 16) }, onClose = {}, onSave = { _, _ -> false })
    }
}

@Preview(name = "Карта прочтения", widthDp = 393, heightDp = 851, fontScale = 1.5f)
@Composable
private fun ReadingMapPreview() {
    val book = checkNotNull(findBookDetails(BookId("atlas"), emptyList(),
        ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books))
    JournalTheme(ThemeMode.DARK) {
        ReadingMapScreen(book, book.readingCycle(), onMark = {}, onBack = {})
    }
}
