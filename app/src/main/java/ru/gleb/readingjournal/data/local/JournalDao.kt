package ru.gleb.readingjournal.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import java.time.LocalDate
import java.util.UUID

internal data class ReadingDays(val earliestDay: LocalDate?, val latestDay: LocalDate?)

@Dao
internal interface JournalDao {
    @Query("SELECT * FROM library_version WHERE singleton = 1")
    suspend fun version(): LibraryVersion

    @Query("UPDATE library_version SET generation = generation + 1 WHERE singleton = 1")
    suspend fun advanceGeneration(): Int

    // Children, including page and note receipts, cascade from books and cycles.
    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteBook(id: UUID): Int

    @Query("UPDATE books SET pinOrder = :position WHERE id = :id")
    suspend fun pin(id: UUID, position: Long?): Int

    @Query("DELETE FROM books") suspend fun clearBooks()
    @Query("DELETE FROM tags") suspend fun clearTags()
    @Query("DELETE FROM goal_commands") suspend fun clearGoalReceipts()
    @Query("DELETE FROM personal_grants") suspend fun clearGrants()
    @Query("DELETE FROM personal_goals") suspend fun clearGoals()

    @Query("SELECT * FROM journal_settings WHERE singleton = 1")
    suspend fun settings(): SettingsRow?

    @Update suspend fun update(settings: SettingsRow): Int

    @Insert suspend fun insert(book: BookRow)
    @Insert suspend fun insert(cycle: CycleRow)
    @Insert suspend fun insert(record: RecordRow)
    @Insert suspend fun insert(span: ConfirmationSpan)

    @Query("SELECT * FROM books")
    suspend fun books(): List<BookRow>

    @Query("SELECT * FROM reading_cycles ORDER BY ordinal DESC")
    suspend fun allCycles(): List<CycleRow>

    @Query("SELECT * FROM completion_facts")
    suspend fun completionFacts(): List<CompletionRow>

    @Query("SELECT * FROM completion_facts WHERE cycleId = :cycleId")
    suspend fun completion(cycleId: UUID): CompletionRow?

    @Upsert suspend fun store(completion: CompletionRow)

    @Query("SELECT MIN(readingDate) AS earliestDay, MAX(readingDate) AS latestDay FROM reading_records WHERE cycleId = :cycleId")
    suspend fun readingDays(cycleId: UUID): ReadingDays

    @Query("SELECT * FROM tags ORDER BY normalized")
    suspend fun tags(): List<TagRow>

    @Query("SELECT * FROM book_tags")
    suspend fun links(): List<BookTagRow>

    @Query("SELECT tagId FROM book_tags WHERE bookId = :bookId")
    suspend fun tagIds(bookId: UUID): List<UUID>

    @Query("DELETE FROM book_tags WHERE bookId = :bookId")
    suspend fun unlink(bookId: UUID)

    @Query("DELETE FROM tags WHERE id = :id AND label = :label")
    suspend fun deleteTag(id: UUID, label: String): Int

    @Query("UPDATE tags SET label = :label, normalized = :key WHERE id = :id AND label = :previous")
    suspend fun renameTag(id: UUID, previous: String, label: String, key: String): Int

    @Query("UPDATE books SET manualOrder = :position WHERE id = :id")
    suspend fun move(id: UUID, position: Long): Int

    @Query("SELECT MIN(manualOrder) FROM books")
    suspend fun firstPosition(): Long?

    @Query("SELECT coverKey FROM books WHERE coverKey IS NOT NULL")
    suspend fun covers(): List<String>

    @Insert suspend fun insert(tag: TagRow)
    @Insert suspend fun insert(links: List<BookTagRow>)
    @Update suspend fun update(book: BookRow): Int
    @Update suspend fun update(cycle: CycleRow): Int

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun book(id: UUID): BookRow?

    @Query("SELECT * FROM reading_cycles WHERE bookId = :bookId ORDER BY ordinal")
    suspend fun cycles(bookId: UUID): List<CycleRow>

    @Query("SELECT * FROM reading_cycles WHERE bookId = :bookId AND id = :cycleId")
    suspend fun cycle(bookId: UUID, cycleId: UUID): CycleRow?

