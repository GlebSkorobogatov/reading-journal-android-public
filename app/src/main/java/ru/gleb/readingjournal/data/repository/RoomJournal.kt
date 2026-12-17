package ru.gleb.readingjournal.data.repository

import androidx.room.withTransaction
import ru.gleb.readingjournal.data.local.BookRow
import ru.gleb.readingjournal.data.local.CompletionRow
import ru.gleb.readingjournal.data.local.CycleRow
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.local.SettingsRow
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.port.CycleRepository
import ru.gleb.readingjournal.domain.port.ReadingRepository
import ru.gleb.readingjournal.domain.port.SettingsRepository
import java.time.Clock
import java.time.ZoneId
import java.util.UUID

/** Constructed explicitly by the storage owner. */
internal class RoomJournal(
    private val db: JournalDatabase,
    private val clock: Clock,
) : SettingsRepository, ReadingRepository, CycleRepository {
    private val dao = db.journal()

    private suspend fun row() = checkNotNull(dao.settings()) { "Missing journal settings" }

    private suspend fun save(settings: SettingsRow) {
        check(dao.update(settings) == 1) { "Missing journal settings" }
    }

    override suspend fun settings() = row().toSettings()

    override suspend fun calendar() = JournalCalendar(clock, row().zone)

    override suspend fun changeZone(zone: ZoneId) = db.withTransaction {
        val settings = row()
        check(!settings.zoneLocked) { "Journal zone locked" }
        zone.requireNamed()
        save(settings.copy(zone = zone))
    }

    override suspend fun updateDisplay(display: DisplayPreferences) = db.withTransaction {
        save(row().copy(display = display))
    }

    override suspend fun book(id: UUID) = dao.book(id)?.book

    override suspend fun cycles(bookId: UUID) = dao.cycles(bookId).map { it.cycle }

    override suspend fun records(cycleId: UUID) = dao.records(cycleId).map { it.toRecord() }

    override suspend fun completion(cycleId: UUID) = dao.completion(cycleId)?.fact

    override suspend fun change(command: CycleCommand): Unit = db.withTransaction {
        val stored = dao.cycle(command.bookId, command.cycleId) ?: throw CycleConflict(CycleProblem.STALE)
        if (stored.lastCommandId == command.id) return@withTransaction
        if (stored.revision != command.expectedRevision) throw CycleConflict(CycleProblem.STALE)
        val settings = row()
        val calendar = JournalCalendar(clock, settings.zone)
        val previous = stored.cycle
        val change = command.change
        val next = when (change) {
            is CycleChange.Dates -> {
                if (previous.status == CycleStatus.WANTED ||
                    (previous.status != CycleStatus.COMPLETE && change.end != DateValue.Unknown)) {
                    throw CycleConflict(CycleProblem.STALE)
                }
                previous.copy(startedOn = change.start, endedOn = change.end)
            }
            is CycleTransition -> previous.transition(change, calendar.today, command.id)
        }

        if (change == CycleTransition.REREAD || change == CycleTransition.REVOKE) {
            val cycles = dao.cycles(command.bookId)
            if (cycles.any { it.openSlot != null }) throw CycleConflict(CycleProblem.OPEN_CYCLE)
            if (change == CycleTransition.REREAD && cycles.last().cycle.id != previous.id) {
                throw CycleConflict(CycleProblem.STALE)
            }
        }
        if (change is CycleChange.Dates || change == CycleTransition.COMPLETE || change == CycleTransition.START) {
            val days = dao.readingDays(previous.id)
            next.checkDates(calendar.today, days.earliestDay, days.latestDay)
        }

        val revision = Math.addExact(stored.revision, 1L)
        val updates = if (change == CycleTransition.REREAD) previous else next
        check(dao.update(CycleRow(updates, revision = revision, lastCommandId = command.id,
            independentReached = stored.independentReached)) == 1)
        when (change) {
            CycleTransition.REREAD -> dao.insert(CycleRow(next))
            CycleTransition.COMPLETE -> {
                check(!previous.historical)
                check(completion(previous.id)?.active != true)
                dao.store(CompletionRow(CompletionFact(next.id, calendar.now, calendar.today, active = true)))
            }
            CycleTransition.REVOKE -> {
                val fact = completion(previous.id)?.takeIf { it.active && !previous.historical }
                    ?: throw CycleConflict(CycleProblem.STALE)
                dao.store(CompletionRow(fact.copy(active = false)))
            }
            else -> Unit
        }
        if (next.endedOn is DateValue.Day && !settings.zoneLocked) save(settings.copy(zoneLocked = true))
    }

    override suspend fun insertBook(book: Book, firstCycle: ReadingCycle?) = db.withTransaction {
        val calendar = calendar()
        dao.insert(BookRow(book, calendar.now))
        if (firstCycle != null) storeCycle(book, firstCycle, calendar)
    }

    override suspend fun insertCycle(cycle: ReadingCycle) = db.withTransaction {
        val book = requireNotNull(book(cycle.bookId)) { "Unknown book" }
        storeCycle(book, cycle, calendar())
    }

    private suspend fun storeCycle(book: Book, cycle: ReadingCycle, calendar: JournalCalendar) {
        require(cycle.bookId == book.id)
        require(cycle.initialAnchor <= book.pageCount)
        require(cycle.reachedMax == null || cycle.reachedMax <= book.pageCount)
        val today = DateValue.Day(calendar.today)
        require(!cycle.startedOn.laterThan(today) && !cycle.endedOn.laterThan(today))
        require(!cycle.startedOn.laterThan(cycle.endedOn))
        dao.insert(CycleRow(cycle))
        if (cycle.endedOn is DateValue.Day) save(row().copy(zoneLocked = true))
    }

    override suspend fun append(input: RecordInput) = applyPages(input.creation())

    override suspend fun pages(bookId: UUID, cycleId: UUID) = db.withTransaction {
        val cycle = requireNotNull(dao.cycle(bookId, cycleId)).cycle
        cycle.projectPages(dao.confirmations(cycleId))
    }

    override suspend fun applyPages(command: PageCommand) = db.withTransaction {
        dao.applyCommand(command, clock)
    }
}
