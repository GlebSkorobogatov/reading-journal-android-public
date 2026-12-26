package ru.gleb.readingjournal.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.navigation.*
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.*

internal const val AddBookPath = "AddBook"
internal const val EditBookPath = "EditBook"
@Composable
internal fun PreviouslyReadSheet(onRange: () -> Unit, onDismiss: () -> Unit, message: String) {
    JournalSheet(onDismiss, showClose = false) {
        Text("Указать уже прочитанные страницы?", Modifier.semantics { heading() }, style = JournalType.section)
        Text("$message. Для подтверждения страниц нужен достоверный точный день чтения. " +
            "Если вы его не помните, вернитесь к этому позже на карте страниц.")
        JournalButton("Указать страницы", onRange, Modifier.fillMaxWidth())
        JournalButton("Позже", onDismiss, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
    }
}
