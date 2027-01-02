package ru.gleb.readingjournal.demo

import java.time.ZoneId

internal enum class DemoZone(val city: String, zoneId: String) {
    MOSCOW("Москва", "Europe/Moscow"),
    YEKATERINBURG("Екатеринбург", "Asia/Yekaterinburg"),
    VLADIVOSTOK("Владивосток", "Asia/Vladivostok");

    val zoneId: ZoneId = ZoneId.of(zoneId)
}

internal data class DemoJournalZone(val zone: DemoZone, val locked: Boolean) {
    fun select(candidate: DemoZone): DemoZone? = candidate.takeUnless { locked }
}

// These are supplied TZ-01 snapshots, independent of edits to other UI examples.
internal fun demoJournalZone(scenario: DemoScenario, preliminary: DemoZone): DemoJournalZone =
    when (scenario) {
        DemoScenario.MULTIPLE, DemoScenario.MANY, DemoScenario.LONG_TEXT ->
            DemoJournalZone(DemoZone.MOSCOW, locked = true)
        DemoScenario.EMPTY, DemoScenario.SINGLE, DemoScenario.HISTORICAL, DemoScenario.UNKNOWN_PROGRESS ->
            DemoJournalZone(preliminary, locked = false)
    }

internal enum class MarkdownDemoAction {
    OPEN_EXPORT, OPEN_IMPORT, COMPATIBLE_EXAMPLE, ERROR_EXAMPLE, CONFIRM, DISMISS,
}

internal enum class MarkdownDemoStep {
    IDLE, EXPORT, IMPORT, CONFIRM_IMPORT,
    EXPORT_SUCCESS, EXPORT_ERROR, EXPORT_CANCELLED,
    IMPORT_SUCCESS, IMPORT_ERROR, IMPORT_CANCELLED;

    fun next(action: MarkdownDemoAction): MarkdownDemoStep = when (this) {
        IDLE -> when (action) {
            MarkdownDemoAction.OPEN_EXPORT -> EXPORT
            MarkdownDemoAction.OPEN_IMPORT -> IMPORT
            else -> this
        }
        EXPORT -> when (action) {
            MarkdownDemoAction.CONFIRM -> EXPORT_SUCCESS
            MarkdownDemoAction.ERROR_EXAMPLE -> EXPORT_ERROR
            MarkdownDemoAction.DISMISS -> EXPORT_CANCELLED
            else -> this
        }
        IMPORT -> when (action) {
            MarkdownDemoAction.COMPATIBLE_EXAMPLE -> CONFIRM_IMPORT
            MarkdownDemoAction.ERROR_EXAMPLE -> IMPORT_ERROR
            MarkdownDemoAction.DISMISS -> IMPORT_CANCELLED
            else -> this
        }
        CONFIRM_IMPORT -> when (action) {
            MarkdownDemoAction.CONFIRM -> IMPORT_SUCCESS
            MarkdownDemoAction.DISMISS -> IMPORT_CANCELLED
            else -> this
        }
        else -> if (action == MarkdownDemoAction.DISMISS) IDLE else this
    }
}
