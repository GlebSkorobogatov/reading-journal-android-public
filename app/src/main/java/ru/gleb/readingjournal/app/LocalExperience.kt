package ru.gleb.readingjournal.app

import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.achievements.*
import ru.gleb.readingjournal.ui.book.CompletionReward
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.Period
import java.util.UUID

/** All-time data belongs to the catalog snapshot. The selected period affects only the source rows. */
internal class LocalExperience(activity: ReadingActivity, entries: List<CatalogEntry>) {
    private val projection = activity.experience
    private val xp = projection.level.toUi()
    private val ranks = projection.level.ranks.map { it.toUi() }
    private val currentRank = projection.level.rank.toUi()
    private val goals = activity.personal.goals.associateBy { it.ref.id }
    private val personalCards = goals.values.map { (ref, details) ->
        val draft = PersonalDraft(details.title, details.condition, details.nominal.toString(),
            PersonalIcon.valueOf(details.icon.name), Accent.valueOf(details.accent.name))
        val grant = projection.personal[ref.id]?.let { PersonalAward(it.confirmedOn, it.actualXp, it.grantId) }
        PersonalCard("mine-${ref.id}", draft, grant, ref.revision)
    }
    private val tracks = Track.entries.map { track ->
        val count = projection.progress.getValue(track).takeUnless {
            track == Track.PAGES && it == 0L && activity.missingHistory
        }
        val stages = Tier.entries.map { tier ->
            val date = projection.earned[StageKey(track, tier)]
            val status = when {
                date != null -> AwardStatus.EARNED
                count == null -> AwardStatus.UNKNOWN
                else -> AwardStatus.PENDING
            }
            StageUi(tier, track.thresholds[tier.ordinal], status, date)
        }
        TrackCard(track, count, stages)
    }
    private val cards = (tracks + personalCards).sortedBy { it.complete }

    private val history = buildList {
        val labels = entries.flatMap { entry ->
            entry.cycles.filter { it.activeCompletion }.map {
                it.cycle.id to (entry.book.title to it.cycle.ordinal)
            }
        }.toMap()
        for (fact in projection.finishes) {
            val (title, number) = labels.getValue(fact.cycleId)
            add(RewardUi(Source.FINISH, "Завершение · $title · Цикл $number", fact.confirmedOn, COMPLETION_XP))
        }
        for ((key, date) in projection.earned) {
            add(RewardUi(Source.STAGES, "${key.track.title} · ${key.tier}", date, key.tier.bonus))
        }
        for (grant in projection.personal.values) {
            val title = goals[grant.goalId]?.details?.title
            add(RewardUi(Source.PERSONAL, title?.let { "Моё · $it" } ?: "Моё · карточка удалена",
                grant.confirmedOn, grant.actualXp, "mine-${grant.goalId}".takeIf { title == null }, grant.grantId))
        }
    }.sortedByDescending { it.date }

    fun present(period: Period, window: DateWindow): AchievementsUi {
        val all = projection.amounts
        val part = if (period == Period.ALL) all else projection.inWindow(window)
        val sources = listOf(
            SourceUi(Source.PAGES, all.pages, part.pages),
            SourceUi(Source.FINISH, all.finishes, part.finishes),
            SourceUi(Source.STAGES, all.stages, part.stages),
            SourceUi(Source.PERSONAL, all.personal, part.personal),
        )
        return AchievementsUi(xp, ranks, currentRank, period, sources, cards, history)
    }

    fun completion(id: CycleId): CompletionReward {
        val tier = projection.completionTier(UUID.fromString(id.value))
        return CompletionReward(COMPLETION_XP, tier?.let { "${Track.CYCLES.title} · $it · +${it.bonus} XP" })
    }
}

internal fun PersonalAction.command(): GoalCommand {
    fun goalId(key: String) = key.removePrefix("mine-").toLong()
    val change = when (this) {
        is PersonalAction.Save -> {
            val original = key?.let { GoalRef(goalId(it), requireNotNull(revision)) }
            GoalChange.Save(original, GoalDetails(draft.title.trim(), draft.condition.trim(), requireNotNull(draft.nominal),
                GoalIcon.valueOf(draft.icon.name), GoalAccent.valueOf(draft.accent.name)))
        }
        is PersonalAction.Receive -> GoalChange.Claim(GoalRef(goalId(key), requireNotNull(revision)))
        is PersonalAction.Revoke -> GoalChange.Revoke(goalId(key), requireNotNull(grantId))
        is PersonalAction.Delete -> GoalChange.Delete(GoalRef(goalId(key), requireNotNull(revision)))
    }
    return GoalCommand(if (this is PersonalAction.Save) commandId else UUID.randomUUID(), change)
}

// Only a foreground confirmation can request feedback. Re-evaluating a snapshot never emits an event.
internal fun LocalAnalytics.awardNotice(previous: LocalAnalytics, command: PageCommand): String? {
    val day = when (val change = command.change) {
        is PageChange.Position -> change.day
        is PageChange.Range -> change.day
        else -> return null
    }
    if (day != today) return null
    val rows = index.activity.days[day]?.entries ?: return null
    if (rows.none { it.record.input.id == command.id && it.pages > 0 }) return null
    return newStages(previous, setOf(Track.STREAK, Track.PAGES))
}

internal fun LocalAnalytics.awardNotice(previous: LocalAnalytics, command: CycleCommand): String? {
    if (command.change != CycleTransition.COMPLETE ||
        index.activity.experience.finishes.none { it.cycleId == command.cycleId && it.confirmedOn == today }) return null
    return newStages(previous, setOf(Track.CYCLES))
}

private fun LocalAnalytics.newStages(previous: LocalAnalytics, eligible: Set<Track>): String? {
    val before = previous.index.activity.experience
    val added = index.activity.experience.earned.keys.filter { it.track in eligible && it !in before.earned }
    if (added.isEmpty()) return null
    val titles = added.groupBy { it.track }.map { (track, keys) ->
        "${track.title} · ${keys.joinToString { it.tier.name }}"
    }
    return "${titles.joinToString(" · ")} · +${added.sumOf { it.tier.bonus }} XP"
}
