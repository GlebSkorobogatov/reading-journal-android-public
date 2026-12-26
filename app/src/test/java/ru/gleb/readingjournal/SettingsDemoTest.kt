package ru.gleb.readingjournal

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gleb.readingjournal.app.FixtureShellViewModel
import ru.gleb.readingjournal.demo.DemoScenario
import ru.gleb.readingjournal.demo.DemoZone
import ru.gleb.readingjournal.demo.MarkdownDemoAction
import ru.gleb.readingjournal.demo.MarkdownDemoStep
import ru.gleb.readingjournal.demo.demoJournalZone

class SettingsDemoTest {
    @Test fun datedExamplesAreLockedAndApproximateHistoricalDatesAreNot() {
        val lockedScenarios = setOf(DemoScenario.MULTIPLE, DemoScenario.MANY, DemoScenario.LONG_TEXT)
        for (scenario in DemoScenario.entries) {
            val zone = demoJournalZone(scenario, DemoZone.YEKATERINBURG)
            assertEquals(scenario in lockedScenarios, zone.locked)
            assertEquals(
                if (scenario in lockedScenarios) "Europe/Moscow" else "Asia/Yekaterinburg",
                zone.zone.zoneId.id,
            )
        }
    }

    @Test fun lockedFixtureRejectsEditsAndSwitchingFixturesPreservesThePreliminaryExample() {
        val model = FixtureShellViewModel(SavedStateHandle())
        assertTrue(demoJournalZone(DemoScenario.MULTIPLE, model.demoZone.value).locked)
        model.selectDemoZone(DemoScenario.HISTORICAL, DemoZone.YEKATERINBURG)
        model.selectDemoZone(DemoScenario.MULTIPLE, DemoZone.VLADIVOSTOK)
        assertEquals(DemoZone.YEKATERINBURG, model.demoZone.value)
        val historical = demoJournalZone(DemoScenario.HISTORICAL, model.demoZone.value)
        assertFalse(historical.locked)
        assertEquals("Asia/Yekaterinburg", historical.zone.zoneId.id)
        assertEquals(DemoZone.MOSCOW, FixtureShellViewModel(SavedStateHandle()).demoZone.value)
    }

    @Test fun importSuccessRequiresACompatibleExampleAndConfirmation() {
        val import = MarkdownDemoStep.IDLE.next(MarkdownDemoAction.OPEN_IMPORT)
        assertEquals(MarkdownDemoStep.IMPORT, import.next(MarkdownDemoAction.CONFIRM))
        val warning = import.next(MarkdownDemoAction.COMPATIBLE_EXAMPLE)
        assertEquals(MarkdownDemoStep.CONFIRM_IMPORT, warning)
        assertEquals(MarkdownDemoStep.IMPORT_SUCCESS, warning.next(MarkdownDemoAction.CONFIRM))
        assertEquals(MarkdownDemoStep.IMPORT_CANCELLED, warning.next(MarkdownDemoAction.DISMISS))
        val invalid = import.next(MarkdownDemoAction.ERROR_EXAMPLE)
        assertEquals(MarkdownDemoStep.IMPORT_ERROR, invalid)
        assertEquals(invalid, invalid.next(MarkdownDemoAction.CONFIRM))
        assertEquals(MarkdownDemoStep.IDLE, invalid.next(MarkdownDemoAction.DISMISS))
    }

    @Test fun manualExportAndEarlyImportCanBeCancelledAndExportCanBeRetried() {
        val export = MarkdownDemoStep.IDLE.next(MarkdownDemoAction.OPEN_EXPORT)
        assertEquals(MarkdownDemoStep.EXPORT_CANCELLED, export.next(MarkdownDemoAction.DISMISS))
        val failedExport = export.next(MarkdownDemoAction.ERROR_EXAMPLE)
        assertEquals(MarkdownDemoStep.EXPORT_ERROR, failedExport)
        assertEquals(MarkdownDemoStep.EXPORT_SUCCESS, failedExport.next(MarkdownDemoAction.DISMISS)
            .next(MarkdownDemoAction.OPEN_EXPORT).next(MarkdownDemoAction.CONFIRM))
        val import = MarkdownDemoStep.IDLE.next(MarkdownDemoAction.OPEN_IMPORT)
        assertEquals(MarkdownDemoStep.IMPORT_CANCELLED, import.next(MarkdownDemoAction.DISMISS))
    }
}
