package ru.gleb.readingjournal.ui.forms

import java.time.format.DateTimeFormatter
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.BookReadingCycle
internal data class ConflictResult(
    val reached: Int?,
    val history: List<BookReadingSample>,
    val initial: Int,
    val corrections: Map<String, ConflictAnswer>,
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

/** Demo-only fixture resolution. Local edits use the same fields and review components. */
internal class ConflictPlan(
    private val book: BookDetails,
    override val pages: Int,
    private val initial: Int,
    private val previous: Map<String, ConflictAnswer>,
    override val items: List<PageConflict>,
    override val changes: List<String>,
    override val inconsistentDates: List<String>,
    private val archives: List<ArchivePages>,
) : ConflictReview {
    override val summary = "Статус книги останется прежним. Вы примените черновик и исправления только в демонстрации."
    override val oldPages = book.progress.pages
    override val bookTitle = "Демонстрация · ${book.title}"
    override val changesCurrentHistory = book.history.indices.any { index -> items.any { it.id == historyId(index) } }
    override val reason = when {
        initial > (book.progress.reached ?: initial) ->
            "Новая опора выше достигнутого рубежа. Исправьте рубеж и проверьте все страницы с учётом нового объёма."
        else -> "Эти страницы выходят за пределы нового объёма. Исправьте каждую строку. Записи останутся в истории."
    }

    override fun consequences(answers: Map<String, ConflictAnswer>) = buildList {
        if (changesCurrentHistory) add("После правки диапазонов текущего цикла число подтверждённых страниц и вклад записей " +
            "будут недоступны до пересчёта.")
        add("В функциональной версии объём и связанные исправления сохранятся одной атомарной операцией " +
            "с пересчётом прогресса, карты, статистики, XP и достижений.")
    }

    override fun minimumReached(id: String, answers: Map<String, ConflictAnswer>): Int {
        fun linked(key: String, existing: Int): Int =
            if (items.any { it.id == key }) answers[key]?.lastPage()?.takeIf { it in 0..pages } ?: 0
            else existing
        return when (id) {
            CURRENT -> book.history.foldIndexed(initial) { index, min, entry ->
                maxOf(min, linked(historyId(index), entry.range.last))
            }
            else -> {
                val archive = archives.firstOrNull { it.reachedId == id }
                if (archive != null) {
                    archive.cycle.history.foldIndexed(linked(archive.initialId, archive.cycle.initial)) { index, minimum, entry ->
                        maxOf(minimum, linked(archive.rangeId(index), entry.range.last))
                    }
                } else {
                    val key = if (id == "first") "anchor" else "range"
                    val existing = previous[key] ?: atlasExamples.first { it.id == key }.old
                    linked(key, checkNotNull(existing.lastPage()))
                }
            }
        }
    }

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
    earlierCycles: List<BookReadingCycle> = emptyList(),
): ConflictPlan? {
    val pages = draft.pages.trim().toIntOrNull() ?: return null
    val initial = draft.initial.trim().toIntOrNull() ?: return null
    val oldInitial = original.initial.toIntOrNull()
    val reached = book.progress.reached
    val hasHistory = book.history.isNotEmpty()
    val changes = buildList {
        if (initial != oldInitial) add("Начальная опора · $oldInitial → $initial")
        if (draft.historical && draft.start != original.start) add("Начало · ${original.start.label} → ${draft.start.label}")
        if (draft.historical && draft.end != original.end) add("Завершение · ${original.end.label} → ${draft.end.label}")
    }
    val cycle = if (book.cycleNumber > 1) "Цикл ${book.cycleNumber}" else "Цикл книги"
    val archives = earlierCycles.filterNot { book.id.value == "library-1" && it.number <= 2 }.map(::ArchivePages)
    val items = buildList {
        if (book.id.value == "library-1") {
            for (example in atlasExamples) {
                val old = previous[example.id] ?: example.old
                if (!old.removePage && checkNotNull(old.lastPage()) > pages) add(example.copy(old = old))
            }
        }
        archives.flatMap { it.conflicts(pages) }.forEach(::add)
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
        draft.historical && (draft.start.compareKnown(it.date) > 0 || draft.end.compareKnown(it.date) < 0)
    }.map { "$cycle · ${it.date.format(dayFormat)} · стр. ${it.range.first}–${it.range.last}" }
    return ConflictPlan(book, pages, initial, previous, items, changes, inconsistentDates, archives)
}

internal class ArchivePages(val cycle: BookReadingCycle) {
    val initialId = "${cycle.id.value}-initial"
    val reachedId = "${cycle.id.value}-reached"
    fun rangeId(index: Int) = "${cycle.id.value}-range-$index"

    fun conflicts(pages: Int): List<PageConflict> = buildList {
        val label = cycle.label
        if (cycle.initial > pages) {
            add(PageConflict(initialId, "$label · Начальная опора", ConflictKind.INITIAL, ConflictAnswer("${cycle.initial}")))
        }
        cycle.progress.reached?.takeIf { it > pages }?.let {
            add(PageConflict(reachedId, "$label · Достигнутый рубеж", ConflictKind.REACHED, ConflictAnswer("$it")))
        }
        cycle.history.forEachIndexed { index, entry ->
            if (entry.range.last > pages) {
                add(PageConflict(rangeId(index), "$label · Чтение ${entry.date.format(dayFormat)}",
                    ConflictKind.RANGE, ConflictAnswer("${entry.range.first}", "${entry.range.last}")))
            }
        }
    }
}
