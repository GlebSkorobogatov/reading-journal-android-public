package ru.gleb.readingjournal.app

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.DemoZone
import ru.gleb.readingjournal.demo.demoJournalZone

class FixtureShellViewModel(saved: SavedStateHandle) : ShellViewModel(saved) {
    private val mutableDemoZone = MutableStateFlow(DemoZone.MOSCOW)
    internal val demoZone = mutableDemoZone.asStateFlow()

    internal fun selectDemoZone(scenario: DemoScenario, zone: DemoZone) {
        val example = demoJournalZone(scenario, mutableDemoZone.value)
        example.select(zone)?.let { mutableDemoZone.value = it }
    }

}
