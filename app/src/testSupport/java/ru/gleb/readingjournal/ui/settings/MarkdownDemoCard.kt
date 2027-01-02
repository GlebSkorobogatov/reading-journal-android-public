package ru.gleb.readingjournal.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ru.gleb.readingjournal.demo.MarkdownDemoAction
import ru.gleb.readingjournal.demo.MarkdownDemoStep
import ru.gleb.readingjournal.ui.designsystem.ButtonKind
import ru.gleb.readingjournal.ui.designsystem.JournalButton
import ru.gleb.readingjournal.ui.designsystem.JournalCard
import ru.gleb.readingjournal.ui.designsystem.JournalType

@Composable
internal fun MarkdownDemoCard() {
    var step by rememberSaveable { mutableStateOf(MarkdownDemoStep.IDLE) }
    fun dispatch(action: MarkdownDemoAction) { step = step.next(action) }

    JournalCard(Modifier.fillMaxWidth()) {
        SettingsHeading("Резервная копия Markdown")
        Text("Демонстрация. Приложение не открывает и не сохраняет файлы при этих действиях.",
            style = JournalType.secondary)
        Text("Копия содержит данные дневника без обложек. Любой, у кого есть файл, сможет прочитать его содержимое.",
            style = JournalType.secondary)
        JournalButton("Экспортировать Markdown", { dispatch(MarkdownDemoAction.OPEN_EXPORT) },
            Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY)
        Text("При восстановлении данные дневника полностью заменяются. Вместо обложек появятся заглушки.",
            style = JournalType.secondary)
        JournalButton("Импортировать Markdown", { dispatch(MarkdownDemoAction.OPEN_IMPORT) },
            Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY)
    }
    if (step != MarkdownDemoStep.IDLE) {
        key(step) { MarkdownDemoDialog(step, ::dispatch) }
    }
}

@Composable
private fun MarkdownDemoDialog(step: MarkdownDemoStep, onAction: (MarkdownDemoAction) -> Unit) {
    val dismiss = { onAction(MarkdownDemoAction.DISMISS) }
    when (step) {
        MarkdownDemoStep.EXPORT -> SettingsDialog("Экспорт Markdown · демо", dismiss) {
            Text("Выберите результат для демонстрации ручного экспорта без обложек. Файл не создаётся.")
            JournalButton("Показать успех", { onAction(MarkdownDemoAction.CONFIRM) }, Modifier.fillMaxWidth())
            JournalButton("Показать ошибку экспорта", { onAction(MarkdownDemoAction.ERROR_EXAMPLE) },
                Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY)
            JournalButton("Отмена", dismiss, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
        MarkdownDemoStep.IMPORT -> SettingsDialog("Импорт Markdown · демо", dismiss) {
            Text("Выберите пример результата проверки копии. Приложение не открывает файлы.")
            JournalButton("Продолжить с совместимым примером", { onAction(MarkdownDemoAction.COMPATIBLE_EXAMPLE) },
                Modifier.fillMaxWidth())
            JournalButton("Показать ошибку проверки", { onAction(MarkdownDemoAction.ERROR_EXAMPLE) },
                Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY)
            JournalButton("Отмена", dismiss, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
        MarkdownDemoStep.CONFIRM_IMPORT -> SettingsDialog("Подтвердить полную замену?", dismiss) {
            Text(
                "При восстановлении из копии будут полностью заменены текущие данные дневника, включая настройки, " +
                    "часовой пояс и состояние его блокировки. Копия не содержит обложек. После восстановления появятся заглушки."
            )
            Text("В демонстрации файлы не читаются и данные не меняются.")
            JournalButton("Отмена", dismiss, Modifier.fillMaxWidth())
            JournalButton("Подтвердить в демо", { onAction(MarkdownDemoAction.CONFIRM) },
                Modifier.fillMaxWidth(), kind = ButtonKind.DANGER)
        }
        MarkdownDemoStep.IDLE -> Unit
        else -> {
            val (title, message) = step.resultCopy()
            SettingsDialog(title, dismiss) {
                Text(message)
                JournalButton("Закрыть", dismiss, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
            }
        }
    }
}

private fun MarkdownDemoStep.resultCopy(): Pair<String, String> = when (this) {
    MarkdownDemoStep.EXPORT_SUCCESS -> "Пример успешного экспорта" to "Файл не создан."
    MarkdownDemoStep.EXPORT_ERROR -> "Пример ошибки экспорта" to
        "В этом сценарии сохранить Markdown не удалось. Файл не создан."
    MarkdownDemoStep.EXPORT_CANCELLED -> "Экспорт отменён в демо" to "Файл не создан."
    MarkdownDemoStep.IMPORT_SUCCESS -> "Пример успешного восстановления" to
        "Файл не прочитан. Данные и настройки дневника не изменились."
    MarkdownDemoStep.IMPORT_ERROR -> "Пример ошибки проверки" to
        "В этом сценарии копия повреждена или её формат не поддерживается. Файл не прочитан. Данные не изменились."
    MarkdownDemoStep.IMPORT_CANCELLED -> "Импорт отменён в демо" to
        "Файл не прочитан. Данные и настройки дневника не изменились."
    else -> error("No result for ${name}")
}
