package ru.gleb.readingjournal.data.repository

import ru.gleb.readingjournal.data.local.*
import ru.gleb.readingjournal.domain.model.*
import java.security.MessageDigest
import java.util.Base64

private fun GoalCommand.receipt(): GoalReceipt {
    val payload = when (val edit = change) {
        is GoalChange.Save -> with(edit.details) {
            "save/${edit.original}/$nominal/$icon/$accent/${title.length}/$title$condition"
        }
        is GoalChange.Delete -> "delete/${edit.goal}"
        is GoalChange.Claim -> "claim/${edit.goal}"
        is GoalChange.Revoke -> "revoke/${edit.goalId}/${edit.grantId}"
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray())
    return GoalReceipt(id, Base64.getEncoder().encodeToString(digest))
}

private suspend fun JournalDao.current(ref: GoalRef) =
    goal(ref.id)?.takeIf { it.revision == ref.revision } ?: throw GoalConflict()

/** Called inside one write transaction, including the zone lock and replay check. */
internal suspend fun JournalDao.applyGoal(command: GoalCommand, calendar: JournalCalendar): PersonalGrant? {
    val (id, change) = command
    val token = command.receipt()
    goalReceipt(id)?.let {
        require(it == token)
        return null
    }
    val issued = when (change) {
        is GoalChange.Save -> {
            val original = change.original
            if (original == null) insert(GoalRow(change.details, id))
            else check(update(current(original).copy(details = change.details, revision = id)) == 1)
            null
        }
        is GoalChange.Delete -> {
            if (deleteGoal(change.goal.id, change.goal.revision) != 1) throw GoalConflict()
            null
        }
        is GoalChange.Claim -> {
            val card = current(change.goal)
            if (grant(card.id)?.grant?.active == true) throw GoalConflict()
            val fact = PersonalGrant(card.id, id, calendar.today, card.details.nominal)
            store(GrantRow(fact))
            val settings = checkNotNull(settings())
            if (!settings.zoneLocked) check(update(settings.copy(zoneLocked = true)) == 1)
            check(update(card.copy(revision = id)) == 1)
            fact
        }
        is GoalChange.Revoke -> {
            if (revoke(change.goalId, change.grantId) != 1) throw GoalConflict()
            goal(change.goalId)?.let { check(update(it.copy(revision = id)) == 1) }
            null
        }
    }
    insert(token)
    return issued
}
