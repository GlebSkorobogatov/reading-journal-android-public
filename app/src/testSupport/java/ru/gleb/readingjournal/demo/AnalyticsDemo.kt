package ru.gleb.readingjournal.demo

import java.time.LocalDate
import ru.gleb.readingjournal.ui.analytics.*
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.toHistoricalDate
import ru.gleb.readingjournal.ui.designsystem.ReachedProgress
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.forms.*
import ru.gleb.readingjournal.ui.library.FixtureLibrary
import ru.gleb.readingjournal.ui.overview.*

/**
 * Closed, synthetic examples for the UI-02 period snapshots. No clock, repository, attribution
 * of overlaps or calculation of XP/records. Each number below is a supplied contribution.
 */
internal object AnalyticsDemo {
    val today: LocalDate = LocalDate.of(2026, 11, 23)
    private val garden = BookId("garden")
    private val gardenDates = (17 downTo 11).map { today.withDayOfMonth(it) } +
        (17 downTo 15).map { LocalDate.of(2026, 10, it) }

    private fun sequence(date: String, vararg pages: Int) =
        pages.mapIndexed { index, n -> LocalDate.parse(date).plusDays(index.toLong()) to n }

    private fun sample(
        id: String,
        title: String,
        days: List<Pair<LocalDate, Int>>,
        status: ReadingStatus = ReadingStatus.COMPLETE,
    ): DemoEdition {
        var end = 0
        val entries = days.mapIndexed { index, (date, pages) ->
            val start = end + 1
            end += pages
            BookReadingSample(date, start..end, pages, index.toLong())
        }
        val total = if (status == ReadingStatus.COMPLETE) end else end + 30
        val book = BookDetails(BookId(id), title, "Нина Ветрова", status, null,
            ReachedProgress(end, total), entries.reversed(), emptyList(), QuantityUi(end))
        val start = days.first().first
        val draft = BookDraft(title, book.author, total.toString(), status = status,
            start = start.toHistoricalDate(),
            end = if (status == ReadingStatus.COMPLETE) days.last().first.toHistoricalDate() else HistoricalDate())
        return DemoEdition(book, draft, start)
    }

    private val standard = listOf(
        sample("snow", "Снег над пристанью", sequence("2025-12-15", 20, 30, 50, 60, 40)),
        sample("letters", "Письма с острова", sequence("2026-01-01", 20, 20, 20, 20, 20, 20, 30) +
            sequence("2026-02-01", 50, 60, 90) + sequence("2026-03-15", 95, 80, 90)),
        sample("ice", "Ледяной берег", sequence("2026-08-26", 1, 9, 10, 24, 25, 49, 6)),
        sample("ocean", "Голоса воды", sequence("2026-09-01", 70, 80, 90, 70, 80, 60, 50)),
        sample("storm", "Мастерская ветра", sequence("2026-10-26", 15) + sequence("2026-11-21", 13, 19)),
        sample("night", "Полуночный квартал", sequence("2026-11-23", 21), ReadingStatus.DEFERRED),
    ).associateBy { it.id }

    // Stress fixture only. Keep the large-number overview and its long title meaningful.
    private val large by lazy {
        val extra = sample("archive", "Архив фонарей", sequence("2025-01-01", 93240) +
            sequence("2026-01-01", 27827) + (247L downTo 1L).map { offset ->
                val day = today.minusDays(offset)
                day to when (day) {
                    LocalDate.of(2026, 9, 1) -> 4581
                    LocalDate.of(2026, 10, 30) -> 667
                    LocalDate.of(2026, 11, 19) -> 186
                    else -> 1
                }
            }, ReadingStatus.DEFERRED)
        standard + (extra.id to extra)
    }

    fun archive(scenario: DemoScenario) = when (scenario) {
        DemoScenario.MULTIPLE, DemoScenario.MANY -> standard
        DemoScenario.LONG_TEXT -> large
        else -> emptyMap()
    }

