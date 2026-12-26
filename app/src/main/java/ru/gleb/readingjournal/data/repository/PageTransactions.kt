package ru.gleb.readingjournal.data.repository

import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.domain.model.*
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import java.util.UUID

internal fun List<RecordRow>.withParts(spans: List<ConfirmationSpan>): List<ConfirmedRecord> {
    val parts = spans.groupBy({ it.recordId }, { Confirmation(it.rangeStart..it.rangeEnd, it.confirmationOrder) })
    return map { ConfirmedRecord(it.toRecord(), parts.getValue(it.input.id)) }
}

internal suspend fun JournalDao.confirmations(cycleId: UUID) = records(cycleId).withParts(cycleSpans(cycleId))

internal fun RecordInput.creation() = PageCommand(id, bookId, cycleId, when (origin) {
    RecordOrigin.POSITION -> PageChange.Position(rangeEnd, readingDate, rangeStart)
    RecordOrigin.RANGE -> PageChange.Range(pages, readingDate)
})

private fun PageCommand.receipt(): PageReceipt {
    val payload = when (val op = change) {
        is PageChange.Position -> "position/${op.page}/${op.day}/${op.expectedStart}"
        is PageChange.Range -> "range/${op.pages}/${op.day}"
        is PageChange.Edit -> "edit/${op.recordId}/${op.revision}/${op.pages}/${op.day}"
        is PageChange.Delete -> "delete/${op.recordId}/${op.revision}"
    }
    val digest = MessageDigest.getInstance("SHA-256").digest("$bookId/$cycleId/$payload".toByteArray())
    return PageReceipt(id, cycleId, Base64.getEncoder().encodeToString(digest))
}

/** One counter for original confirmations and newly introduced portions of edited ranges. */
internal class ConfirmationOrder(private val settings: SettingsRow) {
    private var last = settings.lastOrder
    fun next(): Long = Math.addExact(last, 1L).also { last = it }

    suspend fun persist(dao: JournalDao) {
        if (last != settings.lastOrder || !settings.zoneLocked) {
            check(dao.update(settings.copy(lastOrder = last, zoneLocked = true)) == 1)
        }
    }
}

/** Called only inside the surrounding record or page-count transaction. */
internal suspend fun JournalDao.revise(
    old: ConfirmedRecord, day: LocalDate, range: IntRange, now: Instant, order: ConfirmationOrder,
): ReadingRecord {
    val input = old.input.copy(readingDate = day, rangeStart = range.first, rangeEnd = range.last)
    if (receipt(input.id) == null) insert(old.input.creation().receipt())
    val record = old.record
    val row = RecordRow(input, record.anchorAtSave, record.savedOrder, record.createdAt, now)
    check(update(row) == 1)
    if (range != old.input.pages) {
        val parts = old.revisedParts(range, order::next)
        check(clearSpans(input.id) == old.parts.size)
        for ((pages, priority) in parts) insert(ConfirmationSpan(input.id, pages.first, pages.last, priority))
    }
    return row.toRecord()
}

internal suspend fun JournalDao.applyCommand(command: PageCommand, clock: Clock): ReadingRecord? {
    val (id, bookId, cycleId, change) = command
    val token = command.receipt()
    val target = when (change) {
        is PageChange.Edit -> change.recordId
        is PageChange.Delete -> change.recordId
        else -> id
    }
    receipt(id)?.let {
        require(it == token) { "Command ID reused with different content" }
        return record(target)?.toRecord()
    }
    record(id)?.let {
        // Pre-v4 creations do not yet have receipts.
        require(it.input.creation() == command)
        return it.toRecord()
    }
    val stored = requireNotNull(cycle(bookId, cycleId)) { "Cycle does not belong to book" }
    val cycle = stored.cycle
    val limit = requireNotNull(book(bookId)).book.pageCount
    val settings = checkNotNull(settings())
    val calendar = JournalCalendar(clock, settings.zone)
    val order = ConfirmationOrder(settings)
    val facts = confirmations(cycleId)
    val result = when (change) {
        is PageChange.Position, is PageChange.Range -> {
            require(cycle.status == CycleStatus.READING)
            val before = cycle.projectPages(facts)
            val input = before.newRecord(command, limit, calendar)
            if (input == null) {
                // A replay of an already-covered request must not resurrect a later deletion.
                insert(token)
                return null
            }
            val priority = order.next()
            val row = RecordRow(input, before.anchor, priority, calendar.now, calendar.now)
            insert(row)
            insert(ConfirmationSpan(id, input.rangeStart, input.rangeEnd, priority))
            row.toRecord()
        }
        is PageChange.Edit, is PageChange.Delete -> {
            val revision = if (change is PageChange.Edit) change.revision else (change as PageChange.Delete).revision
            if (revision != stored.revision) throw CycleConflict(CycleProblem.STALE)
            val old = requireNotNull(facts.singleOrNull { it.input.id == target })
            if (change is PageChange.Edit) {
                calendar.requireReadingDay(change.day)
                require(change.pages.last <= limit)
                revise(old, change.day, change.pages, calendar.now, order)
            } else {
                if (receipt(target) == null) insert(old.input.creation().receipt())
                check(deleteRecord(target) == 1)
                null
            }
        }
    }
    val after = cycle.projectPages(confirmations(cycleId))
    val reached = listOfNotNull(stored.independentReached, cycle.initialAnchor.takeIf { it > 0 },
        after.confirmed.lastOrNull()?.last).maxOrNull()
    check(reached == null || reached <= limit)
    check(update(stored.copy(cycle = cycle.copy(reachedMax = reached),
        revision = Math.addExact(stored.revision, 1L))) == 1)
    order.persist(this)
    insert(token)
    return result
}
