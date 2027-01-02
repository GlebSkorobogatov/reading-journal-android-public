package ru.gleb.readingjournal.demo

import ru.gleb.readingjournal.ui.achievements.AchievementsUi
import ru.gleb.readingjournal.ui.achievements.PersonalAction
import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.forms.readingEntries
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.*

@ConsistentCopyVisibility
data class ReadingDemoUi internal constructor(
    val scenario: DemoScenario,
    val reading: CurrentlyReadingUi,
    val statistics: StatisticsUi,
    val catalog: List<ReadingBook>,
    internal val achievements: AchievementsUi,
)

sealed interface DemoAction {
    data class SelectScenario(val scenario: DemoScenario) : DemoAction
    data class TogglePin(val book: BookId) : DemoAction
    data class MovePin(val book: BookId, val direction: Direction) : DemoAction
    data class StepPeriod(val direction: Direction) : DemoAction
}

internal data class ChangePersonal(val action: PersonalAction) : DemoAction

class ReadingDemoViewModel(private val saved: SavedStateHandle) : ViewModel() {
    private var scenario = DemoScenario.entries.find { it.name == saved.get<String>("scenario") }
        ?: DemoScenario.MULTIPLE
    private var fixture = ReadingDemoFixtures.create(scenario)
    private var examples = AchievementDemo(scenario, fixture)
    private var personal = examples.initial
    private var pins = saved.get<ArrayList<String>>("pins")?.map(::BookId) ?: fixture.pins
    private var period = Period.entries.find { it.name == saved.get<String>("period") } ?: Period.WEEK
    private var editions = emptyMap<BookId, DemoEdition>()
    private var deleted = emptySet<BookId>()
    private val mutableState = MutableStateFlow(project())
    val state = mutableState.asStateFlow()

    internal fun showEditions(changes: Map<BookId, DemoEdition>, removed: Set<BookId> = deleted) {
        deleted = removed
        pins = pins - deleted
        editions = changes
        mutableState.value = project()
    }

    fun onAction(action: DemoAction) {
        when (action) {
            is DemoAction.SelectScenario -> {
                if (scenario == action.scenario) return
                scenario = action.scenario
                fixture = ReadingDemoFixtures.create(scenario)
                examples = AchievementDemo(scenario, fixture)
                personal = examples.initial
                pins = fixture.pins - deleted
                saved["scenario"] = scenario.name
            }
            is DemoAction.TogglePin -> {
                if (mutableState.value.reading.books.none { it.id == action.book }) return
                pins = if (action.book in pins) pins - action.book else pins + action.book
            }
            is DemoAction.MovePin -> {
                val from = pins.indexOf(action.book)
                val to = from + action.direction.offset
                if (from < 0 || to !in pins.indices) return
                pins = pins.toMutableList().apply { add(to, removeAt(from)) }.toList()
            }
            is ChangePersonal -> personal = personal.apply(action.action)
            is DemoAction.StepPeriod -> period = period.step(action.direction) ?: return
        }
        saved["pins"] = ArrayList(pins.filterNot { editions[it]?.createdHere == true }.map { it.value })
        saved["period"] = period.name
        mutableState.value = project()
    }

    private fun project(): ReadingDemoUi {
        val archive = AnalyticsDemo.archive(scenario).values.map { it.readingEntry() }
        val catalog = editions.readingEntries(fixture.books + archive, includeInactive = true).filterNot { it.id in deleted }
        val achievements = examples.present(period, personal)
        return ReadingDemoUi(scenario, CurrentlyReadingUi(orderActiveBooks(catalog, pins), pins),
            StatisticsUi(achievements.xp, fixture.streak, period, fixture.snapshots.getValue(period)), catalog, achievements)
    }
}

internal fun orderActiveBooks(books: List<ReadingBook>, pins: List<BookId>): List<ReadingBook> {
    val active = books.filter { it.status == ReadingStatus.READING }
    val byId = active.associateBy { it.id }
    return pins.mapNotNull(byId::get) + active.filter { it.id !in pins }
        .sortedWith(compareByDescending<ReadingBook> { it.activityOrder }.thenBy { it.id.value })
}
