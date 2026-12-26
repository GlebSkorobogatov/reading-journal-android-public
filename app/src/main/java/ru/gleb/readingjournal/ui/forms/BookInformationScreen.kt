package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import ru.gleb.readingjournal.ui.designsystem.coverPainter
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.formatCount

@Composable
internal fun BookInformationScreen(
    bookId: BookId,
    book: BookDraft,
    tags: List<String>,
    added: LocalDate,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    FormPage("Информация о книге", onBack, Modifier.testTag("book-info"), onEdit = onEdit) {
        BookSummary(bookId, book)
        if (book.hasExtras) {
            SectionHeading("Дополнительные сведения")
            if (book.format != BookFormat.UNSPECIFIED) InformationRow("Формат", book.format.label)
            InformationRow("Издательство", book.publisher)
            InformationRow("Год издания", book.publicationYear)
            InformationRow("Переводчик", book.translator)
            InformationRow("ISBN", book.isbn)
            InformationRow("Издание / редакция", book.edition)
        }
        if (tags.isNotEmpty()) {
            SectionHeading("Теги")
            Text(tags.joinToString(" · "), style = JournalType.body)
        }
        SectionHeading("Даты")
        InformationRow("Добавление книги", added.dateLabel())
        if (book.status != ReadingStatus.WANTED || book.historical) {
            if (book.status == ReadingStatus.WANTED) Text("Последнее прочтение", style = JournalType.card)
            InformationRow("Начало чтения", book.start.label)
            InformationRow("Завершение чтения",
                if (book.historical) book.end.label else "Цикл не завершён")
        }
        if (onDelete != null) JournalButton("Удалить книгу", onDelete, Modifier.fillMaxWidth(), kind = ButtonKind.DANGER)
    }
}

@Composable
private fun BookSummary(bookId: BookId, book: BookDraft) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = minOf(96.dp, maxWidth / 4)
        // Keep the title and author legible when only a few letters would fit beside the cover.
        val narrow = maxWidth - width - Space.lg < with(LocalDensity.current) { JournalType.book.fontSize.toDp() * 7 }
        Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                JournalCover(book.title, book.author, bookId.value, Modifier.width(width).testTag("info-cover"),
                    painter = coverPainter(book.cover, book.coverKey))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (!narrow) TitleAndAuthor(book)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.md),
                        verticalArrangement = Arrangement.spacedBy(Space.xs), itemVerticalAlignment = Alignment.CenterVertically) {
                        book.status?.let { JournalStatus(it) }
                        val pages = book.pages.toIntOrNull()?.let { "${formatCount(it)} стр." } ?: "Объём неизвестен"
                        Text(pages, Modifier.testTag("info-pages"), style = JournalType.secondary)
                    }
                }
            }
            if (narrow) TitleAndAuthor(book)
        }
    }
}

@Composable
private fun TitleAndAuthor(book: BookDraft) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(book.title, Modifier.testTag("info-title").semantics { heading() }, style = JournalType.book)
        Text(book.author, Modifier.testTag("info-author"),
            style = JournalType.body, color = LocalJournalColors.current.textSecondary)
    }
}

@Composable
private fun SectionHeading(title: String) {
    HorizontalDivider(Modifier.padding(top = Space.xs), thickness = Metric.border, color = LocalJournalColors.current.outline)
    Text(title, Modifier.semantics { heading() }, style = JournalType.section)
}

@Composable
private fun InformationRow(label: String, value: String) {
    if (value.isBlank()) return
    FlowRow(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(Space.xs),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.padding(end = Space.md), style = JournalType.secondary,
            color = LocalJournalColors.current.textSecondary)
        Text(value, style = JournalType.body)
    }
}
