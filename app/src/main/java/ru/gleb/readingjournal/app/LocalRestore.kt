package ru.gleb.readingjournal.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.gleb.readingjournal.data.backup.openMarkdown
import ru.gleb.readingjournal.ui.designsystem.JournalButton
import ru.gleb.readingjournal.ui.designsystem.JournalDialog
import ru.gleb.readingjournal.ui.settings.SettingsDialog

private object OpenMarkdown : ActivityResultContract<Array<String>, Uri?>() {
    private val single = ActivityResultContracts.OpenDocument()
    override fun createIntent(context: Context, input: Array<String>): Intent =
        single.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        val uri = single.parseResult(resultCode, intent) ?: return null
        val clip = intent?.clipData ?: return uri
        return uri.takeIf { clip.itemCount == 1 && clip.getItemAt(0).uri == uri }
    }
}

@Composable
internal fun RestoreHost(controller: RestoreController) {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val picker = rememberLauncherForActivityResult(OpenMarkdown) { uri ->
        controller.selected(uri?.let { { resolver.openMarkdown(it) } })
    }
    val state by controller.state.collectAsStateWithLifecycle()
    when (state) {
        RestoreUi.CHOOSE -> LaunchedEffect(controller) {
            controller.launchPicker {
                picker.launch(arrayOf("text/markdown", "text/x-markdown", "text/plain", "application/octet-stream"))
            }
        }
        RestoreUi.CHECKING -> SettingsDialog("Проверяем копию", controller::cancel) {
            JournalButton("Отмена", controller::cancel, Modifier.fillMaxWidth())
        }
        RestoreUi.CONFIRM -> JournalDialog("Подтвердить полную замену?",
            "Копия заменит всю библиотеку, включая записи, награды, настройки, часовой пояс и его блокировку. " +
                "Старые обложки будут удалены. В копии обложек нет, вместо них появятся заглушки. " +
                "Отменить замену после подтверждения нельзя.",
            controller::cancel, "Заменить всю библиотеку", controller::confirm, "Отмена")
        RestoreUi.APPLYING -> SettingsDialog("Восстанавливаем библиотеку", {}) {
            Text("Дождитесь завершения замены.")
        }
        else -> state.message()?.let { (title, text) -> JournalDialog(title, text, controller::dismiss) }
    }
}

internal fun RestoreUi.message(): Pair<String, String>? = when (this) {
    RestoreUi.CANCELLED -> "Импорт отменён" to "Данные дневника и копии сохранены."
    RestoreUi.UNSUPPORTED -> "Версия копии не поддерживается" to "Выберите совместимую копию Markdown. Данные не изменены."
    RestoreUi.TOO_LARGE -> "Копия слишком велика" to "Не удалось безопасно обработать файл. Данные не изменены."
    RestoreUi.INVALID -> "Не удалось проверить копию" to
        "Выберите доступный файл .md, созданный дневником и сохранённый без изменений. Библиотека не заменена."
    RestoreUi.CHANGED -> "Библиотека изменилась" to "Замена отменена. Проверьте изменения и выберите копию заново."
    RestoreUi.FAILED -> "Не удалось восстановить библиотеку" to
        "Замена не выполнена. Проверьте доступное место и повторите попытку."
    RestoreUi.RESTORED -> "Библиотека восстановлена" to "Данные заменены. Вместо обложек показаны заглушки."
    RestoreUi.CLEANUP_PENDING -> "Библиотека восстановлена" to
        "Данные заменены. Некоторые старые обложки остались на устройстве. Дневник повторит очистку при открытии."
    else -> null
}
