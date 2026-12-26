package ru.gleb.readingjournal.data.backup

import kotlinx.serialization.Serializable
import ru.gleb.readingjournal.data.local.JournalConverters
import ru.gleb.readingjournal.domain.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// ADR-08 v1. No defaults: even nullable fields must occur. Never serialize Room entities directly.
@Serializable
internal data class BackupPayload(
    val settings: Settings,
    val books: List<Edition>,
    val cycles: List<Cycle>,
    val records: List<Record>,
    val spans: List<Span>,
    val completions: List<Completion>,
    val tags: List<Label>,
    val bookTags: List<Link>,
    val notes: List<Note>,
    val reviews: List<Review>,
    val goals: List<Goal>,
    val grants: List<Grant>,
) {
    @Serializable data class Settings(
        val zone: String, val zoneLocked: Boolean, val theme: Theme, val layout: Layout,
        val sortKey: SortKey, val direction: SortDirection, val period: JournalPeriod,
        val lastOrder: Long, val lastGoalId: Long,
    )

    @Serializable data class Edition(
        val id: String, val title: String, val author: String, val pageCount: Int, val format: BookFormat,
        val publisher: String?, val publicationYear: Int?, val publicationYearText: String?,
        val translator: String?, val isbn: String?, val edition: String?,
        val manualOrder: Long?, val pinOrder: Long?, val addedAt: String,
    )

    @Serializable data class Cycle(
        val id: String, val bookId: String, val ordinal: Int, val status: CycleStatus, val historical: Boolean,
        val startedOn: String, val endedOn: String, val initialAnchor: Int, val reachedMax: Int?,
        val independentReached: Int?, val rating: Int?, val ratedAt: String?,
    )

    @Serializable data class Record(
        val id: String, val bookId: String, val cycleId: String, val readingDate: String,
        val rangeStart: Int, val rangeEnd: Int, val origin: RecordOrigin, val anchorAtSave: Int,
        val savedOrder: Long, val createdAt: String, val updatedAt: String,
    )

    @Serializable data class Span(
        val recordId: String, val rangeStart: Int, val rangeEnd: Int, val confirmationOrder: Long,
    )

    @Serializable data class Completion(
        val cycleId: String, val confirmedAt: String, val confirmedOn: String, val active: Boolean,
    )

    @Serializable data class Label(val id: String, val label: String)
    @Serializable data class Link(val bookId: String, val tagId: String)

    @Serializable data class Note(
        val id: String, val bookId: String, val kind: BookNoteKind, val text: String,
        val page: Int?, val createdAt: String, val updatedAt: String,
    )

    @Serializable data class Review(val cycleId: String, val text: String, val createdAt: String, val updatedAt: String)

    @Serializable data class Goal(
        val id: Long, val title: String, val condition: String, val nominal: Int,
        val icon: GoalIcon, val accent: GoalAccent,
    )

    @Serializable data class Grant(
        val goalId: Long, val goalDeleted: Boolean, val grantId: String, val confirmedOn: String,
        val actualXp: Int, val active: Boolean,
    )
}

internal fun String.checkUuid() = require(UUID.fromString(this).toString() == this)

private fun <T, K> List<T>.indexBy(key: (T) -> K) = associateBy(key).also { require(it.size == size) }

private fun canonicalInstant(text: String) = Instant.parse(text).also { require(it.toString() == text) }

private fun String.day(today: LocalDate) = LocalDate.parse(this).also {
    require(it.year > 0 && it <= today && it.toString() == this)
}

