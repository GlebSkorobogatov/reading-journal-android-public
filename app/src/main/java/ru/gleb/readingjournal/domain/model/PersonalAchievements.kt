package ru.gleb.readingjournal.domain.model

import java.time.LocalDate
import java.util.UUID

internal const val MAX_PERSONAL_XP = 600
internal enum class GoalIcon { NONE, BOOKMARK, LEAF, MOON }
internal enum class GoalAccent { DEFAULT, GREEN, AMBER }

internal data class GoalDetails(
    val title: String,
    val condition: String,
    val nominal: Int,
    val icon: GoalIcon = GoalIcon.NONE,
    val accent: GoalAccent = GoalAccent.DEFAULT,
) {
    init {
        require(title.isNotBlank() && condition.isNotBlank())
        require(nominal in 0..MAX_PERSONAL_XP)
    }
}

// The last successful command identifies the snapshot shown for confirmation.
internal data class GoalRef(val id: Long, val revision: UUID)
internal data class PersonalGoal(val ref: GoalRef, val details: GoalDetails)

internal data class PersonalGrant(
    val goalId: Long,
    val grantId: UUID,
    val confirmedOn: LocalDate,
    val actualXp: Int,
    val active: Boolean = true,
) {
    init {
        require(goalId > 0 && actualXp in 0..MAX_PERSONAL_XP)
    }
}

internal data class PersonalCollection(
    val goals: List<PersonalGoal> = emptyList(),
    val grants: List<PersonalGrant> = emptyList(),
)

internal sealed interface GoalChange {
    data class Save(val original: GoalRef?, val details: GoalDetails) : GoalChange
    data class Claim(val goal: GoalRef) : GoalChange
    data class Delete(val goal: GoalRef) : GoalChange
    data class Revoke(val goalId: Long, val grantId: UUID) : GoalChange
}

internal data class GoalCommand(val id: UUID, val change: GoalChange)
internal class GoalConflict : IllegalStateException()
