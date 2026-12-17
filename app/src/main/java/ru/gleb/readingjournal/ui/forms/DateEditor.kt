package ru.gleb.readingjournal.ui.forms

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import ru.gleb.readingjournal.ui.designsystem.*

@Composable
internal fun DateEditor(
    label: String,
    value: HistoricalDate,
    onChange: (HistoricalDate) -> Unit,
    error: String?,
    prefix: String,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(label, Modifier.semantics { heading() }, style = JournalType.card)
        if (error != null) {
            Text(error, Modifier.semantics { this.error(error) },
                style = JournalType.secondary, color = LocalJournalColors.current.error)
        }
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            DatePrecision.entries.forEach { option ->
                JournalChip(option.label, option == value.precision, {
                    focus.clearFocus()
                    onChange(value.withPrecision(option))
                }, Modifier.testTag("$prefix-$option"), role = Role.RadioButton)
            }
        }
        if (value.precision == DatePrecision.DAY || value.precision == DatePrecision.MONTH) {
            val exact = value.precision == DatePrecision.DAY
            val caption = if (exact) value.label else value.monthLabel
            JournalButton(caption, {
                focus.clearFocus()
                choosing = true
            }, Modifier.fillMaxWidth().testTag(if (exact) "$prefix-day" else "$prefix-month")
                .semantics { contentDescription = "$label. $caption" }, kind = ButtonKind.SECONDARY)
        }
        if (value.precision == DatePrecision.MONTH || value.precision == DatePrecision.YEAR) {
            JournalField(value.year, { onChange(value.copy(year = it)) },
                if (prefix == "start") "Год начала" else "Год завершения",
                Modifier.testTag("$prefix-year"), keyboardOptions = yearKeyboard, singleLine = true)
        }
    }
    if (choosing) {
        JournalSheet(onDismiss = { choosing = false }) {
            Text(label, Modifier.semantics { heading() }, style = JournalType.section)
            if (value.precision == DatePrecision.DAY) {
                DayCalendar(value.day, prefix, today) { day ->
                    onChange(value.copy(day = day))
                    choosing = false
                }
            } else {
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Month.values().forEach { month ->
                        JournalChip(month.russianName(), month.value == value.month, {
                            onChange(value.copy(month = month.value))
                            choosing = false
                        }, Modifier.testTag("$prefix-month-${month.value}"), role = Role.RadioButton)
                    }
                }
            }
        }
    }
}

private val yearKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done)
private val weekdays = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

/** Browsing the calendar never writes a guessed day into the draft. */
@Composable
internal fun DayCalendar(
    selected: LocalDate?,
    prefix: String,
    today: LocalDate = LocalDate.now(),
    onPick: (LocalDate) -> Unit,
) {
    var year by rememberSaveable { mutableStateOf((selected ?: today).year.toString()) }
    var month by rememberSaveable { mutableIntStateOf((selected ?: today).monthValue) }
    JournalField(year, { year = it }, "Год", Modifier.testTag("$prefix-calendar-year"),
        keyboardOptions = yearKeyboard, singleLine = true)
    val number = year.trim().toIntOrNull()
    if (number == null || number !in 1..today.year) {
        Text("Для выбора дня введите год от 1 до ${today.year}", style = JournalType.secondary)
        return
    }
    val period = YearMonth.of(number, month)
    fun browse(target: YearMonth) {
        year = target.year.toString()
        month = target.monthValue
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        JournalIconButton("Предыдущий месяц", { browse(period.minusMonths(1)) },
            enabled = number > 1 || month > 1) { LineIcon("Предыдущий период") }
        Text("${period.month.russianName()} $number", Modifier.weight(1f)
            .semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center, style = JournalType.card)
        JournalIconButton("Следующий месяц", { browse(period.plusMonths(1)) },
            enabled = period < YearMonth.from(today)) { LineIcon("Следующий период") }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        // If seven touch targets cannot fit, repeat weekdays on the wrapping cells.
        if (maxWidth < Metric.touch * 7) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                for (day in 1..period.lengthOfMonth()) {
                    val date = period.atDay(day)
                    val text = "${weekdays[date.dayOfWeek.value - 1]} $day"
                    DayCell(text, date, selected, today, prefix, onPick)
                }
            }
        } else {
            val leading = period.atDay(1).dayOfWeek.value - 1
            Column {
                Row(Modifier.fillMaxWidth()) {
                    weekdays.forEach {
                        Text(it, Modifier.weight(1f).clearAndSetSemantics {}, textAlign = TextAlign.Center,
                            style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
                    }
                }
                for (first in 1 - leading..period.lengthOfMonth() step 7) {
                    Row(Modifier.fillMaxWidth()) {
                        for (day in first until first + 7) {
                            if (period.isValidDay(day)) {
                                DayCell(day.toString(), period.atDay(day), selected, today, prefix, onPick,
                                    Modifier.weight(1f))
                            } else Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    text: String,
    date: LocalDate,
    selected: LocalDate?,
    today: LocalDate,
    prefix: String,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJournalColors.current
    val current = date == selected
    val shape = JournalShape.capsule
    val label = date.dateLabel()
    val highlight = if (current) Modifier.background(colors.accentSoft).border(Metric.border, colors.accent, shape)
        else Modifier
    Box(modifier.sizeIn(minWidth = Metric.touch, minHeight = Metric.touch).clip(shape).then(highlight)
        .testTag("$prefix-day-${date.dayOfMonth}").semantics { contentDescription = label }
        .selectable(current, enabled = date <= today, role = Role.RadioButton, onClick = { onPick(date) }),
        contentAlignment = Alignment.Center) {
        Text(text, Modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center, style = JournalType.button,
            color = when {
                current -> colors.onAccentSoft
                date > today -> colors.disabledText
                else -> colors.textPrimary
            })
    }
}
