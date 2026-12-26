package ru.gleb.readingjournal.data.backup

import androidx.room.withTransaction
import ru.gleb.readingjournal.data.backup.BackupPayload.*
import ru.gleb.readingjournal.data.local.JournalConverters
import ru.gleb.readingjournal.data.local.JournalDatabase

/** The database is released before serialization or any interaction with a document provider. */
internal suspend fun JournalDatabase.backupSnapshot(): BackupPayload = withTransaction {
    val dao = journal()
    val dates = JournalConverters()
    val settings = checkNotNull(dao.settings())
    // A deleted goal can outlive its card as a grant, or disappear completely. Keep the high-water mark.
    val lastGoalId = openHelper.readableDatabase.query(
        "SELECT seq FROM sqlite_sequence WHERE name = 'personal_goals'"
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
    val goals = dao.goals()
    val ids = goals.mapTo(hashSetOf()) { it.id }
    BackupPayload(
        settings = with(settings.display) {
            Settings(settings.zone.id, settings.zoneLocked, theme, layout, sortKey, direction, period,
                settings.lastOrder, lastGoalId)
        },
        books = dao.books().sortedBy { it.book.id }.map { (book, added) ->
            with(book) {
                Edition(id.toString(), title, author, pageCount, format, publisher, publicationYear,
                    publicationYearText, translator, isbn, edition, manualOrder, pinOrder, added.toString())
            }
        },
        cycles = dao.allCycles().sortedWith(compareBy({ it.cycle.bookId }, { it.cycle.ordinal })).map { row ->
            with(row.cycle) {
                Cycle(id.toString(), bookId.toString(), ordinal, status, historical, dates.cycleDate(startedOn),
                    dates.cycleDate(endedOn), initialAnchor, reachedMax, row.independentReached, rating, ratedAt?.toString())
            }
        },
        records = dao.allRecords().map { row ->
            with(row.input) {
                Record(id.toString(), bookId.toString(), cycleId.toString(), readingDate.toString(), rangeStart,
                    rangeEnd, origin, row.anchorAtSave, row.savedOrder, row.createdAt.toString(), row.updatedAt.toString())
            }
        },
        spans = dao.allSpans().map { Span(it.recordId.toString(), it.rangeStart, it.rangeEnd, it.confirmationOrder) },
        completions = dao.completionFacts().sortedBy { it.fact.cycleId }.map { (fact) ->
            Completion(fact.cycleId.toString(), fact.confirmedAt.toString(), fact.confirmedOn.toString(), fact.active)
        },
        tags = dao.tags().map { Label(it.id.toString(), it.label) },
        bookTags = dao.links().sortedWith(compareBy({ it.bookId }, { it.tagId })).map {
            Link(it.bookId.toString(), it.tagId.toString())
        },
        notes = dao.allNotes().map { (note) ->
            with(note) {
                Note(id.toString(), bookId.toString(), kind, text, page, createdAt.toString(), updatedAt.toString())
            }
        },
        reviews = dao.allReviews().sortedBy { it.review.cycleId }.map { (review) ->
            Review(review.cycleId.toString(), review.text, review.createdAt.toString(), review.updatedAt.toString())
        },
        goals = goals.map { row ->
            with(row.details) { Goal(row.id, title, condition, nominal, icon, accent) }
        },
        grants = dao.grants().map { (grant) ->
            Grant(grant.goalId, grant.goalId !in ids, grant.grantId.toString(), grant.confirmedOn.toString(),
                grant.actualXp, grant.active)
        },
    )
}
