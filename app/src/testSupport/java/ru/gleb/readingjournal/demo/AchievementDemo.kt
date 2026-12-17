package ru.gleb.readingjournal.demo

import java.time.LocalDate
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.domain.model.ExperienceLevel
import ru.gleb.readingjournal.ui.achievements.*
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.Period
import ru.gleb.readingjournal.ui.overview.XpUi

/** Only UI-09's original, closed examples. No changes to books, reading records or persistence. */
internal class AchievementDemo(scenario: DemoScenario, private val fixture: ReadingDemoFixture) {
    private val today = AnalyticsDemo.today
    private val archive = AnalyticsDemo.archive(scenario)
    // Synthetic A2 confirmation facts, independent of editable end dates. Other historical
    // completions (including the stress sample's undated group) supply no such facts.
    private val finishes = mapOf(
        "snow" to "2025-12-19", "letters" to "2026-03-18", "ice" to "2026-09-02",
        "ocean" to "2026-09-07", "storm" to "2026-11-22",
    ).mapNotNull { (id, day) ->
        archive[BookId(id)]?.let {
            RewardUi(Source.FINISH, "Завершение · ${it.details.title}", LocalDate.parse(day), 100)
        }
    }

    // First crossings in the prepared calendar, checked against the dated UI-09 samples.
    private val tracks = when {
        archive.isEmpty() -> Track.entries.map { track ->
            val unknown = track == Track.PAGES && scenario == DemoScenario.HISTORICAL
            trackCard(track, if (unknown) null else 0, emptyList())
        }
        else -> {
            val large = scenario == DemoScenario.LONG_TEXT
            val streak = if (large) listOf("2025-12-17", "2026-01-07", "2026-04-03", "2026-04-19", "2026-06-28")
                else listOf("2025-12-17", "2026-01-07", "2026-11-18")
            val pages = if (large) List(5) { "2025-01-01" } else listOf("2025-12-17", "2026-09-01")
            listOf(
                trackCard(Track.STREAK, if (large) 248 else 14, streak.map(LocalDate::parse)),
                trackCard(Track.PAGES, fixture.snapshots.getValue(Period.ALL).pages.value?.let(Math::toIntExact), pages.map(LocalDate::parse)),
                trackCard(Track.CYCLES, finishes.size, listOf(finishes.first().date, finishes.last().date)),
            )
        }
    }
    private val stages = tracks.flatMap { card ->
        card.stages.mapNotNull { stage ->
            stage.date?.let { RewardUi(Source.STAGES, "${card.title} · ${stage.tier}", it, stage.tier.bonus) }
        }
    }

    val initial = if (archive.isEmpty()) PersonalExamples() else PersonalExamples(
        cards = mapOf(
            "mine-1" to PersonalDraft("Семейное чтение", "Прочитать вслух рассказ и обсудить его вместе.", "150",
                PersonalIcon.BOOKMARK, Accent.GREEN),
            "mine-2" to PersonalDraft("Любимый автор", "Перечитать любимый рассказ.", "0", PersonalIcon.LEAF),
        ),
        awards = mapOf("mine-2" to PersonalAward(today.minusDays(13), 0)), nextId = 3,
    )

    fun present(period: Period, personal: PersonalExamples): AchievementsUi {
        val history = (finishes + stages + personal.awards.map { (id, award) ->
            val title = personal.cards[id]?.title
            RewardUi(Source.PERSONAL, title?.let { "Моё · $it" } ?: "Моё · карточка удалена",
                award.date, award.actualXp, id.takeIf { title == null })
        }).sortedByDescending { it.date }
        val from = when (period) {
            Period.TODAY -> today
            Period.WEEK -> today.minusDays(6)
            Period.MONTH -> today.minusDays(29)
            Period.QUARTER -> today.minusDays(89)
            Period.YEAR -> today.withDayOfYear(1)
            Period.ALL -> LocalDate.MIN
        }
        // Historical-only examples have no confirmed page contributions, even if the
        // number read before the diary is unknown.
        fun pages(window: Period) = if (archive.isEmpty()) 0L
            else checkNotNull(fixture.snapshots.getValue(window).pages.value)
        val sources = Source.entries.map { source ->
            if (source == Source.PAGES) SourceUi(source, pages(Period.ALL), pages(period))
            else {
                val rows = history.filter { it.source == source }
                SourceUi(source, rows.sumOf { it.amount.toLong() }, rows.filter { it.date >= from }.sumOf { it.amount.toLong() })
            }
        }
        val level = ExperienceLevel(sources.sumOf { it.total })
        val xp = level.toUi()
        val ranks = level.ranks.map { it.toUi() }
        val collection = tracks + personal.cards.map { (id, draft) -> PersonalCard(id, draft, personal.awards[id]) }
        return AchievementsUi(xp, ranks, level.rank.toUi(), period, sources,
            collection.sortedBy { it.complete }, history, "Демо · ${today.dateLabel()}",
            "Чтение показано по исходному примеру. Изменения личных достижений сохраняются только в памяти.")
    }
}

internal fun trackCard(track: Track, count: Int?, dates: List<LocalDate>): TrackCard {
    val stages = Tier.entries.mapIndexed { index, tier ->
        val threshold = track.thresholds[index]
        val status = when {
            count == null -> AwardStatus.UNKNOWN
            count >= threshold -> AwardStatus.EARNED
            else -> AwardStatus.PENDING
        }
        StageUi(tier, threshold, status, dates.getOrNull(index)?.takeIf { status == AwardStatus.EARNED })
    }
    return TrackCard(track, count?.toLong(), stages)
}

/** A form and its once-only receipt have separate lifetimes, scoped to this in-memory example. */
internal data class PersonalExamples(
    val cards: Map<String, PersonalDraft> = emptyMap(),
    val awards: Map<String, PersonalAward> = emptyMap(),
    val nextId: Int = 1,
) {
    fun apply(action: PersonalAction): PersonalExamples = when (action) {
        is PersonalAction.Save -> {
            val draft = action.draft
            val id = action.key ?: "mine-$nextId"
            if (!draft.valid || action.key != null && id !in cards) this
            else copy(cards = cards + (id to draft.copy(title = draft.title.trim(), condition = draft.condition.trim())),
                nextId = if (action.key == null) nextId + 1 else nextId)
        }
        is PersonalAction.Receive -> {
            val amount = cards[action.key]?.nominal
            if (amount == null || action.key in awards) this
            else copy(awards = awards + (action.key to PersonalAward(AnalyticsDemo.today, amount)))
        }
        is PersonalAction.Revoke -> copy(awards = awards - action.key)
        is PersonalAction.Delete -> copy(cards = cards - action.key)
    }
}

internal fun demoLevel(total: Int): XpUi = ExperienceLevel(total.toLong()).toUi()
