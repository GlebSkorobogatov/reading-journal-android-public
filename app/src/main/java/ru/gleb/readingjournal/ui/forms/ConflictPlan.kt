package ru.gleb.readingjournal.ui.forms

import java.time.format.DateTimeFormatter
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingSample

/** Only the UI-05 fixtures. The functional phase owns discovery, transactions and projections. */
internal data class ConflictAnswer(
    val value: String = "",
    val end: String = "",
    val removePage: Boolean = false,
) {
    val label: String get() = when {
        removePage -> "без номера страницы"
        end.isNotEmpty() -> "$value–$end"
        else -> value
    }
}

internal data class ConflictResult(
    val reached: Int?,
    val history: List<BookReadingSample>,
    val initial: Int,
    val corrections: Map<String, ConflictAnswer>,
)

internal enum class ConflictKind { INITIAL, REACHED, RANGE, REFERENCE }

internal data class PageConflict(
    val id: String,
    val label: String,
    val kind: ConflictKind,
    val old: ConflictAnswer,
)

private const val CURRENT = "current"
private fun historyId(index: Int) = "entry-$index"
private val dayFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy")

// Book library-1 has two previous cycles and two book-wide entries. Their page
// references are absent from UI-04, so keep only these six extra demo values.
private val atlasExamples = listOf(
    PageConflict("anchor", "Цикл 1 · Начальная опора", ConflictKind.INITIAL, ConflictAnswer("420")),
    PageConflict("first", "Цикл 1 · Достигнутый рубеж", ConflictKind.REACHED, ConflictAnswer("480")),
    PageConflict("second", "Цикл 2 · Достигнутый рубеж", ConflictKind.REACHED, ConflictAnswer("460")),
    PageConflict("range", "Цикл 2 · Диапазон чтения", ConflictKind.RANGE, ConflictAnswer("446", "460")),
    PageConflict("note", "Заметка · Страница", ConflictKind.REFERENCE, ConflictAnswer("445")),
    PageConflict("quote", "Цитата · Страница", ConflictKind.REFERENCE, ConflictAnswer("470")),
)

private fun ConflictAnswer.lastPage() = end.ifEmpty { value }.toIntOrNull()

internal fun String.pageWithin(min: Int, pages: Int): Int? =
    toIntOrNull()?.takeIf { it in min..pages && all(Char::isDigit) }

internal class ConflictPlan(
    private val book: BookDetails,
    val pages: Int,
    private val initial: Int,
    private val previous: Map<String, ConflictAnswer>,
    val items: List<PageConflict>,
    val changes: List<String>,
    val inconsistentDates: List<String>,
) {
    val oldPages = book.progress.pages
    val bookTitle = book.title
    val changesCurrentHistory = book.history.indices.any { index -> items.any { it.id == historyId(index) } }
    val reason = when {
        initial > (book.progress.reached ?: initial) ->
            "Новая опора выше достигнутого рубежа. Исправьте рубеж и проверьте все страницы с учётом нового объёма."
        else -> "Эти страницы выходят за пределы нового объёма. Исправьте каждую строку. Записи останутся в истории."
    }

    /** Validate the linked values together. Changing an earlier answer can invalidate a later one. */
    fun error(item: PageConflict, answers: Map<String, ConflictAnswer>): String? {
        val answer = answers[item.id] ?: return "Укажите исправление"
        if (answer.removePage) {
            return if (item.kind == ConflictKind.REFERENCE && answer.value.isEmpty() && answer.end.isEmpty()) null
            else "Проверьте номер страницы"
        }
        if (item.kind != ConflictKind.RANGE && answer.end.isNotEmpty()) return "Укажите одно значение"
        val min = when (item.kind) {
            ConflictKind.INITIAL -> 0
            ConflictKind.REACHED -> minimumReached(item.id, answers)
            else -> 1
        }
        val value = answer.value.pageWithin(min, pages)
        if (value == null) {
            return if (item.kind == ConflictKind.REACHED && min > 0) {
                "С учётом опоры и диапазонов укажите рубеж от $min до $pages"
            } else "Укажите целое число от $min до $pages"
        }
        if (item.kind == ConflictKind.RANGE) {
            if (answer.end.pageWithin(value, pages) == null) {
                return "Укажите конец диапазона от $value до $pages"
            }
        }
        return null
    }

    private fun minimumReached(id: String, answers: Map<String, ConflictAnswer>): Int {
        fun linked(key: String, existing: Int): Int =
            if (items.any { it.id == key }) answers[key]?.lastPage()?.takeIf { it in 0..pages } ?: 0
            else existing
        return when (id) {
            CURRENT -> book.history.foldIndexed(initial) { index, min, entry ->
                maxOf(min, linked(historyId(index), entry.range.last))
            }
            else -> {
                val key = if (id == "first") "anchor" else "range"
                val existing = previous[key] ?: atlasExamples.first { it.id == key }.old
                linked(key, checkNotNull(existing.lastPage()))
            }
        }
    }

    fun valid(answers: Map<String, ConflictAnswer>) =
        inconsistentDates.isEmpty() && items.all { error(it, answers) == null }

    /** Return one proposed snapshot. Neither showing the summary nor abandoning it mutates a book. */
    fun resolve(answers: Map<String, ConflictAnswer>): ConflictResult {
        require(valid(answers))
        val approved = items.associate { it.id to answers.getValue(it.id) }
        val history = book.history.mapIndexed { index, entry ->
            val answer = approved[historyId(index)] ?: return@mapIndexed entry
            val range = answer.value.toInt()..answer.end.toInt()
            entry.copy(range = range, pageCount = range.last - range.first + 1)
        }
        return ConflictResult(
            reached = approved[CURRENT]?.value?.toInt() ?: book.progress.reached,
            history = history,
            initial = initial,
            corrections = previous + approved,
        )
    }
}

