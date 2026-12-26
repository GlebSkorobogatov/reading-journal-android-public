package ru.gleb.readingjournal.ui.achievements

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.AchievementDemo
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.ReadingDemoFixtures
import ru.gleb.readingjournal.ui.designsystem.JournalChrome
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.overview.Period

@Composable
private fun PreviewAchievements(theme: ThemeMode, scenario: DemoScenario) {
    val sample = AchievementDemo(scenario, ReadingDemoFixtures.create(scenario))
    JournalTheme(theme) {
        JournalChrome("Достижения", "Назад", {}) {
            AchievementsPage(sample.present(Period.WEEK, sample.initial)) { true }
        }
    }
}

@Preview(name = "Коллекция", widthDp = 393, heightDp = 851)
@Composable
private fun CollectionPreview() = PreviewAchievements(ThemeMode.LIGHT, DemoScenario.MULTIPLE)

@Preview(name = "Мастерство", widthDp = 360, heightDp = 800, fontScale = 1.5f)
@Composable
private fun MasteryPreview() = PreviewAchievements(ThemeMode.DARK, DemoScenario.LONG_TEXT)

@Preview(name = "Неполная история", widthDp = 320, heightDp = 720, fontScale = 1.5f)
@Composable
private fun HistoricalPreview() = PreviewAchievements(ThemeMode.LIGHT, DemoScenario.HISTORICAL)
