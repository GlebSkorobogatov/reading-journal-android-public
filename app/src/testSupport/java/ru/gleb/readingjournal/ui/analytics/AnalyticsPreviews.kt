package ru.gleb.readingjournal.ui.analytics

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.*
import ru.gleb.readingjournal.ui.designsystem.JournalChrome
import ru.gleb.readingjournal.ui.designsystem.JournalTheme
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.*

@Composable
private fun AnalyticsPreview(destination: StatisticsDestination, theme: ThemeMode, scenario: DemoScenario) {
    val fixture = ReadingDemoFixtures.create(scenario)
    val catalog = fixture.books + AnalyticsDemo.archive(scenario).values.map { it.readingEntry() }
    val reading = CurrentlyReadingUi(orderActiveBooks(catalog, fixture.pins), fixture.pins)
    val achievements = AchievementDemo(scenario, fixture).run { present(Period.WEEK, initial) }
    val statistics = StatisticsUi(achievements.xp, fixture.streak, Period.WEEK, fixture.snapshots.getValue(Period.WEEK))
    val data = AnalyticsDemo.snapshot(ReadingDemoUi(scenario, reading, statistics, catalog, achievements), FixtureLibrary())
    JournalTheme(theme) {
        JournalChrome(destination.title, "Назад", {}) {
            AnalyticsPage(destination, data, {}, {})
        }
    }
}

@Preview(name = "Динамика чтения", widthDp = 393, heightDp = 851)
@Composable
private fun DynamicsPreview() =
    AnalyticsPreview(StatisticsDestination.DYNAMICS, ThemeMode.LIGHT, DemoScenario.MULTIPLE)

@Preview(name = "Календарь активности", widthDp = 393, heightDp = 851)
@Composable
private fun CalendarPreview() =
    AnalyticsPreview(StatisticsDestination.CALENDAR, ThemeMode.DARK, DemoScenario.MULTIPLE)

@Preview(name = "Рекорды · неполная история", widthDp = 360, heightDp = 800, fontScale = 1.5f)
@Composable
private fun RecordsPreview() =
    AnalyticsPreview(StatisticsDestination.RECORDS, ThemeMode.LIGHT, DemoScenario.HISTORICAL)
