package ru.gleb.readingjournal.ui.book

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.forms.findEdition
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.library.LibraryFixtures
import ru.gleb.readingjournal.ui.library.LibraryScenario
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.BookId

@Composable
private fun StatisticsPreview(id: String, theme: ThemeMode) {
    val books = ReadingDemoFixtures.create(DemoScenario.MULTIPLE).books
    val library = FixtureLibrary(books = LibraryFixtures.books(LibraryScenario.MANY))
    val edition = checkNotNull(findEdition(BookId(id), library, books))
    JournalTheme(theme) {
        BookScreen(edition.details, BookTab.STATISTICS, onBack = {}, onInformation = {},
            cycles = edition.readingCycles())
    }
}

@Preview(name = "Статистика книги", widthDp = 393, heightDp = 851)
@Composable
private fun LightBookStatisticsPreview() = StatisticsPreview("atlas", ThemeMode.LIGHT)

@Preview(name = "Статистика книги · крупный текст", widthDp = 393, heightDp = 851, fontScale = 1.5f)
@Composable
private fun DarkBookStatisticsPreview() = StatisticsPreview("library-1", ThemeMode.DARK)
