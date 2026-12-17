package ru.gleb.readingjournal.domain.model

import java.time.LocalDate
import java.util.TreeSet
import java.util.UUID

internal sealed interface PageChange {
    data class Position(val page: Int, val day: LocalDate, val expectedStart: Int? = null) : PageChange
    data class Range(val pages: IntRange, val day: LocalDate) : PageChange
    data class Edit(val recordId: UUID, val revision: Long, val pages: IntRange, val day: LocalDate) : PageChange
    data class Delete(val recordId: UUID, val revision: Long) : PageChange
}

/** For either kind of creation the command ID becomes the durable reading record ID. */
internal data class PageCommand(val id: UUID, val bookId: UUID, val cycleId: UUID, val change: PageChange)

internal val RecordInput.pages get() = rangeStart..rangeEnd

internal data class Confirmation(val pages: IntRange, val order: Long) {
    init { require(!pages.isEmpty() && pages.first > 0 && order > 0) }
}

internal data class ConfirmedRecord(val record: ReadingRecord, val parts: List<Confirmation>) {
    val input get() = record.input

    init {
        // The partition must cover the entire source, including pages currently owned by a neighbour.
        var next = input.rangeStart.toLong()
        for (part in parts) {
            require(part.pages.first.toLong() == next && part.order >= record.savedOrder)
            next = part.pages.last.toLong() + 1
        }
        require(next == input.rangeEnd.toLong() + 1)
    }

    /** Keep the intersection at its own priorities. A removed and later restored page is new. */
    fun revisedParts(range: IntRange, nextOrder: () -> Long): List<Confirmation> {
        require(!range.isEmpty() && range.first > 0)
        if (range == input.pages) return parts
        val first = maxOf(range.first, input.rangeStart)
        val last = minOf(range.last, input.rangeEnd)
        if (first > last) return listOf(Confirmation(range, nextOrder()))
        val fresh by lazy(nextOrder)
        return buildList {
            if (range.first < first) add(Confirmation(range.first until first, fresh))
            for (part in parts) {
                val retained = maxOf(first, part.pages.first)..minOf(last, part.pages.last)
                if (!retained.isEmpty()) add(Confirmation(retained, part.order))
            }
            if (last < range.last) add(Confirmation(last + 1..range.last, fresh))
        }
    }
}

internal data class OwnedPages(val pages: IntRange, val recordId: UUID, val day: LocalDate)

internal data class CyclePages(
    val anchor: Int,
    val confirmed: List<IntRange>,
    val owners: List<OwnedPages>,
    val contributions: Map<UUID, Int>,
) {
    val count = confirmed.sumOf { it.last - it.first + 1 }

    fun newRecord(command: PageCommand, limit: Int, calendar: JournalCalendar): RecordInput? {
        val range: IntRange
        val day: LocalDate
        val origin: RecordOrigin
        when (val change = command.change) {
            is PageChange.Position -> {
                day = change.day
                calendar.requireReadingDay(day)
                require(change.page in 1..limit)
                if (change.page <= anchor) return null
                require(change.expectedStart == null || change.expectedStart == anchor + 1) { "Stale anchor" }
                range = anchor + 1..change.page
                origin = RecordOrigin.POSITION
            }
            is PageChange.Range -> {
                day = change.day
                calendar.requireReadingDay(day)
                range = change.pages
                require(range.first > 0 && !range.isEmpty() && range.last <= limit)
                if (confirmed.any { range.first >= it.first && range.last <= it.last }) return null
                origin = RecordOrigin.RANGE
            }
            else -> error("Expected a new reading")
        }
        return RecordInput(command.id, command.bookId, command.cycleId, day, range.first, range.last, origin)
    }
}

private data class Edge(val at: Long, val opening: Boolean, val order: Long, val input: RecordInput)

/** Sweep half-open boundaries. Even an Int.MAX_VALUE volume needs only two edges per part. */
internal fun ReadingCycle.projectPages(records: List<ConfirmedRecord>): CyclePages {
    val edges = mutableListOf<Edge>()
    val counts = mutableMapOf<UUID, Int>()
    for ((record, parts) in records) {
        val input = record.input
        require(input.cycleId == id && input.bookId == bookId && counts.put(input.id, 0) == null)
        for ((pages, order) in parts) {
            edges += Edge(pages.first.toLong(), true, order, input)
            edges += Edge(pages.last.toLong() + 1, false, order, input)
        }
    }
    edges.sortWith(compareBy<Edge> { it.at }.thenBy { it.opening })
    val active = TreeSet(compareBy<Edge> { it.order }.thenBy { it.input.id })
    val owners = mutableListOf<OwnedPages>()
    val ranges = mutableListOf<IntRange>()
    var start = 1L
    for (edge in edges) {
        if (start < edge.at && active.isNotEmpty()) {
            val owner = active.first().input
            val end = (edge.at - 1).toInt()
            counts[owner.id] = counts.getValue(owner.id) + (edge.at - start).toInt()
            val previous = owners.lastOrNull()
            if (previous?.recordId == owner.id && previous.pages.last + 1L == start) {
                owners[owners.lastIndex] = previous.copy(pages = previous.pages.first..end)
            } else owners += OwnedPages(start.toInt()..end, owner.id, owner.readingDate)
            val range = ranges.lastOrNull()
            if (range != null && range.last + 1L == start) ranges[ranges.lastIndex] = range.first..end
            else ranges += start.toInt()..end
        }
        check(if (edge.opening) active.add(edge) else active.remove(edge))
        start = edge.at
    }
    return CyclePages(maxOf(initialAnchor, ranges.lastOrNull()?.last ?: 0), ranges, owners, counts)
}
