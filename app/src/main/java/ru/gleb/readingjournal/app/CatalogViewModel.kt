package ru.gleb.readingjournal.app

import android.app.Application
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import ru.gleb.readingjournal.data.backup.LibraryChanged
import ru.gleb.readingjournal.data.backup.RestoreStage
import ru.gleb.readingjournal.data.backup.RoomRestore
import ru.gleb.readingjournal.data.local.LibraryVersion
import ru.gleb.readingjournal.data.backup.ManualExport
import ru.gleb.readingjournal.data.backup.backupSnapshot
import ru.gleb.readingjournal.data.local.JournalDatabase
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.data.repository.RoomCatalog
import ru.gleb.readingjournal.data.repository.RoomJournal
import ru.gleb.readingjournal.domain.model.*
import ru.gleb.readingjournal.domain.port.CycleRepository
import ru.gleb.readingjournal.domain.port.DependentFacts
import ru.gleb.readingjournal.domain.port.ReadingRepository
import ru.gleb.readingjournal.domain.port.SettingsRepository
import ru.gleb.readingjournal.ui.achievements.PersonalAction
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.library.*
import ru.gleb.readingjournal.ui.notes.NoteDraft
import ru.gleb.readingjournal.ui.notes.NoteTarget
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId
import ru.gleb.readingjournal.ui.overview.Direction
import ru.gleb.readingjournal.ui.overview.journal
import ru.gleb.readingjournal.domain.model.SortDirection as StoredDirection
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal class CatalogViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val db = JournalDatabase.open(app)
    private val clock = Clock.systemUTC()
    val export = ExportController(viewModelScope, ManualExport(app.cacheDir, clock, db::backupSnapshot))
    private val journal = RoomJournal(db, clock)
    private val readings: ReadingRepository = journal
    private val settings: SettingsRepository = journal
    private val cycleRepository: CycleRepository = journal
    val covers = CoverFiles(app.filesDir.resolve("covers"))
    val reader: suspend (String) -> ImageBitmap? = { covers.thumbnail(it)?.asImageBitmap() }
    private val repository = RoomCatalog(db, journal, covers)
    private val mutable = MutableStateFlow<CatalogState?>(null)
    val state = mutable.asStateFlow()
    private val failure = MutableStateFlow<String?>(null)
    val error = failure.asStateFlow()
    private val notices = MutableSharedFlow<String?>(extraBufferCapacity = 1)
    val awards = notices.asSharedFlow()

    private val roomRestore = RoomRestore(db, repository, clock, covers::retire)
    private var displayed: LibraryVersion? = null
    private var committing = false
    private var cleared = false
    val restore = RestoreController(viewModelScope, clock, ::beginRestore, ::replace)

    private companion object {
        // All Activities share one local journal, including during recreation and in split screen.
        val writes = Mutex()
        val replacements = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    }

    init {
        load()
        viewModelScope.launch {
            replacements.collect { generation ->
                if (state.value?.generation != generation) load()
            }
        }
    }

    private suspend fun beginRestore(): LibraryVersion = writes.withLock {
        val expected = db.journal().version()
        if (displayed != expected) {
            load()
            throw LibraryChanged()
        }
        expected
    }

    private suspend fun replace(stage: RestoreStage, expected: LibraryVersion): Boolean = writes.withLock {
        committing = true
        try {
            // After explicit consent finish the commit, cleanup and publication as one operation.
            withContext(NonCancellable) {
                val result = roomRestore.replace(stage, expected) { catalog ->
                    catalog.toScreen(LibraryState(tags = emptyList()), clock)
                }
                val generation = result.version.generation
                displayed = result.version
                failure.value = null
                notices.tryEmit(null)
                publish(result.projection.copy(generation = generation))
                replacements.emit(generation)
                result.cleanupComplete
            }
        } catch (changed: LibraryChanged) {
            load()
            throw changed
        } finally {
            committing = false
            if (cleared) db.close()
        }
    }

    fun load() = viewModelScope.launch {
        writes.withLock {
            failure.value = null
            try {
                val version = db.journal().version()
                val filters = if (saved.get<Long>("generation") != version.generation) LibraryFilters() else LibraryFilters(
                    saved["query"] ?: "", saved.get<String>("status")?.let(ReadingStatus::valueOf),
                    TagFilter(saved.get<ArrayList<String>>("tags").orEmpty().toSet(), saved["without"] ?: false,
                        saved.get<String>("match")?.let(TagMatch::valueOf) ?: TagMatch.ANY),
                )
                val previous = LibraryState(filters = filters, tags = emptyList())
                val loaded = withContext(Dispatchers.Default) { repository.load().toScreen(previous, clock) }
                displayed = version
                publish(loaded.copy(generation = version.generation))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.value = null
                failure.value = "Не удалось открыть библиотеку. Данные не сброшены."
            }
        }
    }

    fun dismiss() { failure.value = null }
    fun today(): LocalDate = LocalDate.now(clock.withZone(checkNotNull(state.value).settings.zone))

    private fun publish(value: CatalogState) {
        mutable.value = value
        val filters = value.library.filters
        saved["generation"] = value.generation
        saved["query"] = filters.query
        saved["status"] = filters.status?.name
        saved["tags"] = ArrayList(filters.tags.ids)
        saved["without"] = filters.tags.withoutTags
        saved["match"] = filters.tags.match.name
    }

    private suspend fun performWrite(command: suspend (CatalogState) -> Unit): Boolean {
        val generation = state.value?.generation ?: return false
        return writes.withLock {
            try {
                if (state.value?.generation != generation || db.journal().version().generation != generation) {
                    load()
                    return@withLock false
                }
                command(checkNotNull(state.value))
                displayed = db.journal().version()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: GoalConflict) {
                refresh()
                if (state.value != null) failure.value = "Достижение изменилось. Проверьте карточку и историю наград."
                false
            } catch (_: NoteConflict) {
                refresh()
                failure.value = "Записи изменились. Откройте форму заново и проверьте данные."
                false
            } catch (_: ru.gleb.readingjournal.domain.port.BookChanged) {
                refresh()
                failure.value = "Книга изменилась. Проверьте данные и повторите действие."
                false
            } catch (_: DependentFacts) {
                failure.value = "Проверьте все затронутые страницы и даты цикла. Изменения не сохранены."
                false
            } catch (e: CycleConflict) {
                failure.value = when (e.problem) {
                    CycleProblem.STALE -> "Цикл изменился. Откройте его заново и проверьте статус."
                    CycleProblem.OPEN_CYCLE -> "У книги уже есть незавершённый цикл."
                    CycleProblem.DATES -> "Даты противоречат друг другу, текущему дню или сохранённым записям чтения."
                }
                false
            } catch (_: Exception) {
                failure.value = "Не удалось сохранить изменения. Проверьте данные и свободное место."
                false
            }
        }
    }

    private fun write(command: suspend (CatalogState) -> Unit) = viewModelScope.launch { performWrite(command) }

    suspend fun changePersonal(action: PersonalAction): Boolean = viewModelScope.async {
        performWrite {
            val issued = repository.applyGoal(action.command())
            refresh()
            if (issued != null && state.value?.analytics?.index?.activity?.experience
                    ?.personal?.get(issued.goalId) == issued) {
                notices.emit("Награда получена · +${issued.actualXp} XP")
            }
        }
    }.await()

    suspend fun changeNote(entry: CatalogEntry, target: NoteTarget, draft: NoteDraft?): Boolean =
        viewModelScope.async {
            performWrite {
                repository.applyNote(requireNotNull(entry.noteCommand(target, draft)))
                refresh()
            }
        }.await()

    suspend fun changeCycle(edition: LocalEdition, cycleId: CycleId, change: CycleChange): Boolean {
        val cycle = edition.source.cycles.firstOrNull { it.cycle.id.toString() == cycleId.value } ?: return false
        val command = CycleCommand(UUID.randomUUID(), edition.source.book.id, cycle.cycle.id, cycle.revision, change)
        // The write and the refresh share the ViewModel lifetime, including Activity recreation.
        return viewModelScope.async {
            performWrite { before ->
                cycleRepository.change(command)
                refresh()
                if (cycle.completion == null) {
                    state.value?.analytics?.awardNotice(before.analytics, command)?.let { notices.emit(it) }
                }
            }
        }.await()
    }

    private suspend fun applyRecord(command: PageCommand, submission: RecordSubmission? = null): Boolean {
        var applied = false
        val success = performWrite { before ->
            val result = try {
                readings.applyPages(command)
            } catch (conflict: CycleConflict) {
                // Reopening after a stale edit must show the newer revision.
                refresh()
                throw conflict
            }
            applied = result != null || command.change is PageChange.Delete
            if (!applied) submission?.releaseReceipt()
            refresh()
            if (applied) {
                state.value?.analytics?.awardNotice(before.analytics, command)?.let { notices.emit(it) }
            } else if (state.value != null) {
                failure.value = "Запись не добавлена. Проверьте уже подтверждённые страницы на карте."
            }
        }
        return success && applied
    }

    fun saveRecord(submission: RecordSubmission, command: PageCommand) {
        if (submission.saving || submission.saved) return
        submission.saving = true
        viewModelScope.launch {
            try {
                submission.saved = applyRecord(command, submission)
            } finally {
                submission.saving = false
            }
        }
    }

    suspend fun deleteRecord(edition: LocalEdition, cycleId: CycleId, order: Long): Boolean {
        val command = edition.sourceCycle(cycleId)?.deleteCommand(order) ?: return false
        return viewModelScope.async { applyRecord(command) }.await()
    }

    fun stepPeriod(direction: Direction) {
        write { current ->
            val period = current.analytics.period.step(direction)?.journal ?: return@write
            val display = current.settings.display.copy(period = period)
            val analytics = withContext(Dispatchers.Default) {
                LocalAnalytics(current.analytics.index, JournalCalendar(clock, current.settings.zone), period)
            }
            settings.updateDisplay(display)
            val latest = checkNotNull(state.value)
            publish(latest.copy(settings = latest.settings.copy(display = display), analytics = analytics))
        }
    }

    // Resample on resume and at the next local midnight, including 23/25-hour days.
    fun watchJournalDate() = viewModelScope.launch {
        while (isActive) {
            val zone = state.value?.settings?.zone ?: break
            val calendar = JournalCalendar(clock, zone)
            if (state.value?.analytics?.today != calendar.today) {
                writes.withLock {
                    val current = state.value ?: return@launch
                    if (current.settings.zone != zone) return@launch
                    val analytics = withContext(Dispatchers.Default) {
                        LocalAnalytics(current.analytics.index, calendar, current.settings.display.period)
                    }
                    mutable.value = checkNotNull(state.value).copy(analytics = analytics)
                }
            }
            val midnight = calendar.dayBounds(calendar.today).endExclusive
            delay(Duration.between(clock.instant(), midnight).toMillis().coerceAtLeast(1))
        }
    }

    fun theme(mode: ThemeMode) = write { current ->
        val display = current.settings.display.copy(theme = Theme.valueOf(mode.name))
        settings.updateDisplay(display)
        val latest = checkNotNull(state.value)
        publish(latest.copy(settings = latest.settings.copy(display = display)))
    }

    fun zone(zone: ZoneId) = write {
        settings.changeZone(zone)
        refresh()
    }

    fun changePin(id: BookId, direction: Direction?) = write { current ->
        if (current.reading.books.none { it.id == id }) return@write
        val previous = current.reading.pins
        val next = previous.toMutableList()
        val index = previous.indexOf(id)
        if (direction == null) {
            if (index >= 0) next.removeAt(index) else next.add(id)
        } else {
            val target = index + direction.offset
            if (index < 0 || target !in previous.indices) return@write
            next.add(target, next.removeAt(index))
        }
        repository.setPins(previous.map { UUID.fromString(it.value) }, next.map { UUID.fromString(it.value) })
        refresh()
    }

    private val deleting = MutableStateFlow(false)
    val deletingBook = deleting.asStateFlow()

    fun deleteBook(edition: LocalEdition, generation: Long) {
        if (deleting.value || export.state.value != ExportUi.Idle) return
        deleting.value = true
        viewModelScope.launch {
            try {
                performWrite { before ->
                    val updated = repository.deleteBook(edition.source, generation) { catalog ->
                        catalog.toScreen(before.library.copy(menu = null, undoOrder = null, rangeOffer = null), clock)
                    }
                    notices.tryEmit(null)
                    publish(updated.copy(generation = generation))
                }
            } finally {
                deleting.value = false
            }
        }
    }

    fun action(action: LibraryAction) {
        val current = state.value ?: return
        val before = current.library
        when (action) {
            is LibraryAction.RenameTag, is LibraryAction.DeleteTag -> {
                val id = if (action is LibraryAction.RenameTag) action.id else (action as LibraryAction.DeleteTag).id
                val tag = before.tags.firstOrNull { it.id == id }?.let { Tag(UUID.fromString(id), it.label) } ?: return
                write {
                    if (action is LibraryAction.RenameTag) repository.rename(tag, action.label)
                    else repository.delete(tag)
                    refresh()
                }
                return
            }
            else -> Unit
        }
        val after = before.reduce(action)
        if (after == before) return
        if (before.layout != after.layout || before.sort != after.sort) {
            // Close the menu immediately. Only publish persisted choices after Room succeeds.
            publish(current.copy(library = before.copy(menu = null)))
            write { snapshot ->
                val stored = snapshot.settings.display
                val layoutChanged = before.layout != after.layout
                val display = if (layoutChanged) stored.copy(layout = Layout.valueOf(after.layout.name))
                else stored.copy(sortKey = SortKey.valueOf(after.sort.key.name),
                    direction = StoredDirection.valueOf(after.sort.direction.name))
                settings.updateDisplay(display)
                val latest = checkNotNull(state.value)
                val ui = latest.library
                publish(latest.copy(settings = latest.settings.copy(display = display), library = ui.copy(
                    layout = if (before.layout != after.layout) after.layout else ui.layout,
                    sort = if (before.sort != after.sort) after.sort else ui.sort,
                    scrollReset = ui.scrollReset + (after.scrollReset - before.scrollReset),
                )))
            }
        } else if (before.manualOrder != after.manualOrder) {
            write { snapshot ->
                val moved = snapshot.library.reduce(action)
                if (moved.manualOrder != snapshot.library.manualOrder) {
                    repository.reorder(moved.manualOrder.map { UUID.fromString(it.value) })
                    refresh(undo = moved.undoOrder)
                }
            }
        } else publish(current.copy(library = after))
    }

    private suspend fun refresh(undo: List<BookId>? = null, offer: BookId? = null) {
        notices.emit(null) // Withdraw any visible notice before replacing its supporting facts.
        // A successful transaction must not look like a failed save if the subsequent read fails.
        try {
            val catalog = repository.load()
            val previous = checkNotNull(state.value).library
            val updated = withContext(Dispatchers.Default) {
                catalog.toScreen(previous.copy(undoOrder = undo, rangeOffer = offer), clock)
                    .copy(generation = checkNotNull(state.value).generation)
            }
            val latest = checkNotNull(state.value).library
            publish(if (latest === previous) updated else updated.copy(library = updated.library.copy(
                filters = latest.filters, menu = latest.menu, scrollReset = latest.scrollReset,
            )))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.value = null
            failure.value = "Изменения сохранены, но не удалось перечитать библиотеку."
        }
    }

    fun save(form: LocalBookForm, repairs: PageRepairs? = null) {
        if (form.saving || form.saved) return
        form.saving = true
        write {
            try {
                val draft = form.draft
                val original = form.original?.source
                val initial = original?.cycle?.let { repairs?.get(PageReference.Initial(it.id))?.first }
                val input = draft.copy(initial = initial?.toString() ?: draft.initial).input(form.id)
                repository.save(input, original, draft.selectedCover?.bytes, repairs)
                form.saved = true
                refresh(offer = form.id.takeIf { form.original == null && input.initial > 0 })
            } finally {
                form.saving = false
            }
        }
    }

    override fun onCleared() {
        cleared = true
        if (!committing) db.close()
    }
}
