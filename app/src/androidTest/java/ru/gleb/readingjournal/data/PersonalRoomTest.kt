package ru.gleb.readingjournal.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ru.gleb.readingjournal.app.toScreen
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.ui.achievements.PersonalCard
import ru.gleb.readingjournal.ui.library.LibraryState
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PersonalRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "synthetic-goals-${UUID.randomUUID()}.db"
    private val directory = context.cacheDir.resolve("$file-covers")
    private val zone = ZoneId.of("Asia/Yekaterinburg")
    private val now = Instant.parse("2026-11-11T19:00:00Z")
    private val today = LocalDate.of(2026, 11, 12)
    private val details = GoalDetails("Вслух", "Прочитать рассказ", 150, GoalIcon.MOON, GoalAccent.AMBER)
    private lateinit var db: JournalDatabase
    private lateinit var clock: Clock
    private lateinit var journal: RoomJournal
    private lateinit var catalog: RoomCatalog

    @Before fun setup() = open(now)
    private fun open(instant: Instant) {
        clock = Clock.fixed(instant, ZoneOffset.UTC)
        db = JournalDatabase.open(context, file) { zone }
        journal = RoomJournal(db, clock)
        catalog = RoomCatalog(db, journal, CoverFiles(directory))
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(file)
        directory.deleteRecursively()
    }

    private fun command(change: GoalChange) = GoalCommand(UUID.randomUUID(), change)
    private suspend fun ref() = catalog.load().personal.goals.single().ref
    private suspend fun snapshot(total: Long) = catalog.load().toScreen(LibraryState(), clock).analytics.let {
        assertSame(it.statistics.xp, it.achievements.xp)
        assertEquals(total, it.statistics.xp.total)
        assertEquals(total, it.achievements.sources.sumOf { row -> row.total })
        assertEquals(total, it.achievements.history.sumOf { row -> row.amount.toLong() })
        it.achievements
    }

    private suspend inline fun <reified E : Exception> rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected ${E::class.java.simpleName}")
        } catch (e: Exception) {
            if (e !is E) throw e
        }
    }

    @Test fun claimEditRevokeReclaimAndDeleteKeepOnlyTheCorrectActualAmountAndDay() = runBlocking {
        val create = command(GoalChange.Save(null, details))
        catalog.applyGoal(create)
        catalog.applyGoal(create)
        val initial = ref()
        assertFalse(journal.settings().zoneLocked)
        val claim = command(GoalChange.Claim(initial))
        val paid = checkNotNull(catalog.applyGoal(claim))
        assertEquals(PersonalGrant(initial.id, claim.id, today, 150), paid)
        assertNull(catalog.applyGoal(claim))
        rejects<GoalConflict> { catalog.applyGoal(command(GoalChange.Claim(ref()))) }
        val edited = details.copy(title = "Семейное чтение", condition = "Прочитать вместе", nominal = 200)
        catalog.applyGoal(command(GoalChange.Save(ref(), edited)))
        val shown = snapshot(150).cards.filterIsInstance<PersonalCard>().single()
        assertEquals(200, shown.draft.nominal)
        assertEquals(150, shown.award?.actualXp)
        assertEquals("Семейное чтение", shown.title)
        assertEquals(paid, catalog.load().personal.grants.single())
        val undo = command(GoalChange.Revoke(initial.id, paid.grantId))
        catalog.applyGoal(undo)
        assertNull(catalog.applyGoal(claim))
        assertTrue(snapshot(0).history.isEmpty())
        rejects<GoalConflict> { catalog.applyGoal(claim.copy(id = UUID.randomUUID())) }
        db.close()
        open(now.plusSeconds(86400))
        val reclaimed = checkNotNull(catalog.applyGoal(command(GoalChange.Claim(ref()))))
        assertEquals(today.plusDays(1), reclaimed.confirmedOn)
        assertEquals(200, reclaimed.actualXp)
        assertEquals(2, snapshot(200).xp.level)
        catalog.applyGoal(undo)
        rejects<GoalConflict> { catalog.applyGoal(undo.copy(id = UUID.randomUUID())) }
        catalog.applyGoal(command(GoalChange.Delete(ref())))
        catalog.applyGoal(create)
        db.close()
        open(now.plusSeconds(86400 * 10))
        val after = snapshot(200)
        assertEquals(0L, after.sources.last().selected)
        assertEquals(2, after.xp.level)
        assertTrue(after.cards.none { it is PersonalCard })
        assertEquals("mine-${initial.id}", after.history.single().deletedKey)
        assertEquals(reclaimed, catalog.load().personal.grants.single())
        catalog.applyGoal(command(GoalChange.Revoke(initial.id, reclaimed.grantId)))
        assertEquals(1, snapshot(0).xp.level)
        assertTrue(journal.settings().zoneLocked)
    }

    @Test fun deletingAfterAnEditKeepsTheOriginalReceiptWithoutRepricingOrReusingItsId() = runBlocking {
        val create = command(GoalChange.Save(null, details))
        catalog.applyGoal(create)
        val claim = command(GoalChange.Claim(ref()))
        val paid = checkNotNull(catalog.applyGoal(claim))
        catalog.applyGoal(command(GoalChange.Save(ref(), details.copy(nominal = 200))))
        val edited = ref()
        rejects<GoalConflict> { catalog.applyGoal(command(GoalChange.Claim(edited))) }
        val remove = command(GoalChange.Delete(edited))
        catalog.applyGoal(remove)
        catalog.applyGoal(remove)
        catalog.applyGoal(create)
        assertNull(catalog.applyGoal(claim))
        assertEquals(150, snapshot(150).history.single().amount)
        catalog.applyGoal(command(GoalChange.Save(null, details)))
        assertNotEquals(edited.id, ref().id)
        assertFalse(snapshot(150).cards.last().complete)
        catalog.applyGoal(command(GoalChange.Revoke(edited.id, paid.grantId)))
        assertTrue(snapshot(0).history.isEmpty())
    }

    @Test fun zeroLocksTheZoneAtMidnightAndDeletedEqualAmountsRemainAddressable() = runBlocking {
        val grants = listOf(0, 600, 600).map { amount ->
            catalog.applyGoal(command(GoalChange.Save(null, details.copy(nominal = amount))))
            val card = ref()
            val fact = checkNotNull(catalog.applyGoal(command(GoalChange.Claim(card))))
            assertEquals(today, fact.confirmedOn)
            assertTrue(journal.settings().zoneLocked)
            assertTrue(snapshot(if (amount == 0) 0 else (card.id - 1) * 600).cards.last().complete)
            catalog.applyGoal(command(GoalChange.Delete(ref())))
            fact
        }
        db.close()
        open(now)
        assertEquals(3, snapshot(1200).history.size)
        rejects<GoalConflict> { catalog.applyGoal(command(GoalChange.Revoke(grants[1].goalId, grants[2].grantId))) }
        catalog.applyGoal(command(GoalChange.Revoke(grants[1].goalId, grants[1].grantId)))
        assertEquals(listOf(grants[0].grantId, grants[2].grantId), snapshot(600).history.map { it.grantId })
        for (fact in listOf(grants[0], grants[2])) {
            catalog.applyGoal(command(GoalChange.Revoke(fact.goalId, fact.grantId)))
        }
        assertTrue(snapshot(0).history.isEmpty())
        rejects<IllegalStateException> { journal.changeZone(ZoneId.of("UTC")) }
    }

    @Test fun invalidNumbersStaleConfirmationAndRollbackLeaveNoRewardOrZoneLock() = runBlocking {
        val create = command(GoalChange.Save(null, details))
        catalog.applyGoal(create)
        val stale = command(GoalChange.Claim(ref()))
        val edit = GoalChange.Save(ref(), details.copy(nominal = 600))
        rejects<IllegalArgumentException> { catalog.applyGoal(create.copy(change = edit)) }
        catalog.applyGoal(command(edit))
        rejects<GoalConflict> { catalog.applyGoal(stale) }
        assertFalse(journal.settings().zoneLocked)
        val apply = command(GoalChange.Claim(ref()))
        val sql = db.openHelper.writableDatabase
        for (value in listOf("-1", "601", "1.5")) {
            rejects<SQLiteConstraintException> { sql.execSQL("UPDATE personal_goals SET nominal=$value") }
            rejects<SQLiteConstraintException> {
                sql.execSQL("INSERT INTO personal_grants VALUES(1,zeroblob(16),0,$value,1)")
            }
        }
        val before = catalog.load()
        rejects<IllegalStateException> {
            db.withTransaction {
                assertEquals(600, catalog.applyGoal(apply)?.actualXp)
                assertTrue(journal.settings().zoneLocked)
                error("synthetic rollback")
            }
        }
        assertEquals(before, catalog.load())
        assertNull(db.journal().goalReceipt(apply.id))
        journal.changeZone(ZoneId.of("UTC"))
        assertEquals(today.minusDays(1), catalog.applyGoal(apply)?.confirmedOn)
        assertTrue(journal.settings().zoneLocked)
        assertEquals(600, snapshot(600).history.single().amount)
    }

    @Test fun concurrentClaimsAndRevocationsHaveOnlyOneWinnerAndCannotReplayOldCommands() = runBlocking {
        catalog.applyGoal(command(GoalChange.Save(null, details)))
        val original = ref()
        val another = JournalDatabase.open(context, file)
        try {
            val other = RoomCatalog(another, RoomJournal(another, clock), CoverFiles(directory))
            assertEquals(catalog.load(), other.load())
            suspend fun race(change: GoalChange) = coroutineScope {
                val ready = CompletableDeferred<Unit>()
                val pending = List(8) { i ->
                    async(Dispatchers.IO) {
                        val target = if (i % 2 == 0) catalog else other
                        val attempt = command(change)
                        ready.await()
                        try {
                            target.applyGoal(attempt)
                            attempt
                        } catch (_: GoalConflict) { null }
                    }
                }
                ready.complete(Unit)
                pending.awaitAll().filterNotNull().single()
            }
            val winner = race(GoalChange.Claim(original))
            assertEquals(winner.id, snapshot(150).history.single().grantId)
            val revoke = race(GoalChange.Revoke(original.id, winner.id))
            assertTrue(snapshot(0).history.isEmpty())
            val next = race(GoalChange.Claim(ref()))
            assertNull(other.applyGoal(winner))
            assertNull(catalog.applyGoal(revoke))
            assertEquals(next.id, snapshot(150).history.single().grantId)
            assertEquals(catalog.load(), other.load())
        } finally { another.close() }
    }
}
