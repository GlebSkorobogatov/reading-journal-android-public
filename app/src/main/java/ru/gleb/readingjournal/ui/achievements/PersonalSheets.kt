package ru.gleb.readingjournal.ui.achievements

import java.util.UUID
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.dateLabel

@Composable
internal fun PersonalSummary(card: PersonalCard) {
    CardTitle(card.title, card.draft.icon.symbol, card.draft.accent)
    Text("Моё · ${card.draft.nominal} XP", style = JournalType.button, color = card.draft.accent.tint())
    Receipt(card.award)
}

@Composable
private fun Receipt(award: PersonalAward?) {
    Hint(if (award == null) "Не получено" else "Получено · ${award.date.dateLabel()} · +${award.actualXp} XP")
}

private enum class Confirm { RECEIVE, DELETE, REVOKE }

@Composable
internal fun PersonalSheet(
    card: PersonalCard, close: () -> Unit, edit: () -> Unit, submit: (PersonalAction) -> Unit,
) {
    var confirm by rememberSaveable { mutableStateOf<Confirm?>(null) }
    val cancel = { confirm = null }
    JournalSheet(close, fullyExpanded = true) {
        Heading(card.title)
        Text(card.draft.condition, style = JournalType.body)
        Text("Моё · Награда ${card.draft.nominal} XP", style = JournalType.card)
        Receipt(card.award)
        if (!card.complete) {
            Hint("Условие проверяете вы. Получить награду можно один раз.")
            JournalButton("Получить", { confirm = Confirm.RECEIVE }, Modifier.fillMaxWidth().testTag("personal-receive"))
        } else {
            JournalButton("Отменить ошибочную награду", { confirm = Confirm.REVOKE },
                Modifier.fillMaxWidth().testTag("personal-revoke"), kind = ButtonKind.DANGER)
        }
        JournalButton("Изменить", edit, Modifier.fillMaxWidth().testTag("personal-edit"), kind = ButtonKind.SECONDARY)
        JournalButton("Удалить", { confirm = Confirm.DELETE },
            Modifier.fillMaxWidth().testTag("personal-delete"), kind = ButtonKind.DANGER)
        when (confirm) {
            Confirm.RECEIVE -> JournalDialog("Получить награду?",
                "Подтвердите выполнение условия «${card.draft.condition}». Добавится ${card.draft.nominal} XP.",
                cancel, "Подтвердить", { submit(PersonalAction.Receive(card.key, card.revision)) }, "Назад", ButtonKind.PRIMARY)
            Confirm.REVOKE -> card.award?.let { award ->
                RevokeConfirmation("«${card.title}» · ${award.date.dateLabel()}", award.actualXp, cancel) {
                    submit(PersonalAction.Revoke(card.key, award.grantId))
                }
            }
            Confirm.DELETE -> JournalDialog("Удалить достижение «${card.title}»?",
                "Карточка исчезнет. Уже полученные XP сохранятся в истории наград.",
                cancel, "Удалить карточку", { submit(PersonalAction.Delete(card.key, card.revision)) }, "Оставить")
            null -> Unit
        }
    }
}

@Composable
internal fun RevokeConfirmation(label: String, amount: Int, cancel: () -> Unit, confirm: () -> Unit) {
    JournalDialog("Отменить награду?", "$label\nИз общей суммы будет вычтено $amount XP.",
        cancel, "Отменить награду", confirm, "Оставить")
}

@Composable
internal fun PersonalEditor(card: PersonalCard?, close: () -> Unit, submit: (PersonalAction) -> Unit) {
    val initial = card?.draft ?: PersonalDraft()
    val commandId = rememberSaveable { UUID.randomUUID() }
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var condition by rememberSaveable { mutableStateOf(initial.condition) }
    var points by rememberSaveable { mutableStateOf(initial.points) }
    var icon by rememberSaveable { mutableStateOf(initial.icon) }
    var accent by rememberSaveable { mutableStateOf(initial.accent) }
    val draft = PersonalDraft(title, condition, points, icon, accent)

    JournalSheet(close, fullyExpanded = true) {
        Heading(if (card == null) "Своё достижение" else "Изменить достижение")
        Hint("Укажите название, условие и целое число от 0 до 600 XP.")
        JournalField(title, { title = it }, "Название", Modifier.testTag("personal-title"),
            errorMessage = if (title.isNotEmpty() && title.isBlank()) "Введите название" else null)
        JournalField(condition, { condition = it }, "Условие", Modifier.testTag("personal-condition"),
            errorMessage = if (condition.isNotEmpty() && condition.isBlank()) "Опишите условие" else null)
        JournalField(points, { points = it }, "Награда, XP", Modifier.testTag("personal-points"),
            errorMessage = if (points.isNotEmpty() && draft.nominal == null) "Целое число от 0 до 600" else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        card?.award?.let { Hint("Полученные ${it.actualXp} XP при изменении награды сохранятся.") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            icon.symbol?.let { Outline(it, accent.tint()) }
            Text("Значок · по желанию", style = JournalType.card, color = accent.tint())
        }
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PersonalIcon.entries.forEach {
                JournalChip(it.label, icon == it, { icon = it }, Modifier.testTag("icon-$it"), role = Role.RadioButton)
            }
        }
        Text("Цвет · по желанию", style = JournalType.card)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Accent.entries.forEach {
                JournalChip(it.label, accent == it, { accent = it }, Modifier.testTag("accent-$it"), role = Role.RadioButton)
            }
        }
        JournalButton("Сохранить", { submit(PersonalAction.Save(card?.key, draft, card?.revision, commandId)) },
            Modifier.fillMaxWidth().testTag("personal-save"), enabled = draft.valid)
    }
}
