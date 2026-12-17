package ru.gleb.readingjournal.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoJournalZone
import ru.gleb.readingjournal.demo.DemoZone
import ru.gleb.readingjournal.ui.designsystem.ButtonKind
import ru.gleb.readingjournal.ui.designsystem.JournalButton
import ru.gleb.readingjournal.ui.designsystem.JournalCard
import ru.gleb.readingjournal.ui.designsystem.JournalChip
import ru.gleb.readingjournal.ui.designsystem.JournalType
import ru.gleb.readingjournal.ui.designsystem.Space
@Composable
internal fun SettingsPage(
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    zone: DemoJournalZone,
    onZone: (DemoZone) -> Unit,
    onManageTags: () -> Unit,
    debugActions: @Composable ColumnScope.() -> Unit = {},
) {
    SettingsContent(theme, onTheme, "Демоверсия. Книги и записи служат примерами. Изменения книг, записей и темы " +
        "действуют до завершения процесса.", onManageTags, zone = { JournalZoneCard(zone, onZone) }) {
        MarkdownDemoCard()
        debugActions()
    }
}

@Composable
private fun JournalZoneCard(zone: DemoJournalZone, onZone: (DemoZone) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    JournalCard(Modifier.fillMaxWidth()) {
        SettingsHeading("Часовой пояс дневника")
        Text("${zone.zone.city} · ${zone.zone.zoneId.id}", Modifier.testTag("journal-zone"), style = JournalType.card)
        Text(if (zone.locked) "Закреплён" else "Можно изменить", Modifier.testTag("journal-zone-state"),
            style = JournalType.body)
        val explanation = if (zone.locked) {
            "Первый факт с точной датой закрепляет пояс. Даже если удалить последний такой факт, пояс останется закреплённым."
        } else {
            "Пояс можно изменить до первой записи чтения, завершения с точной датой или личной награды."
        }
        Text(explanation, style = JournalType.secondary)
        Text("В демоверсии выбор пояса не меняет даты и периоды на других экранах.",
            style = JournalType.secondary)
        JournalButton("Изменить пояс", { choosing = true }, Modifier.fillMaxWidth(), enabled = !zone.locked,
            kind = ButtonKind.SECONDARY)
    }
    if (choosing && !zone.locked) {
        SettingsDialog("Пояс дневника", { choosing = false }) {
            Text("Выберите пояс для демопримера. Настройки телефона останутся прежними.")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                DemoZone.entries.forEach { candidate ->
                    JournalChip("${candidate.city} · ${candidate.zoneId.id}", zone.zone == candidate, {
                        onZone(candidate)
                        choosing = false
                    }, Modifier.fillMaxWidth(), role = Role.RadioButton)
                }
            }
            JournalButton("Отмена", { choosing = false }, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
}
