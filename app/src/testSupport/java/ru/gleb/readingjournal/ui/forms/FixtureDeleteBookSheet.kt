package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import ru.gleb.readingjournal.ui.designsystem.*
internal fun DemoEdition.deletionSummary() = details.deletionSummary(readingCycles())

@Composable
internal fun DeleteBookSheet(book: DemoEdition, dismiss: () -> Unit, confirm: () -> Unit) {
    var backup by remember { mutableStateOf(false) }
    JournalSheet(dismiss, showClose = false, fullyExpanded = true) {
        Text("Удалить книгу из демоверсии?", Modifier.semantics { heading() }, style = JournalType.section)
        Text("«${book.details.title}» · ${book.details.author}", style = JournalType.card)
        Text("Вместе с книгой исчезнут связанные данные. Отменить удаление нельзя.")
        book.deletionSummary().forEach { Text(it) }
        Text("Теги сохранятся. Пересчёт статистики, XP, серии и достижений в демоверсии недоступен.")
        Text("Копия включает всю библиотеку без обложек. Восстановление заменяет всю библиотеку.")
        JournalButton("Создать резервную копию", { backup = true }, Modifier.fillMaxWidth(), kind = ButtonKind.SECONDARY)
        if (backup) Text("В демоверсии экспорт недоступен. Файл не создан.")
        JournalButton("Отмена", dismiss, Modifier.fillMaxWidth())
        JournalButton("Подтвердить удаление", confirm, Modifier.fillMaxWidth(), kind = ButtonKind.DANGER)
    }
}