internal fun BackupPayload.validate(createdAt: Instant) {
    val zone = ZoneId.of(settings.zone)
    zone.requireNamed()
    val today = createdAt.atZone(zone).toLocalDate()
    require(settings.lastOrder >= 0 && settings.lastGoalId >= 0)
    val editions = books.indexBy { it.id }
    books.forEach {
        it.id.checkUuid()
        require(it.title.isNotBlank() && it.author.isNotBlank() && it.pageCount > 0)
        canonicalInstant(it.addedAt)
    }
    val byCycle = cycles.indexBy { it.id }
    cycles.indexBy { it.bookId to it.ordinal }
    cycles.filter { it.status != CycleStatus.COMPLETE }.indexBy { it.bookId }
    val dates = JournalConverters()
    cycles.forEach {
        it.id.checkUuid()
        val limit = editions.getValue(it.bookId).pageCount
        require(it.ordinal > 0 && it.initialAnchor in 0..limit)
        require((it.reachedMax ?: 0) in it.initialAnchor..limit)
        require((it.independentReached ?: 0) in 0..(it.reachedMax ?: 0))
        require(it.rating == null || it.rating in 1..10)
        it.ratedAt?.let { time -> require(it.rating != null); canonicalInstant(time) }
        val start = dates.readCycleDate(it.startedOn)
        val end = dates.readCycleDate(it.endedOn)
        require(dates.cycleDate(start) == it.startedOn && dates.cycleDate(end) == it.endedOn)
        require(!start.laterThan(end) && !end.laterThan(DateValue.Day(today)))
        require(it.status == CycleStatus.COMPLETE || (!it.historical && end == DateValue.Unknown))
        require(end !is DateValue.Day || settings.zoneLocked)
    }

    validateRecords(byCycle, today)
    completions.indexBy { it.cycleId }
    completions.forEach {
        val cycle = byCycle.getValue(it.cycleId)
        require(!cycle.historical && it.active == (cycle.status == CycleStatus.COMPLETE))
        require(canonicalInstant(it.confirmedAt).atZone(zone).toLocalDate() == it.confirmedOn.day(today))
    }
    val labels = tags.indexBy { it.id }
    tags.indexBy { it.label.tagKey() }
    tags.forEach {
        it.id.checkUuid()
        require(it.label.isNotBlank())
    }
    bookTags.indexBy { it }
    bookTags.forEach { require(it.bookId in editions && it.tagId in labels) }
    notes.indexBy { it.id }
    notes.forEach {
        it.id.checkUuid()
        val limit = editions.getValue(it.bookId).pageCount
        require(it.text.isNotBlank() && (it.page == null || it.page in 1..limit))
        canonicalInstant(it.createdAt)
        canonicalInstant(it.updatedAt)
    }
    reviews.indexBy { it.cycleId }
    reviews.forEach {
        require(it.cycleId in byCycle && it.text.isNotBlank())
        canonicalInstant(it.createdAt)
        canonicalInstant(it.updatedAt)
    }

    val cards = goals.indexBy { it.id }
    goals.forEach {
        require(it.id in 1..settings.lastGoalId)
        GoalDetails(it.title, it.condition, it.nominal, it.icon, it.accent)
    }
    grants.indexBy { it.goalId }
    grants.indexBy { it.grantId }
    grants.forEach {
        it.grantId.checkUuid()
        require(it.goalId in 1..settings.lastGoalId && it.goalDeleted == (it.goalId !in cards))
        require(it.actualXp in 0..MAX_PERSONAL_XP)
        it.confirmedOn.day(today)
    }
    require(settings.zoneLocked || (settings.lastOrder == 0L && completions.isEmpty() && grants.isEmpty()))
}

private fun BackupPayload.validateRecords(cycles: Map<String, BackupPayload.Cycle>, today: LocalDate) {
    val byRecord = records.indexBy { it.id }
    val parts = spans.groupBy { it.recordId }
    require(parts.keys == byRecord.keys)
    // Two new edges of ONE edit can legitimately share an order. Different records cannot.
    val orders = records.indexBy { it.savedOrder }.mapValues { it.value.id }.toMutableMap()
    records.forEach { record ->
        record.id.checkUuid()
        val cycle = cycles.getValue(record.cycleId)
        require(record.bookId == cycle.bookId && record.anchorAtSave >= 0)
        require(record.rangeStart in 1..record.rangeEnd && record.rangeEnd <= (cycle.reachedMax ?: 0))
        require(record.savedOrder in 1..settings.lastOrder)
        record.readingDate.day(today)
        canonicalInstant(record.createdAt)
        canonicalInstant(record.updatedAt)
        var next = record.rangeStart.toLong()
        for (span in parts.getValue(record.id)) {
            require(span.rangeStart.toLong() == next && span.rangeStart <= span.rangeEnd)
            val order = span.confirmationOrder
            require(order in record.savedOrder..settings.lastOrder)
            require(orders.getOrPut(order) { record.id } == record.id)
            next = span.rangeEnd + 1L
        }
        require(next == record.rangeEnd + 1L)
    }
}
