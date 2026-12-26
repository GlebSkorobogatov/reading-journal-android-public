package ru.gleb.readingjournal.domain.port

import ru.gleb.readingjournal.domain.model.Book
import ru.gleb.readingjournal.domain.model.CompletionFact
import ru.gleb.readingjournal.domain.model.CycleCommand
import ru.gleb.readingjournal.domain.model.DisplayPreferences
import ru.gleb.readingjournal.domain.model.JournalCalendar
import ru.gleb.readingjournal.domain.model.JournalSettings
import ru.gleb.readingjournal.domain.model.PageCommand
import ru.gleb.readingjournal.domain.model.CyclePages
import ru.gleb.readingjournal.domain.model.ReadingCycle
import ru.gleb.readingjournal.domain.model.ReadingRecord
import ru.gleb.readingjournal.domain.model.RecordInput
import java.time.ZoneId
import java.util.UUID

internal interface SettingsRepository {
    suspend fun settings(): JournalSettings
    suspend fun calendar(): JournalCalendar
    suspend fun changeZone(zone: ZoneId)
    suspend fun updateDisplay(display: DisplayPreferences)
}

internal interface CycleRepository {
    suspend fun change(command: CycleCommand)
    suspend fun completion(cycleId: UUID): CompletionFact?
}

internal interface ReadingRepository {
    suspend fun pages(bookId: UUID, cycleId: UUID): CyclePages
    suspend fun applyPages(command: PageCommand): ReadingRecord?

    suspend fun insertBook(book: Book, firstCycle: ReadingCycle? = null)
    suspend fun insertCycle(cycle: ReadingCycle)
    suspend fun book(id: UUID): Book?
    suspend fun cycles(bookId: UUID): List<ReadingCycle>
    suspend fun records(cycleId: UUID): List<ReadingRecord>

    /** Null means an entirely repeated interval. A replay of the same ID returns the original. */
    suspend fun append(input: RecordInput): ReadingRecord?
}
