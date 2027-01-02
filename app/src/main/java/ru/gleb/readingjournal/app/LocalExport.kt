package ru.gleb.readingjournal.app

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.gleb.readingjournal.data.backup.ExportResult
import ru.gleb.readingjournal.data.backup.SafDocument
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.settings.SettingsHeading

private object CreateMarkdown : ActivityResultContracts.CreateDocument("text/markdown") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
}

@Composable
internal fun ExportHost(controller: ExportController) {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val launcher = rememberLauncherForActivityResult(CreateMarkdown) { uri ->
        controller.selected(uri?.let { SafDocument(resolver, it) })
    }
    val state by controller.state.collectAsStateWithLifecycle()
    when (val current = state) {
        is ExportUi.Choose -> LaunchedEffect(current) { controller.launch(current) { launcher.launch(it) } }
        is ExportUi.Done -> {
            val (title, message) = when (current.result) {
                ExportResult.SAVED -> "Копия сохранена" to "Файл проверен на этом устройстве. На другом устройстве лимит размера может быть меньше. Обложки и ссылки на них в копию не входят."
                ExportResult.CANCELLED -> "Экспорт отменён" to "Данные дневника и прежние копии сохранены."
                ExportResult.TOO_LARGE -> "Копия не создана" to
                    "Данные превышают пределы восстановления на этом устройстве. Новый файл не записан."
                ExportResult.FAILED -> "Не удалось создать копию" to "Проверьте свободное место и доступ к файлам. Повторите экспорт."
                ExportResult.UNCONFIRMED -> "Копия не подтверждена" to
                    "В выбранном месте мог остаться неполный файл. Выберите новый документ и повторите экспорт."
            }
            JournalDialog(title, message, controller::dismiss)
        }
        else -> Unit
    }
}

@Composable
internal fun ExportCard(controller: ExportController, restore: RestoreController) {
    val exporting by controller.state.collectAsStateWithLifecycle()
    val importing by restore.state.collectAsStateWithLifecycle()
    JournalCard(Modifier.fillMaxWidth()) {
        SettingsHeading("Резервная копия Markdown")
        ExportAction(controller, "Экспортировать Markdown", importing == RestoreUi.IDLE)
        JournalButton("Импортировать Markdown", restore::start, Modifier.fillMaxWidth(),
            enabled = exporting == ExportUi.Idle && importing == RestoreUi.IDLE, kind = ButtonKind.SECONDARY)
    }
}

@Composable
internal fun ExportAction(controller: ExportController, label: String, enabled: Boolean = true) {
    val state by controller.state.collectAsStateWithLifecycle()
    Text("Копия всей библиотеки без обложек и ссылок на них. Любой, у кого есть файл, сможет прочитать его содержимое.",
        style = JournalType.secondary)
    JournalButton(if (state == ExportUi.Idle) label else "Экспорт Markdown", controller::start,
        Modifier.fillMaxWidth(), enabled = enabled && state == ExportUi.Idle, kind = ButtonKind.SECONDARY)
    Text("Восстановление заменяет всю библиотеку. Вместо обложек появятся заглушки.",
        style = JournalType.secondary)
}
