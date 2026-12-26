package ru.gleb.readingjournal.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import ru.gleb.readingjournal.app.ThemeMode
import ru.gleb.readingjournal.demo.DemoJournalZone
import ru.gleb.readingjournal.demo.DemoZone
import ru.gleb.readingjournal.ui.designsystem.JournalChrome
import ru.gleb.readingjournal.ui.designsystem.JournalTheme

@Preview(name = "Настройки · закреплённый пояс", widthDp = 412, heightDp = 900)
@Composable
private fun LockedSettingsPreview() {
    SettingsPreview(ThemeMode.LIGHT, DemoJournalZone(DemoZone.MOSCOW, locked = true))
}

@Preview(name = "Настройки · крупный текст", widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun EditableSettingsPreview() {
    SettingsPreview(ThemeMode.DARK, DemoJournalZone(DemoZone.YEKATERINBURG, locked = false))
}

@Composable
private fun SettingsPreview(theme: ThemeMode, zone: DemoJournalZone) {
    JournalTheme(theme) {
        JournalChrome("Настройки", "Назад", {}) {
            SettingsPage(theme, {}, zone, {}, {})
        }
    }
}