/** Called after field validation. Only the sample rows and visible UI-04 history participate. */
internal fun conflictPlan(
    book: BookDetails,
    original: BookDraft,
    draft: BookDraft,
    previous: Map<String, ConflictAnswer>,
): ConflictPlan? {
    val pages = draft.pages.trim().toIntOrNull() ?: return null
    val initial = draft.initial.trim().toIntOrNull() ?: return null
    val oldInitial = original.initial.toIntOrNull()
    val reached = book.progress.reached
    val hasHistory = book.history.isNotEmpty()
    val changes = buildList {
        if (initial != oldInitial) add("Начальная опора · $oldInitial → $initial")
        if (draft.start != original.start) add("Начало · ${original.start.label} → ${draft.start.label}")
        if (draft.end != original.end) add("Завершение · ${original.end.label} → ${draft.end.label}")
    }
    val cycle = if (book.id.value == "library-1") "Цикл 3" else "Цикл книги"
    val items = buildList {
        if (book.id.value == "library-1") {
            for (example in atlasExamples) {
                val old = previous[example.id] ?: example.old
                if (!old.removePage && checkNotNull(old.lastPage()) > pages) add(example.copy(old = old))
            }
        }
        // A book whose progress comes only from the initial position already has its
        // new value explicitly supplied in the form. Independent milestones need a decision.
        if (reached != null && (hasHistory || reached != oldInitial) && reached !in initial..pages) {
            add(PageConflict(CURRENT, "$cycle · Достигнутый рубеж", ConflictKind.REACHED, ConflictAnswer("$reached")))
        }
        book.history.forEachIndexed { index, entry ->
            if (entry.range.last > pages) {
                add(PageConflict(historyId(index), "$cycle · Чтение ${entry.date.format(dayFormat)}",
                    ConflictKind.RANGE, ConflictAnswer(entry.range.first.toString(), entry.range.last.toString())))
            }
        }
    }
    if (items.isEmpty() && (!hasHistory || changes.isEmpty())) return null
    val inconsistentDates = book.history.filter {
        draft.start.compareKnown(it.date) > 0 || draft.end.compareKnown(it.date) < 0
    }.map { "$cycle · ${it.date.format(dayFormat)} · стр. ${it.range.first}–${it.range.last}" }
    return ConflictPlan(book, pages, initial, previous, items, changes, inconsistentDates)
}
