package ru.gleb.readingjournal.app

import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.book.recordDateInput
import ru.gleb.readingjournal.ui.forms.*

/** Adapt the domain checklist to the existing UI-05 wizard. No draft edits touch Room. */
internal class LocalPageReview(private val plan: PageCountPlan) : ConflictReview {
    private val entry = plan.entry
    private val cycles = entry.cycles.associateBy { it.cycle.id }
    private val positions = entry.notes.withIndex().associate { it.value.id to it.index }
    override val bookTitle = entry.book.title
    override val oldPages = entry.book.pageCount
    override val pages = plan.limit
    override val changes = emptyList<String>()
    override val inconsistentDates = emptyList<String>()
    override val changesCurrentHistory = false
    override val reason = "Сверьте опоры, рубежи, диапазоны и ссылки на страницы с новым объёмом. Все записи останутся в истории."

    private val references = plan.conflicts.keys.associateBy { ref ->
        when (ref) {
            is PageReference.Note -> "${ref.id}-note"
            is PageReference.Initial -> "${ref.cycleId}-initial"
            is PageReference.Reached -> "${ref.cycleId}-reached"
            is PageReference.Range -> "${ref.id}-range"
        }
    }
    override val items = references.map { (key, ref) ->
        val label = ref.cycleId?.let { "Цикл ${cycles.getValue(it).cycle.ordinal}" }
        val value = plan.conflicts.getValue(ref)
        val old = ConflictAnswer(value.first.toString())
        when (ref) {
            is PageReference.Note -> {
                val position = positions.getValue(ref.id)
                val note = entry.notes[position]
                val kind = if (note.kind == BookNoteKind.QUOTE) "Цитата" else "Заметка"
                val preview = note.text.trim().take(80).replace('\n', ' ')
                PageConflict(key, "$kind ${position + 1} · $preview", ConflictKind.REFERENCE, old)
            }
            is PageReference.Initial -> PageConflict(key, "$label · Начальная опора", ConflictKind.INITIAL, old)
            is PageReference.Reached -> PageConflict(key, "$label · Достигнутый рубеж", ConflictKind.REACHED, old)
            is PageReference.Range -> {
                val snapshot = cycles.getValue(ref.cycleId)
                val index = snapshot.records.indexOfFirst { it.input.id == ref.id }
                val date = snapshot.records[index].input.readingDate.recordDateInput()
                PageConflict(key, "$label · Чтение ${index + 1} · $date", ConflictKind.RANGE,
                    old.copy(end = value.last.toString()))
            }
        }
    }

    val defaults = references.mapNotNull { (key, ref) ->
        if (ref is PageReference.Initial && ref.cycleId == entry.cycle?.id && plan.proposedInitial in 0..pages)
            key to ConflictAnswer(plan.proposedInitial.toString()) else null
    }.toMap()

    fun repairs(answers: Map<String, ConflictAnswer>): PageRepairs = buildMap {
        for ((key, answer) in answers) {
            val ref = references.getValue(key)
            if (answer.removePage) {
                put(ref, null)
                continue
            }
            val start = answer.value.toIntOrNull() ?: continue
            val end = if (ref is PageReference.Range) answer.end.toIntOrNull() ?: continue else start
            put(ref, start..end)
        }
    }

    override fun minimumReached(id: String, answers: Map<String, ConflictAnswer>) =
        plan.minimumReached((references.getValue(id) as PageReference.Reached).cycleId, repairs(answers))

    override fun error(item: PageConflict, answers: Map<String, ConflictAnswer>): String? {
        val invalid = super.error(item, answers)
        if (invalid != null) return invalid
        val original = defaults[item.id]
        if (original != null && original != answers[item.id]) return "Измените начальную страницу в форме книги"
        return null
    }

    override fun consequences(answers: Map<String, ConflictAnswer>): List<String> {
        val corrections = repairs(answers)
        return buildList {
            if (corrections.keys.any { it is PageReference.Note }) {
                add("Текст заметок и цитат сохранится. Изменятся только указанные ссылки на страницы.")
            }
            for (snapshot in entry.cycles) {
                val cycle = snapshot.cycle
                if (corrections.keys.none { it.cycleId == cycle.id }) continue
                var order = snapshot.records.maxOfOrNull { it.parts.maxOf(Confirmation::order) } ?: 0L
                val records = snapshot.records.map { fact ->
                    val range = corrections[PageReference.Range(cycle.id, fact.input.id)] ?: return@map fact
                    val input = fact.input.copy(rangeStart = range.first, rangeEnd = range.last)
                    ConfirmedRecord(fact.record.copy(input = input), fact.revisedParts(range) { ++order })
                }
                val before = snapshot.pages
                val after = cycle.projectPages(records)
                add("Цикл ${cycle.ordinal} · Подтверждено страниц · ${before.count} → ${after.count}")
                records.forEachIndexed { index, fact ->
                    val old = before.contributions.getValue(fact.input.id)
                    val next = after.contributions.getValue(fact.input.id)
                    if (old != next) add("Чтение ${index + 1} · ${fact.input.readingDate.recordDateInput()} · $old → $next стр.")
                }
            }
        }
    }
}
