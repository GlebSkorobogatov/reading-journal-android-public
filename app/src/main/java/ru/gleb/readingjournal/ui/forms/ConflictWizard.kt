package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun ConflictWizard(
    plan: ConflictPlan,
    answers: Map<String, ConflictAnswer>,
    onChange: (Map<String, ConflictAnswer>) -> Unit,
    onReview: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = LocalJournalColors.current
    FormPage("Разрешение конфликтов", onBack, Modifier.testTag("conflicts")) {
        ProposedChange(plan)
        if (plan.inconsistentDates.isNotEmpty()) {
            Text("За пределами новых дат цикла остались записи чтения. Исправьте даты в форме книги.",
                style = JournalType.body, color = colors.error)
            plan.inconsistentDates.forEach { Text(it, style = JournalType.secondary) }
            JournalButton("Вернуться к редактированию", onBack, Modifier.fillMaxWidth())
        }
        if (plan.items.isNotEmpty()) {
            Text(plan.reason, style = JournalType.body)
            for (item in plan.items) {
                HorizontalDivider(thickness = Metric.border, color = colors.outline)
                CorrectionEditor(item, answers[item.id], plan.error(item, answers), plan.pages) { answer ->
                    onChange(answers + (item.id to answer))
                }
            }
            val count = plan.items.count { plan.error(it, answers) == null }
            Text("Исправлено $count из ${plan.items.size}",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = JournalType.card)
        } else if (plan.inconsistentDates.isEmpty()) {
            Text("Проверьте изменения для цикла с записями чтения. Даты и диапазоны самих записей сохранятся.",
                style = JournalType.body)
        }
        JournalButton("Проверить изменения", onReview, Modifier.fillMaxWidth().testTag("conflict-review"),
            enabled = plan.valid(answers))
        if (plan.inconsistentDates.isEmpty()) {
            JournalButton("Вернуться к редактированию", onBack, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
}

@Composable
private fun ProposedChange(plan: ConflictPlan) {
    Text("Демонстрация · ${plan.bookTitle}", style = JournalType.secondary,
        color = LocalJournalColors.current.textSecondary)
    Text("Объём · ${plan.oldPages ?: "неизвестен"} → ${plan.pages} стр.", style = JournalType.section)
    plan.changes.forEach { Text(it, style = JournalType.body) }
}

@Composable
private fun CorrectionEditor(
    item: PageConflict,
    answer: ConflictAnswer?,
    error: String?,
    pages: Int,
    onChange: (ConflictAnswer) -> Unit,
) {
    val colors = LocalJournalColors.current
    val isRange = item.kind == ConflictKind.RANGE
    val isRemoved = answer?.removePage == true
    val id = item.id
    Column(Modifier.fillMaxWidth().semantics { isTraversalGroup = true },
        verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(item.label, Modifier.semantics { heading() }, style = JournalType.card)
        Text("Было · ${item.old.label}" + if (isRemoved) " → без номера страницы" else "",
            style = JournalType.body, color = if (isRemoved) colors.success else colors.textSecondary)
        if (answer != null && !isRemoved) {
            val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
            val label = when (item.kind) {
                ConflictKind.INITIAL -> "Новая опора"
                ConflictKind.REACHED -> "Новый рубеж"
                ConflictKind.RANGE -> "Первая страница"
                ConflictKind.REFERENCE -> "Номер страницы"
            }
            val firstValid = isRange && answer.value.pageWithin(1, pages) != null
            JournalField(answer.value, { onChange(answer.copy(value = it)) }, label,
                Modifier.testTag("conflict-value-$id"), singleLine = true, keyboardOptions = keyboard,
                errorMessage = error.takeIf { answer.value.isNotEmpty() && !firstValid })
            if (isRange) {
                JournalField(answer.end, { onChange(answer.copy(end = it)) }, "Последняя страница",
                    Modifier.testTag("conflict-end-$id"), singleLine = true, keyboardOptions = keyboard,
                    errorMessage = error.takeIf { answer.end.isNotEmpty() && firstValid })
            }
            if (error == null) {
                Text("Исправлено", style = JournalType.secondary, color = colors.success)
            }
        }
        if (answer != null && !isRemoved && item.kind != ConflictKind.REFERENCE) return@Column
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (answer == null || isRemoved) {
                JournalButton("Исправить", { onChange(ConflictAnswer()) },
                    Modifier.testTag("conflict-edit-$id").semantics {
                        contentDescription = "Исправить · ${item.label}"
                    }, kind = ButtonKind.SECONDARY)
            }
            if (item.kind == ConflictKind.REFERENCE && !isRemoved) {
                JournalButton("Убрать номер страницы", { onChange(ConflictAnswer(removePage = true)) },
                    Modifier.testTag("conflict-remove-$id").semantics {
                        contentDescription = "Убрать номер страницы · ${item.label}"
                    }, kind = ButtonKind.TEXT)
            }
        }
    }
}

@Composable
internal fun ConflictSummary(
    plan: ConflictPlan,
    answers: Map<String, ConflictAnswer>,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = LocalJournalColors.current
    FormPage("Итог изменений", onBack, Modifier.testTag("conflict-summary")) {
        ProposedChange(plan)
        if (plan.valid(answers)) {
            plan.items.forEach { item ->
                HorizontalDivider(thickness = Metric.border, color = colors.outline)
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(item.label, style = JournalType.card)
                    Text("${item.old.label} → ${answers.getValue(item.id).label}", style = JournalType.body)
                }
            }
            HorizontalDivider(thickness = Metric.border, color = colors.outline)
            Text("Последствия", Modifier.semantics { heading() }, style = JournalType.section)
            Text("Статус книги останется прежним. Вы примените черновик и исправления только в демонстрации.",
                style = JournalType.body)
            if (plan.changesCurrentHistory) {
                Text("После правки диапазонов текущего цикла число подтверждённых страниц и вклад записей " +
                    "будут недоступны до пересчёта.", style = JournalType.secondary)
            }
            Text("В функциональной версии объём и связанные исправления сохранятся одной атомарной операцией " +
                "с пересчётом прогресса, карты, статистики, XP и достижений.",
                style = JournalType.secondary, color = colors.textSecondary)
            JournalButton("Подтвердить изменения", onConfirm, Modifier.fillMaxWidth().testTag("conflict-confirm"))
        } else {
            Text("Проверьте незавершённые исправления.", style = JournalType.body, color = colors.error)
        }
        JournalButton("К исправлениям", onBack, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
    }
}