    @Insert suspend fun insert(receipt: PageReceipt)
    @Update suspend fun update(record: RecordRow): Int

    @Query("SELECT * FROM page_commands WHERE id = :id")
    suspend fun receipt(id: UUID): PageReceipt?

    @Query("DELETE FROM reading_records WHERE id = :id")
    suspend fun deleteRecord(id: UUID): Int

    @Query("DELETE FROM confirmation_spans WHERE recordId = :recordId")
    suspend fun clearSpans(recordId: UUID): Int

    @Query("SELECT * FROM reading_records WHERE id = :id")
    suspend fun record(id: UUID): RecordRow?

    @Query("SELECT * FROM reading_records WHERE cycleId = :cycleId ORDER BY savedOrder")
    suspend fun records(cycleId: UUID): List<RecordRow>

    @Query("SELECT * FROM reading_records ORDER BY savedOrder")
    suspend fun allRecords(): List<RecordRow>

    @Query("SELECT * FROM confirmation_spans ORDER BY recordId, rangeStart")
    suspend fun allSpans(): List<ConfirmationSpan>

    @Query("""SELECT s.* FROM confirmation_spans s JOIN reading_records r ON s.recordId = r.id
        WHERE r.cycleId = :cycleId ORDER BY s.recordId, s.rangeStart""")
    suspend fun cycleSpans(cycleId: UUID): List<ConfirmationSpan>

    @Query("SELECT * FROM confirmation_spans WHERE recordId = :recordId ORDER BY rangeStart")
    suspend fun spans(recordId: UUID): List<ConfirmationSpan>

    @Query("SELECT * FROM book_notes ORDER BY id")
    suspend fun allNotes(): List<BookNoteRow>

    @Query("SELECT * FROM book_notes WHERE bookId = :bookId ORDER BY id")
    suspend fun notes(bookId: UUID): List<BookNoteRow>

    @Query("SELECT * FROM book_notes WHERE bookId = :bookId AND id = :id")
    suspend fun note(bookId: UUID, id: UUID): BookNoteRow?

    @Insert suspend fun insert(note: BookNoteRow)
    @Update suspend fun update(note: BookNoteRow): Int

    @Query("DELETE FROM book_notes WHERE bookId = :bookId AND id = :id AND revision = :revision")
    suspend fun removeNote(bookId: UUID, id: UUID, revision: Long): Int

    @Query("SELECT * FROM cycle_reviews")
    suspend fun allReviews(): List<ReviewRow>

    @Query("SELECT * FROM cycle_reviews WHERE cycleId = :id")
    suspend fun review(id: UUID): ReviewRow?

    @Insert suspend fun insert(review: ReviewRow)
    @Update suspend fun update(review: ReviewRow): Int

    @Query("DELETE FROM cycle_reviews WHERE cycleId = :id")
    suspend fun removeReview(id: UUID): Int

    @Query("SELECT * FROM note_commands WHERE id = :id")
    suspend fun noteReceipt(id: UUID): NoteReceipt?

    @Insert suspend fun insert(receipt: NoteReceipt)

    @Query("SELECT * FROM personal_goals ORDER BY id")
    suspend fun goals(): List<GoalRow>

    @Query("SELECT * FROM personal_goals WHERE id = :id")
    suspend fun goal(id: Long): GoalRow?

    @Insert suspend fun insert(goal: GoalRow)
    @Update suspend fun update(goal: GoalRow): Int

    @Query("DELETE FROM personal_goals WHERE id = :id AND revision = :revision")
    suspend fun deleteGoal(id: Long, revision: UUID): Int

    @Query("SELECT * FROM personal_grants ORDER BY goalId")
    suspend fun grants(): List<GrantRow>

    @Query("SELECT * FROM personal_grants WHERE goalId = :id")
    suspend fun grant(id: Long): GrantRow?

    @Upsert suspend fun store(row: GrantRow)

    @Query("UPDATE personal_grants SET active = 0 WHERE goalId = :goal AND grantId = :grant AND active = 1")
    suspend fun revoke(goal: Long, grant: UUID): Int

    @Query("SELECT * FROM goal_commands WHERE id = :id")
    suspend fun goalReceipt(id: UUID): GoalReceipt?

    @Insert suspend fun insert(receipt: GoalReceipt)
}
