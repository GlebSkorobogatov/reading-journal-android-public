package ru.gleb.readingjournal.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.ui.designsystem.JournalButton
import ru.gleb.readingjournal.ui.designsystem.JournalCard
import ru.gleb.readingjournal.ui.designsystem.JournalChip
import ru.gleb.readingjournal.ui.designsystem.JournalShape
import ru.gleb.readingjournal.ui.designsystem.JournalType
import ru.gleb.readingjournal.ui.designsystem.LocalChromeObstruction
import ru.gleb.readingjournal.ui.designsystem.LocalJournalColors
import ru.gleb.readingjournal.ui.designsystem.Space
import ru.gleb.readingjournal.ui.designsystem.chromeScroll

@Composable
internal fun SettingsContent(
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    description: String,
    onManageTags: () -> Unit,
    zone: @Composable () -> Unit,
    actions: @Composable ColumnScope.() -> Unit,
) {
    val chrome = LocalChromeObstruction.current
    Column(
        Modifier.chromeScroll().fillMaxSize().testTag("settings-content").verticalScroll(rememberScrollState())
            .padding(start = Space.lg, end = Space.lg, top = chrome.top + Space.lg, bottom = chrome.bottom + Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        JournalCard(Modifier.fillMaxWidth()) {
            SettingsHeading("Тема")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                ThemeMode.entries.forEach { mode ->
                    JournalChip(mode.label, theme == mode, { onTheme(mode) }, Modifier.fillMaxWidth(),
                        role = Role.RadioButton)
                }
            }
            Text(description, style = JournalType.secondary)
        }
        zone()
        JournalButton("Управление тегами", onManageTags, Modifier.fillMaxWidth())
        actions()
    }
}

@Composable
internal fun SettingsHeading(title: String) {
    Text(title, Modifier.semantics { heading() }, style = JournalType.section)
}

@Composable
internal fun SettingsDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = JournalShape.largeCard, color = LocalJournalColors.current.surface) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                SettingsHeading(title)
                content()
            }
        }
    }
}
