package ru.gleb.readingjournal.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.port.BookChanged
import ru.gleb.readingjournal.domain.port.CatalogRepository
import ru.gleb.readingjournal.domain.port.DependentFacts
import java.util.UUID

internal class RoomCatalog(
    private val db: JournalDatabase,
    private val journal: RoomJournal,
    private val covers: CoverFiles,
) : CatalogRepository {
    private val dao = db.journal()

    // Also serialize startup orphan collection against a second Activity preparing a file.
    companion object {
        val fileLock = Mutex()
    }

    override suspend fun load(): Catalog = withContext(Dispatchers.IO) {
        fileLock.withLock {
            val catalog = db.withTransaction { readCatalog() }
            covers.prune(catalog.entries.mapNotNull { it.book.coverKey }.toSet())
            catalog
        }
    }

    /** Call inside the caller's transaction. No cleanup until the caller has committed. */
    internal suspend fun readCatalog(): Catalog {
        val settings = journal.settings()
        val tags = dao.tags().associate { it.id to Tag(it.id, it.label) }
        val links = dao.links().groupBy({ it.bookId }, { tags.getValue(it.tagId) })
        val records = dao.allRecords().withParts(dao.allSpans()).groupBy { it.input.cycleId }
        val notes = dao.allNotes().groupBy({ it.note.bookId }, { it.note })
        val reviews = dao.allReviews().associate { it.review.cycleId to it.review }
        val facts = dao.completionFacts().associate { it.fact.cycleId to it.fact }
        val cycles = dao.allCycles().groupBy({ it.cycle.bookId }, {
            CatalogCycle(it.cycle, it.revision, records[it.cycle.id].orEmpty(), facts[it.cycle.id],
                reviews[it.cycle.id])
        })
        val entries = dao.books().map { (book, added) ->
            CatalogEntry(book, added, cycles[book.id].orEmpty(), links[book.id].orEmpty().toSet(),
                notes[book.id].orEmpty())
        }.sortedWith(compareByDescending<CatalogEntry> { it.addedAt }.thenBy { it.book.id.toString() })
        val personal = PersonalCollection(
            dao.goals().map { PersonalGoal(GoalRef(it.id, it.revision), it.details) },
            dao.grants().map { it.grant },
        )
        return Catalog(entries, tags.values.toList(), settings, personal)
    }

    override suspend fun applyGoal(command: GoalCommand) = db.withTransaction {
        dao.applyGoal(command, journal.calendar())
    }

    override suspend fun applyNote(command: NoteCommand) = db.withTransaction {
        dao.applyNote(command, journal.calendar().now)
    }

    override suspend fun rename(tag: Tag, label: String) = db.withTransaction {
        val name = label.tagLabel()
        require(name.isNotEmpty())
        check(dao.renameTag(tag.id, tag.label, name, name.tagKey()) == 1)
    }

    override suspend fun delete(tag: Tag) = db.withTransaction {
        check(dao.deleteTag(tag.id, tag.label) == 1)
    }

    // The consent covers this edition and its dependent facts, including all archived cycles.
    // Read through the same projection as the panel. A stale panel cannot delete a newer edition.
    override suspend fun <T> deleteBook(expected: CatalogEntry, generation: Long, project: (Catalog) -> T): T =
        withContext(Dispatchers.IO) {
            fileLock.withLock {
                val id = expected.book.id
                val result = db.withTransaction {
                    val current = readCatalog().entries.singleOrNull { it.book.id == id }
                    if (dao.version().generation != generation || current != expected) throw BookChanged()
                    check(dao.deleteBook(id) == 1)
                    // FK cascades include receipts. Derivation failures must roll back the delete.
                    project(readCatalog())
                }
                expected.book.coverKey?.let { key ->
                    try {
                        if (key !in dao.covers()) covers.retire(setOf(key))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Already committed. Startup pruning retries with a fresh set of live keys.
                    }
                }
                result
            }
        }

    override suspend fun setPins(previous: List<UUID>, next: List<UUID>) = db.withTransaction {
        val entries = readCatalog().entries
        val active = entries.filter { it.cycle?.status == CycleStatus.READING }
        if (previous != entries.readingPins() || next.distinct() != next ||
            !active.map { it.book.id }.containsAll(next)) throw BookChanged()
        val positions = next.withIndex().associate { it.value to it.index.toLong() }
        for ((book) in active) {
            val position = positions[book.id]
            if (book.pinOrder != position) check(dao.pin(book.id, position) == 1)
        }
    }

    override suspend fun reorder(order: List<UUID>) = db.withTransaction {
        val books = dao.books().associate { it.book.id to it.book.manualOrder }
        require(order.size == books.size && order.toSet() == books.keys)
        order.forEachIndexed { position, id ->
            if (books[id] != position.toLong()) check(dao.move(id, position.toLong()) == 1)
        }
    }

    override suspend fun save(input: EditionInput, original: CatalogEntry?, replacement: ByteArray?,
        confirmedRepairs: PageRepairs?) =
        withContext(Dispatchers.IO) {
            fileLock.withLock {
                require(input.book.coverKey == null || input.book.coverKey == original?.book?.coverKey)
                val prepared = replacement?.let(covers::prepare)
                try {
                    db.withTransaction {
                        val book = input.book.copy(coverKey = prepared ?: input.book.coverKey)
                        if (original == null) {
                            require(confirmedRepairs == null)
                            val first = Math.subtractExact(dao.firstPosition() ?: 0L, 1L)
                            val cycle = ReadingCycle(
                                UUID.randomUUID(), book.id, 1, input.status,
                                historical = input.status == CycleStatus.COMPLETE,
                                startedOn = input.start, endedOn = input.end,
                                initialAnchor = input.initial, reachedMax = input.initial,
                            )
                            journal.insertBook(book.copy(manualOrder = first, pinOrder = null), cycle)
                        } else {
                            edit(book, original, input, confirmedRepairs)
                        }
                        linkTags(book.id, input.tags)
                    }
                } finally {
                    // Cancellation may be delivered after SQLite committed. Consult current links
                    // even on failure. If SQLite is unavailable, leave cleanup for the next open.
                    withContext(NonCancellable) {
                        try {
                            covers.prune(dao.covers().toSet())
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: android.database.SQLException) {
                            // A read failure cannot be treated as an empty library.
                        }
                    }
                }
            }
        }

    private suspend fun linkTags(id: UUID, tags: Set<Tag>) {
        val known = dao.tags().associateBy { it.id }
        val links = tags.map { tag ->
            val label = tag.label.tagLabel()
            require(label.isNotEmpty())
            val existing = known[tag.id]
            if (existing == null) dao.insert(TagRow(tag.id, label, label.tagKey()))
            else check(existing.label == label)
            BookTagRow(id, tag.id)
        }
        dao.unlink(id)
        dao.insert(links)
    }

    private suspend fun edit(book: Book, original: CatalogEntry, input: EditionInput, repairs: PageRepairs?) {
        val stored = checkNotNull(dao.book(book.id))
        check(stored.book == original.book && stored.addedAt == original.addedAt)
        check(dao.tagIds(book.id).toSet() == original.tags.map { it.id }.toSet())
        val cycles = dao.cycles(book.id)
        val currentRow = cycles.firstOrNull { it.openSlot != null } ?: cycles.lastOrNull() ?: throw DependentFacts()
        val current = currentRow.cycle
        check(current == original.cycle && currentRow.revision == original.current?.revision && current.status == input.status)
        if (current.status == CycleStatus.COMPLETE &&
            (input.start != current.startedOn || input.end != current.endedOn)) throw DependentFacts()
        if (book.pageCount < stored.book.pageCount || input.initial != current.initialAnchor || repairs != null) {
            val snapshots = cycles.map { row ->
                CatalogCycle(row.cycle, row.revision, dao.confirmations(row.cycle.id),
                    dao.completion(row.cycle.id)?.fact, dao.review(row.cycle.id)?.review)
            }.reversed()
            if (snapshots != original.cycles) throw CycleConflict(CycleProblem.STALE)
            val notes = dao.notes(book.id).map { it.note }
            if (notes != original.notes) throw NoteConflict()
            val plan = PageCountPlan(original, book.pageCount, input.initial)
            if (!plan.valid(repairs.orEmpty())) throw DependentFacts()
            if (repairs != null) {
                require(plan.conflicts.isNotEmpty())
                applyRepairs(cycles, snapshots, repairs)
                val now = journal.calendar().now
                for (note in notes) {
                    val ref = PageReference.Note(note.id)
                    if (ref in repairs) {
                        val changed = note.revise(note.text, repairs.getValue(ref)?.first, now)
                        check(dao.update(BookNoteRow(changed)) == 1)
                    }
                }
            }
            // A note-only wizard can accompany an independent edit of a new cycle's starting page.
            if (input.initial != current.initialAnchor && repairs.orEmpty().keys.none { it.cycleId == current.id }) {
                check(dao.update(currentRow.copy(
                    cycle = current.copy(initialAnchor = input.initial, reachedMax = input.initial),
                    independentReached = input.initial, revision = Math.addExact(currentRow.revision, 1L),
                )) == 1)
            }
        }
        val metadata = book.copy(manualOrder = stored.book.manualOrder, pinOrder = stored.book.pinOrder)
        check(dao.update(stored.copy(book = metadata)) == 1)
    }

    private suspend fun applyRepairs(rows: List<CycleRow>, snapshots: List<CatalogCycle>, repairs: PageRepairs) {
        val now = journal.calendar().now
        val order = ConfirmationOrder(checkNotNull(dao.settings()))
        val byId = rows.associateBy { it.cycle.id }
        for (snapshot in snapshots.sortedBy { it.cycle.ordinal }) {
            val cycle = snapshot.cycle
            val id = cycle.id
            if (repairs.keys.none { it.cycleId == id }) continue
            val row = byId.getValue(id)
            val initial = repairs[PageReference.Initial(id)]?.first ?: cycle.initialAnchor
            val correctedMark = repairs[PageReference.Reached(id)]?.first
            val reached = correctedMark ?: cycle.reachedMax ?: initial.takeIf { it > 0 }
            for (record in snapshot.records) {
                val range = repairs[PageReference.Range(id, record.input.id)] ?: continue
                dao.revise(record, record.input.readingDate, range, now, order)
            }
            val next = cycle.copy(initialAnchor = initial, reachedMax = reached)
            val projection = next.projectPages(dao.confirmations(id))
            require(projection.anchor <= (reached ?: 0))
            check(dao.update(row.copy(cycle = next, revision = Math.addExact(row.revision, 1L),
                independentReached = correctedMark ?: row.independentReached)) == 1)
        }
        if (repairs.keys.any { it is PageReference.Range }) order.persist(dao)
    }
}
