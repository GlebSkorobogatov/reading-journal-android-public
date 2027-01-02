package ru.gleb.readingjournal.domain.model

import java.util.UUID

/** IDs address actual facts, including two overlapping records on the same day. */
internal sealed interface PageReference {
    val cycleId: UUID? get() = null
    data class Note(val id: UUID) : PageReference
    data class Initial(override val cycleId: UUID) : PageReference
    data class Reached(override val cycleId: UUID) : PageReference
    data class Range(override val cycleId: UUID, val id: UUID) : PageReference
}

// A present null answer explicitly detaches a note. An absent key is unresolved.
internal typealias PageRepairs = Map<PageReference, IntRange?>

/** Derive the same checklist from the displayed and, at commit, the freshly read snapshot. */
internal class PageCountPlan(val entry: CatalogEntry, val limit: Int, val proposedInitial: Int) {
    private val current = requireNotNull(entry.cycle)

    val conflicts: Map<PageReference, IntRange> = buildMap {
        for (note in entry.notes) {
            val page = note.page ?: continue
            if (page > limit) put(PageReference.Note(note.id), page..page)
        }
        for (snapshot in entry.cycles) {
            val cycle = snapshot.cycle
            val initial = cycle.initialAnchor
            val reached = cycle.reachedMax
            val changing = cycle.id == current.id && initial != proposedInitial
            val independent = snapshot.hasRecords || reached != initial || entry.cycles.size > 1
            if (initial > limit || (changing && independent)) {
                put(PageReference.Initial(cycle.id), initial..initial)
            }
            if (reached != null && (reached > limit || (changing && independent && proposedInitial > reached))) {
                put(PageReference.Reached(cycle.id), reached..reached)
            }
            for (fact in snapshot.records) {
                if (fact.input.rangeEnd > limit) {
                    put(PageReference.Range(cycle.id, fact.input.id), fact.input.pages)
                }
            }
        }
    }

    fun minimumReached(cycleId: UUID, answers: PageRepairs): Int {
        val data = entry.cycles.first { it.cycle.id == cycleId }
        fun end(ref: PageReference, existing: Int) =
            if (ref in conflicts) answers[ref]?.last?.takeIf { it in 0..limit } ?: 0 else existing
        val base = end(PageReference.Initial(cycleId), data.cycle.initialAnchor)
        return data.records.fold(base) { maximum, record ->
            maxOf(maximum, end(PageReference.Range(cycleId, record.input.id), record.input.rangeEnd))
        }
    }

    fun valid(answers: PageRepairs): Boolean = answers.keys == conflicts.keys && answers.all { (ref, value) ->
        if (value == null) return@all ref is PageReference.Note
        if (value.isEmpty() || value.last > limit) return@all false
        when (ref) {
            is PageReference.Note -> value.first == value.last && value.first >= 1
            is PageReference.Range -> value.first >= 1
            is PageReference.Initial -> value.first == value.last && value.first >= 0 &&
                (ref.cycleId != current.id || value.first == proposedInitial)
            is PageReference.Reached -> value.first == value.last && value.first >= minimumReached(ref.cycleId, answers)
        }
    }
}
