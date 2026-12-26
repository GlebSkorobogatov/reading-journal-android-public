package ru.gleb.readingjournal.ui.analytics

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import ru.gleb.readingjournal.ui.book.recordLabel
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.overview.*

@Composable
internal fun AnalyticsPage(
    destination: StatisticsDestination,
    data: ActivityUi,
    onBook: ((BookId) -> Unit)?,
    onEdit: (EntryUi) -> Unit,
) {
    val chrome = LocalChromeObstruction.current
    Column(Modifier.chromeScroll().fillMaxSize().testTag("page-${destination.route}")
        .verticalScroll(rememberScrollState())
        .padding(start = Space.lg, end = Space.lg, bottom = chrome.bottom + Space.lg, top = chrome.top + Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md)) {
        if (destination != StatisticsDestination.CALENDAR) {
            Text("Период обзора: ${data.period.label}", Modifier.testTag("analytics-period"),
                style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
        }
        data.notice?.let { Caption(it) }
        when (destination) {
            StatisticsDestination.DYNAMICS -> ReadingDynamics(data, onBook)
            StatisticsDestination.CALENDAR -> ActivityCalendar(data, onBook, onEdit)
            StatisticsDestination.RECORDS -> ReadingRecords(data.period, data.recordResults)
            StatisticsDestination.ACHIEVEMENTS -> error("Separate destination")
        }
    }
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = JournalType.caption, color = LocalJournalColors.current.textSecondary)
}

@Composable
internal fun IntervalArrows(
    label: String,
    previous: String,
    next: String,
    tag: String,
    canPrevious: Boolean,
    canNext: Boolean,
    onStep: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        JournalIconButton(previous, { onStep(-1) }, Modifier.testTag("$tag-previous"), enabled = canPrevious) {
            LineIcon("Предыдущий период")
        }
        Text(label, Modifier.weight(1f).testTag("$tag-interval").semantics { liveRegion = LiveRegionMode.Polite },
            style = JournalType.card, textAlign = TextAlign.Center)
        JournalIconButton(next, { onStep(1) }, Modifier.testTag("$tag-next"), enabled = canNext) {
            LineIcon("Следующий период")
        }
    }
}

internal fun pageCount(count: Number?) = count?.let { "${formatCount(it.toLong())} стр." } ?: "— · вклад неизвестен"

@Composable
internal fun EntrySheet(
    title: String,
    entries: List<EntryUi>,
    close: () -> Unit,
    onBook: ((BookId) -> Unit)? = null,
    onEdit: ((EntryUi) -> Unit)? = null,
    comparison: ReadingBook? = null,
) {
    JournalSheet(close, fullyExpanded = true) {
        Text(title, Modifier.testTag("details-heading").semantics { heading() }, style = JournalType.section)
        Text("Новые подтверждённые страницы · ${pageCount(entries.totalPages())}",
            Modifier.testTag("details-pages"), style = JournalType.card)
        if (comparison != null) {
            Caption(comparison.author)
            val progress = ReachedProgress(comparison.reachedPage, comparison.totalPages)
            Text(progress.label, style = JournalType.secondary)
            JournalProgressTrack(progress.fraction, "Достигнутый рубеж")
            if (onBook != null) BookLink(comparison.id, comparison.title, onBook)
        }
        if (entries.isEmpty()) Text("Нет записей чтения за этот период", style = JournalType.secondary)
        entries.groupBy { it.bookId }.forEach { (id, group) ->
            val name = group.first().title
            if (comparison == null && (onBook != null || group.first().author != null)) {
                HorizontalDivider(color = LocalJournalColors.current.outline)
                Text("$name · ${pageCount(group.totalPages())}", Modifier.semantics { heading() },
                    style = JournalType.card)
                group.first().author?.let { Caption(it) }
                if (onBook != null) BookLink(id, name, onBook)
            }
            group.forEach { entry ->
                val sample = entry.sample
                val key = "${id.value}-${entry.cycleId.value}-${sample.id}"
                Column(Modifier.testTag("entry-$key"), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Caption("${entry.cycle} · ${sample.date.dateLabel()}")
                    Text("Страницы ${sample.range.recordLabel()}", style = JournalType.body)
                    Text("Новых · ${pageCount(sample.pageCount)}", style = JournalType.secondary)
                    entry.owned?.takeUnless { it == listOf(sample.range) }?.let { ranges ->
                        Caption(if (ranges.isEmpty()) "Все страницы уже учтены в других записях."
                            else "Учтены страницы " + ranges.joinToString { it.recordLabel() })
                    }
                    if (onEdit != null) JournalButton("Изменить запись", { onEdit(entry) },
                        Modifier.testTag("edit-$key").semantics {
                            contentDescription = "Изменить запись «$name», ${entry.cycle}, страницы ${sample.range.recordLabel()}"
                        }, kind = ButtonKind.TEXT)
                }
            }
        }
    }
}

@Composable
private fun BookLink(id: BookId, name: String, open: (BookId) -> Unit) {
    JournalButton("Статистика книги", { open(id) }, Modifier.testTag("statistics-${id.value}")
        .semantics { contentDescription = "Статистика книги «$name»" }, kind = ButtonKind.SECONDARY)
}

@Composable
private fun ReadingRecords(period: Period, records: RecordsUi) {
    val cards = listOf<Pair<String, (BestResults, Boolean) -> String>>(
        "Лучший день по страницам" to { r, _ -> "${r.day} · ${pageCount(r.dayPages)}" },
        "Лучший месяц по страницам" to { r, clipped ->
            "${r.month} · ${pageCount(r.monthPages)}" + if (clipped) " за часть месяца" else ""
        },
        "Самая длинная серия" to { r, _ -> "${r.streak} ${plural(r.streak, "день", "дня", "дней")}" },
        "Книга с наибольшим количеством прочитанных страниц" to { r, _ -> "${r.book} · ${pageCount(r.bookPages)}" },
    )
    cards.forEachIndexed { index, (title, result) ->
        JournalCard(Modifier.fillMaxWidth().testTag("record-$index")) {
            Text(title, Modifier.semantics { heading() }, style = JournalType.card)
            Text("За всё время · ${records.all?.let { result(it, false) } ?: "—"}", style = JournalType.secondary)
            if (period != Period.ALL) {
                Text("${period.label} · ${records.selected?.let { result(it, records.partialMonth) } ?: "—"}",
                    style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
            }
        }
    }
    Caption(records.coverage, Modifier.testTag("records-coverage"))
}