    fun edition(ui: ReadingDemoUi, library: FixtureLibrary, id: BookId): DemoEdition? {
        if (id in library.deleted) return null
        archive(ui.scenario)[id]?.let { return library.editions[id] ?: it }
        val source = findEdition(id, library, ui.catalog) ?: return null
        if (id != garden || id in library.editions || source.details.history.size != gardenDates.size) return source
        // Keep the same ranges and IDs in the day sheet, book history and UI-08 editor.
        val history = source.details.history.mapIndexed { i, item -> item.copy(date = gardenDates[i]) }
        return source.copy(details = source.details.copy(history = history),
            draft = source.draft.copy(start = gardenDates.last().toHistoricalDate()))
    }

    fun snapshot(ui: ReadingDemoUi, library: FixtureLibrary): AnalyticsSnapshot {
        val books = ui.catalog.mapNotNull { edition(ui, library, it.id) }
        val entries = books.flatMap { book ->
            book.readingCycles().flatMap { cycle ->
                cycle.history.map { EntryUi(book.id, book.details.title, cycle.id, cycle.label, it) }
            }
        }
        val completions = buildList {
            if (ui.scenario == DemoScenario.HISTORICAL) add("Северный свет · 2024 г. · страницы —")
            if (ui.scenario == DemoScenario.HISTORICAL || archive(ui.scenario).isNotEmpty()) {
                add("Дом бумажных окон · сентябрь 2026 г. · страницы —")
            }
            books.forEach { book ->
                book.readingCycles().filter { it.status == ReadingStatus.COMPLETE }.forEach { cycle ->
                    val pages = cycle.confirmed.value?.let { "${formatCount(it)} стр." } ?: "страницы —"
                    add("${book.details.title} · ${cycle.label} · ${cycle.end.label} · $pages")
                }
            }
            if (ui.scenario == DemoScenario.LONG_TEXT) add("Другие прочтения · 135 циклов · страницы —")
        }
        return AnalyticsSnapshot(today, ui.statistics, entries, ui.reading.books, completions,
            records(ui.scenario), ui.scenario == DemoScenario.HISTORICAL,
            when (ui.scenario) {
                DemoScenario.LONG_TEXT -> 142
                DemoScenario.HISTORICAL -> 2
                else -> if (archive(ui.scenario).isEmpty()) 0 else 7
            },
            library.analyticsEdited || library.deleted.isNotEmpty())
    }

    private fun records(scenario: DemoScenario): Map<Period, BestResults> {
        if (archive(scenario).isEmpty()) return emptyMap()
        val stress = scenario == DemoScenario.LONG_TEXT
        return mapOf(
            Period.TODAY to BestResults("23 ноября", 21, "Ноябрь", 21, 1, "Полуночный квартал", 21),
            Period.WEEK to if (stress) BestResults("19 ноября", 186, "Ноябрь", 280, 7, "Архив фонарей", 191)
                else BestResults("17 ноября", 24, "Ноябрь", 89, 3, "Мастерская ветра", 32),
            Period.MONTH to if (stress) BestResults("30 октября", 667, "Октябрь", 688, 30, "Архив фонарей", 880)
                else BestResults("11 ноября", 24, "Ноябрь", 305, 14, "Атлас тихих открытий", 168),
            Period.QUARTER to if (stress) BestResults("1 сентября", 4657, "Сентябрь", 5116, 90, "Архив фонарей", 5520)
                else BestResults("3 сентября", 90, "Сентябрь", 506, 14, "Голоса воды", 500),
            Period.YEAR to if (stress) BestResults("1 января", 27847, "Январь", 27977, 248, "Архив фонарей", 33505)
                else BestResults("15 марта", 95, "Сентябрь", 506, 14, "Письма с острова", 615),
            Period.ALL to if (stress) BestResults("1 января 2025", 93240, "Январь 2025", 93240, 248, "Архив фонарей", 126745)
                else BestResults("15 марта 2026", 95, "Сентябрь 2026", 506, 14, "Письма с острова", 615),
        )
    }
}
