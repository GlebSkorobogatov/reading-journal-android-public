package ru.gleb.readingjournal.domain.port

import ru.gleb.readingjournal.domain.model.Catalog
import ru.gleb.readingjournal.domain.model.CatalogEntry
import ru.gleb.readingjournal.domain.model.EditionInput
import ru.gleb.readingjournal.domain.model.GoalCommand
import ru.gleb.readingjournal.domain.model.PersonalGrant
import ru.gleb.readingjournal.domain.model.NoteCommand
import ru.gleb.readingjournal.domain.model.PageRepairs
import ru.gleb.readingjournal.domain.model.Tag
import java.util.UUID

internal interface CatalogRepository {
    suspend fun load(): Catalog
    suspend fun applyGoal(command: GoalCommand): PersonalGrant?
    suspend fun applyNote(command: NoteCommand)
    suspend fun save(input: EditionInput, original: CatalogEntry?, replacement: ByteArray? = null,
        confirmedRepairs: PageRepairs? = null)
    suspend fun rename(tag: Tag, label: String)
    suspend fun delete(tag: Tag)
    suspend fun <T> deleteBook(expected: CatalogEntry, generation: Long, project: (Catalog) -> T): T
    suspend fun setPins(previous: List<UUID>, next: List<UUID>)
    suspend fun reorder(order: List<UUID>)
}

internal class BookChanged : IllegalStateException()
internal class DependentFacts : IllegalStateException()
