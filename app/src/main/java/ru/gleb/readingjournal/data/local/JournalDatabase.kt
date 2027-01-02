package ru.gleb.readingjournal.data.local

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.migration.AutoMigrationSpec
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import ru.gleb.readingjournal.domain.model.DisplayPreferences
import ru.gleb.readingjournal.domain.model.MAX_PERSONAL_XP
import ru.gleb.readingjournal.domain.model.requireNamed
import java.time.ZoneId

@Database(
    entities = [SettingsRow::class, BookRow::class, CycleRow::class, RecordRow::class, ConfirmationSpan::class,
        TagRow::class, BookTagRow::class, CompletionRow::class, PageReceipt::class,
        BookNoteRow::class, ReviewRow::class, NoteReceipt::class,
        GoalRow::class, GrantRow::class, GoalReceipt::class, LibraryVersion::class],
    version = 7,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = PreserveProgress::class),
        AutoMigration(from = 4, to = 5, spec = GuardRatings::class),
        AutoMigration(from = 5, to = 6, spec = GuardPersonalXp::class),
        AutoMigration(from = 6, to = 7, spec = TrackLibraryWrites::class)],
    exportSchema = true,
)
@TypeConverters(JournalConverters::class)
internal abstract class JournalDatabase : RoomDatabase() {
    abstract fun journal(): JournalDao

    companion object {
        fun open(
            context: Context,
            name: String = "journal.db",
            deviceZone: () -> ZoneId = ZoneId::systemDefault,
        ): JournalDatabase = Room.databaseBuilder(context.applicationContext, JournalDatabase::class.java, name)
            .addCallback(InitialSettings(deviceZone))
            .build()
    }
}

// Only a new database may inherit the phone's zone. Missing settings on reopen are an error.
private class InitialSettings(private val deviceZone: () -> ZoneId) : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        installLibraryVersion(db)
        installRatingGuard(db)
        installPersonalXpGuards(db)
        val zone = deviceZone()
        zone.requireNamed()
        val display = DisplayPreferences()
        db.execSQL(
            """INSERT INTO journal_settings
                (singleton, zone, zoneLocked, lastOrder, theme, layout, sortKey, direction, period)
                VALUES (1, ?, 0, 0, ?, ?, ?, ?, ?)""",
            arrayOf(
                zone.id, display.theme.name, display.layout.name,
                display.sortKey.name, display.direction.name, display.period.name,
            ),
        )
    }
}


// v3 did not distinguish a separately entered high-water mark from one advanced by a record.
internal class PreserveProgress : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE reading_cycles SET independentReached = reachedMax")
    }
}

// SQLite's INTEGER affinity alone permits non-integral REAL values.
private fun installRatingGuard(db: SupportSQLiteDatabase) {
    for (operation in listOf("INSERT", "UPDATE")) {
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS rating_$operation BEFORE $operation ON reading_cycles
            WHEN NEW.rating IS NOT NULL AND (typeof(NEW.rating) != 'integer' OR NEW.rating NOT BETWEEN 1 AND 10)
            BEGIN SELECT RAISE(ABORT, 'Invalid cycle rating'); END""")
    }
}

internal class GuardRatings : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        // Never let a cursor silently truncate an invalid pre-existing REAL to an Int.
        db.query("""SELECT 1 FROM reading_cycles WHERE rating IS NOT NULL AND
            (typeof(rating) != 'integer' OR rating NOT BETWEEN 1 AND 10) LIMIT 1""").use {
            check(!it.moveToFirst()) { "Invalid rating in previous schema" }
        }
        installRatingGuard(db)
    }
}

private fun installPersonalXpGuards(db: SupportSQLiteDatabase) {
    for ((table, field) in listOf("personal_goals" to "nominal", "personal_grants" to "actualXp")) {
        for (operation in listOf("INSERT", "UPDATE")) {
            db.execSQL("""CREATE TRIGGER IF NOT EXISTS ${table}_$operation BEFORE $operation ON $table
                WHEN typeof(NEW.$field) != 'integer' OR NEW.$field NOT BETWEEN 0 AND $MAX_PERSONAL_XP
                BEGIN SELECT RAISE(ABORT, 'Invalid personal XP'); END""")
        }
    }
}

internal class GuardPersonalXp : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) = installPersonalXpGuards(db)
}

// The counters participate in the writer's SQLite transaction, even from another connection.
// Do not use PRAGMA data_version here: pooled reads need not run on the same connection.
private fun installLibraryVersion(db: SupportSQLiteDatabase) {
    db.execSQL("INSERT INTO library_version(singleton, generation, revision) VALUES(1, 0, 0)")
    val tables = listOf("journal_settings", "books", "reading_cycles", "reading_records", "confirmation_spans",
        "completion_facts", "tags", "book_tags", "book_notes", "cycle_reviews", "personal_goals",
        "personal_grants", "goal_commands", "note_commands", "page_commands")
    for (table in tables) for (op in listOf("INSERT", "UPDATE", "DELETE")) {
        db.execSQL("""CREATE TRIGGER changed_${table}_$op AFTER $op ON $table
            BEGIN UPDATE library_version SET revision = revision + 1 WHERE singleton = 1; END""")
    }
}

internal class TrackLibraryWrites : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) = installLibraryVersion(db)
}
