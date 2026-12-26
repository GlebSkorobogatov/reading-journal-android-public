package ru.gleb.readingjournal.ui.achievements

import java.time.LocalDate
import java.util.UUID
import ru.gleb.readingjournal.domain.model.MAX_PERSONAL_XP
import ru.gleb.readingjournal.ui.overview.Period
import ru.gleb.readingjournal.ui.overview.XpUi
import ru.gleb.readingjournal.ui.overview.plural
import ru.gleb.readingjournal.domain.model.ExperienceLevel
import ru.gleb.readingjournal.domain.model.RankStep
import ru.gleb.readingjournal.domain.model.levelThreshold

internal typealias Track = ru.gleb.readingjournal.domain.model.XpTrack
internal typealias Tier = ru.gleb.readingjournal.domain.model.XpTier
internal typealias Rank = ru.gleb.readingjournal.domain.model.ReaderRank

internal val Track.title get() = when (this) {
    Track.STREAK -> "Сила привычки"
    Track.PAGES -> "Страница за страницей"
    Track.CYCLES -> "Путь читателя"
}

internal val Track.description get() = when (this) {
    Track.STREAK -> "Лучшая серия дней подряд хотя бы с одной новой страницей. Пропуск не сбрасывает рекорд."
    Track.PAGES -> "Новые подтверждённые страницы за всё время. В одном прочтении каждая страница учитывается один раз."
    Track.CYCLES -> "Завершённые прочтения, включая перечитывания. Завершения до дневника не учитываются."
}

internal fun Track.unit(count: Long) = when (this) {
    Track.STREAK -> plural(count, "день", "дня", "дней")
    Track.PAGES -> plural(count, "страница", "страницы", "страниц")
    Track.CYCLES -> plural(count, "прочтение", "прочтения", "прочтений")
}

internal enum class AwardStatus(val label: String) {
    EARNED("Получено"), PENDING("Не получено"), UNKNOWN("— · неизвестно")
}

internal data class StageUi(val tier: Tier, val threshold: Int, val status: AwardStatus, val date: LocalDate?)

internal sealed interface CollectionCard {
    val key: String
    val title: String
    val complete: Boolean
}

internal data class TrackCard(
    val track: Track, val progress: Long?, val stages: List<StageUi>,
) : CollectionCard {
    override val key get() = track.id
    override val title get() = track.title
    val current = stages.lastOrNull { it.status == AwardStatus.EARNED }
    val next = stages.firstOrNull { it.status == AwardStatus.PENDING }
    override val complete = current?.tier == Tier.V
    val target = next ?: stages.last().takeIf { complete }
    val fraction = if (progress != null && target != null) {
        (progress.toFloat() / target.threshold).coerceAtMost(1f)
    } else null
}

internal enum class PersonalIcon(val label: String) {
    NONE("Без значка"), BOOKMARK("Закладка"), LEAF("Лист"), MOON("Луна")
}
internal enum class Accent(val label: String) {
    DEFAULT("Основной"), GREEN("Зелёный"), AMBER("Янтарный")
}
internal data class PersonalDraft(
    val title: String = "", val condition: String = "", val points: String = "",
    val icon: PersonalIcon = PersonalIcon.NONE, val accent: Accent = Accent.DEFAULT,
) {
    val nominal = points.takeIf { input -> input.all { it in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it in 0..MAX_PERSONAL_XP }
    val valid = title.isNotBlank() && condition.isNotBlank() && nominal != null
}
internal data class PersonalAward(val date: LocalDate, val actualXp: Int, val grantId: UUID? = null)
internal data class PersonalCard(
    override val key: String, val draft: PersonalDraft, val award: PersonalAward?,
    val revision: UUID? = null,
) : CollectionCard {
    override val title get() = draft.title
    override val complete get() = award != null
}

internal sealed interface PersonalAction {
    data class Save(
        val key: String?, val draft: PersonalDraft, val revision: UUID? = null, val commandId: UUID = UUID.randomUUID(),
    ) : PersonalAction
    data class Receive(val key: String, val revision: UUID? = null) : PersonalAction
    data class Revoke(val key: String, val grantId: UUID? = null) : PersonalAction
    data class Delete(val key: String, val revision: UUID? = null) : PersonalAction
}

internal fun RankStep.toUi(): RankUi {
    val title = when (rank) {
        Rank.SEEKER -> "Искатель"
        Rank.STUDENT -> "Ученик"
        Rank.EXPLORER -> "Исследователь"
        Rank.KEEPER -> "Хранитель знаний"
        Rank.SAGE -> "Мудрец ${roman(checkNotNull(degree))}"
    }
    return RankUi(rank, title, level, levelThreshold(level))
}

internal fun ExperienceLevel.toUi() = XpUi(level, rank.toUi().title, total, inLevel, nextCost)

internal data class RankUi(val rank: Rank, val title: String, val level: Int, val threshold: Long)
internal enum class Source(val label: String) {
    PAGES("Новые страницы"), FINISH("Завершения"), STAGES("Ступени"), PERSONAL("Личные награды")
}
internal data class SourceUi(val source: Source, val total: Long, val selected: Long)
internal data class RewardUi(
    val source: Source, val title: String, val date: LocalDate, val amount: Int,
    val deletedKey: String? = null, val grantId: UUID? = null,
)
internal data class AchievementsUi(
    val xp: XpUi, val ranks: List<RankUi>, val currentRank: RankUi, val period: Period,
    val sources: List<SourceUi>, val cards: List<CollectionCard>, val history: List<RewardUi>,
    val caption: String? = null, val notice: String? = null,
)

private fun roman(number: Int): String = buildString {
    var remaining = number
    // A bar multiplies by 1000. Keep high degrees compact even at Long.MAX_VALUE XP.
    if (number >= 4000) {
        roman(number / 1000).forEach { append(it).append('\u0305') }
        remaining %= 1000
    }
    for ((value, symbol) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C",
        90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) {
        repeat(remaining / value) { append(symbol) }
        remaining %= value
    }
}
