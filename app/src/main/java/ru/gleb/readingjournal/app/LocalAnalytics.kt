package ru.gleb.readingjournal.app

import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.analytics.*
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.overview.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Build once per catalog snapshot. Period changes reuse the attributed rows, including archived cycles. */
internal class LocalActivityIndex(
    entries: List<CatalogEntry>,
    val active: List<ReadingBook> = emptyList(),
    personal: PersonalCollection = PersonalCollection(),
) {
    val activity = ReadingActivity(entries, personal)
    val experience = LocalExperience(activity, entries)
    val books = entries.associate { it.book.id to it.book }
    val days: Map<LocalDate, List<EntryUi>>
    val byBook: Map<BookId, List<EntryUi>>
    private val finished = entries.flatMap { entry ->
        entry.cycles.filter { it.cycle.status == CycleStatus.COMPLETE }.map { entry.book to it }
    }
    val finishedWithRecords = finished.count { (_, cycle) -> cycle.hasRecords }
    val completions = finished.map { (book, cycle) ->
        val end = cycle.cycle.endedOn.field().label
        val pages = if (cycle.cycle.historical && !cycle.hasRecords) "страницы —"
            else pageCount(cycle.pages.count)
        "${book.title} · ${book.author} · Цикл ${cycle.cycle.ordinal} · $end · $pages"
    }

    init {
        days = activity.days.mapValues { (_, day) ->
            day.entries.map { entry ->
                val record = entry.record
                val input = record.input
                val book = books.getValue(input.bookId)
                EntryUi(BookId(book.id.toString()), book.title, CycleId(input.cycleId.toString()),
                    "Цикл ${entry.cycleNumber}",
                    BookReadingSample(input.readingDate, input.pages, entry.pages, record.savedOrder),
                    entry.owned, book.author)
            }
        }
        byBook = days.values.toList().asReversed().asSequence().flatten().groupBy { it.bookId }
    }
}

private val recordMonth = DateTimeFormatter.ofPattern("LLLL uuuu", Locale.forLanguageTag("ru"))

internal class LocalAnalytics(
    val index: LocalActivityIndex,
    calendar: JournalCalendar,
    selection: JournalPeriod,
) : ActivityUi {
    override val today = calendar.today
    override val days = index.days
    override val earliestYear = minOf(days.keys.firstOrNull()?.year ?: today.year, today.year)
    override val historical = index.activity.missingHistory
    private val totals = index.activity.period(calendar, selection)
    override val completions = index.completions
    override val comparison by lazy {
        val selected = days.entries.toList().asReversed().asSequence()
            .filter { it.key in totals.window }.flatMap { it.value.asSequence() }.toList()
        compareReadingBooks(index.active, selected)
    }
    override val recordResults by lazy {
        val all = index.activity.best(calendar.window(JournalPeriod.ALL))
        val selected = if (selection == JournalPeriod.ALL) all else index.activity.best(totals.window)
        val partialMonth = selected?.month?.subject?.let { month ->
            month.atDay(1) !in totals.window || month.atEndOfMonth() !in totals.window
        } ?: false
        val coverage = when {
            historical && all == null -> "Число страниц исторических прочтений неизвестно."
            all == null -> "Нет подтверждённых страниц. Рекордов пока нет."
            else -> "В рекордах учтены только подтверждённые страницы."
        }
        val completionCoverage = if (completions.isEmpty()) "" else {
            "Записи есть у ${formatCount(index.finishedWithRecords)} из " +
                "${formatCount(completions.size)} завершённых прочтений. "
        }
        RecordsUi(all?.toScreen(), selected?.toScreen(), partialMonth, completionCoverage + coverage)
    }

    private fun ReadingBests.toScreen(): BestResults {
        val edition = index.books.getValue(book.subject)
        return BestResults(day.subject.dateLabel(), day.pages, month.subject.format(recordMonth), month.pages,
            streak, "${edition.title} · ${edition.author}", book.pages)
    }
    private val start = totals.window.firstInclusive ?: days.keys.firstOrNull() ?: today
    private val pageNote = when {
        !historical -> null
        selection == JournalPeriod.ALL && totals.pages == 0L -> "Число страниц исторических прочтений неизвестно."
        else -> "Учтены только подтверждённые страницы. У части прочтений нет записей."
    }
    private val completionNote = when {
        !totals.limitedPrecision -> null
        selection == JournalPeriod.YEAR -> "Прочтения без даты учтены только за всё время."
        else -> "За этот период учтены завершения с точным днём."
    }
    val achievements = index.experience.present(Period.entries.single { it.journal == selection }, totals.window)
    override val statistics = StatisticsUi(
        xp = achievements.xp,
        streak = index.activity.streaks(today).current,
        period = achievements.period,
        snapshot = PeriodSnapshot(
            MetricUi(totals.pages.takeUnless { it == 0L && historical && selection == JournalPeriod.ALL }, pageNote),
            MetricUi(totals.completions.toLong(), completionNote),
        ),
    )

    override fun windows(grouping: Grouping): List<List<ChartBar>> =
        if (totals.hasEntries) chartWindows(grouping, start, today, days) else emptyList()
}
