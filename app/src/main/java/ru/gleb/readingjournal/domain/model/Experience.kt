package ru.gleb.readingjournal.domain.model

import java.time.LocalDate
import java.util.UUID

internal const val COMPLETION_XP = 100

internal enum class XpTrack(val id: String, val thresholds: List<Int>) {
    STREAK("streak", listOf(3, 7, 14, 30, 100)),
    PAGES("reading_pages", listOf(100, 1000, 3000, 10000, 30000)),
    CYCLES("completed_cycles", listOf(1, 5, 10, 25, 50)),
}

internal enum class XpTier(val bonus: Int) { I(25), II(50), III(100), IV(150), V(200) }

internal data class StageKey(val track: XpTrack, val tier: XpTier)

internal enum class ReaderRank(val level: Int) {
    SEEKER(1), STUDENT(5), EXPLORER(10), KEEPER(20), SAGE(30),
}

internal data class RankStep(val rank: ReaderRank, val level: Int) {
    val degree = if (rank == ReaderRank.SAGE) 1 + (level - rank.level) / 10 else null
}

internal fun rankStep(level: Int): RankStep {
    val rank = ReaderRank.entries.last { level >= it.level }
    return RankStep(rank, if (rank == ReaderRank.SAGE) level / 10 * 10 else rank.level)
}

// Even at Int.MAX_VALUE the product without the factor 25 fits Long.
private fun units(level: Int) = (level - 1L) * (level + 6L)

internal fun levelThreshold(level: Int): Long {
    require(level >= 1)
    return Math.multiplyExact(25L, units(level))
}

internal class ExperienceLevel(val total: Long) {
    init { require(total >= 0) }
    val level: Int
    init {
        var low = 1
        var high = Int.MAX_VALUE
        while (low + 1 < high) {
            val mid = low + (high - low) / 2
            if (units(mid) <= total / 25) low = mid else high = mid
        }
        level = low
    }
    val inLevel = total - levelThreshold(level)
    val nextCost = 200L + 50L * (level - 1)
    val rank = rankStep(level)
    val ranks = (ReaderRank.entries.map { rankStep(it.level) } + listOf(rankStep(40), rankStep(50)) +
        listOf(rank, rankStep(level + 10)).filter { it.rank == ReaderRank.SAGE })
        .distinct().filter { units(it.level) <= Long.MAX_VALUE / 25 }.sortedBy { it.level }
}

internal data class ExperienceAmounts(val pages: Long, val finishes: Long, val stages: Long, val personal: Long = 0) {
    val total = Math.addExact(Math.addExact(pages, finishes), Math.addExact(stages, personal))
}

/** The four sources share a single catalog snapshot. A grant outlives its optional card. */
internal class Experience(
    private val days: Map<LocalDate, ActivityDay>,
    facts: List<CompletionFact>,
    grants: List<PersonalGrant> = emptyList(),
) {
    val personal = grants.filter { it.active }.associateBy { it.goalId }
    val finishes = facts.sortedWith(compareBy<CompletionFact> { it.confirmedOn }
        .thenBy { it.confirmedAt }.thenBy { it.cycleId })
    val earned: Map<StageKey, LocalDate>
    val progress: Map<XpTrack, Long>
    val amounts: ExperienceAmounts
    val level: ExperienceLevel

    init {
        val stages = linkedMapOf<StageKey, LocalDate>()
        val counts = XpTrack.entries.associateWith { 0L }.toMutableMap()
        fun advance(track: XpTrack, count: Long, date: LocalDate) {
            val previous = counts.getValue(track)
            if (count <= previous) return
            counts[track] = count
            track.thresholds.forEachIndexed { index, threshold ->
                if (previous < threshold && count >= threshold) {
                    stages[StageKey(track, XpTier.entries[index])] = date
                }
            }
        }
        val streak = ReadingStreak()
        var pages = 0L
        for ((date, day) in days) {
            if (day.pages == 0L) continue
            pages = Math.addExact(pages, day.pages)
            streak.add(date)
            advance(XpTrack.STREAK, streak.best.toLong(), date)
            advance(XpTrack.PAGES, pages, date)
        }
        finishes.forEachIndexed { index, fact -> advance(XpTrack.CYCLES, index + 1L, fact.confirmedOn) }
        earned = stages
        progress = counts
        amounts = ExperienceAmounts(
            pages, finishes.size.toLong() * COMPLETION_XP, earned.keys.sumOf { it.tier.bonus.toLong() },
            personal.values.sumOf { it.actualXp.toLong() },
        )
        level = ExperienceLevel(amounts.total)
    }

    fun inWindow(window: DateWindow) = ExperienceAmounts(
        days.asSequence().filter { it.key in window }.sumOf { it.value.pages },
        finishes.count { it.confirmedOn in window }.toLong() * COMPLETION_XP,
        earned.asSequence().filter { it.value in window }.sumOf { it.key.tier.bonus.toLong() },
        personal.values.asSequence().filter { it.confirmedOn in window }.sumOf { it.actualXp.toLong() },
    )

    fun completionTier(cycleId: UUID): XpTier? {
        val number = finishes.indexOfFirst { it.cycleId == cycleId } + 1
        return XpTier.entries.getOrNull(XpTrack.CYCLES.thresholds.indexOf(number))
    }
}
