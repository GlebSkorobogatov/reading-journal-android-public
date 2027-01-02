package ru.gleb.readingjournal.ui.achievements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import ru.gleb.readingjournal.ui.designsystem.*
import ru.gleb.readingjournal.ui.forms.dateLabel
import ru.gleb.readingjournal.ui.overview.Period
import ru.gleb.readingjournal.ui.overview.formatCount

private enum class Panel { RANKS, SOURCES, HISTORY, DETAILS, EDITOR }

@Composable
internal fun AchievementsPage(state: AchievementsUi, onChange: suspend (PersonalAction) -> Boolean) {
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val chrome = LocalChromeObstruction.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val close = { if (!saving) panel = null }
    val submit: (PersonalAction) -> Unit = { action ->
        if (!saving) {
            saving = true
            scope.launch {
                try {
                    if (onChange(action)) panel = null
                } finally {
                    saving = false
                }
            }
        }
    }
    Column(Modifier.chromeScroll().fillMaxSize().testTag("page-Achievements")
        .verticalScroll(rememberScrollState())
        .padding(start = Space.lg, end = Space.lg, top = chrome.top + Space.lg, bottom = chrome.bottom + Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md)) {
        LevelCard(state) { panel = it }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Heading("Коллекция")
            JournalButton("Создать своё", { selected = null; panel = Panel.EDITOR },
                Modifier.testTag("personal-create"), kind = ButtonKind.SECONDARY)
        }
        state.cards.forEach { card ->
            key(card.key) {
                val label = if (card is TrackCard) "Показать ступени" else "Открыть личное достижение"
                JournalCard(Modifier.fillMaxWidth().testTag("achievement-${card.key}").clip(JournalShape.card)
                    .clickable(onClickLabel = label, role = Role.Button) {
                        selected = card.key
                        panel = Panel.DETAILS
                    }) {
                    when (card) {
                        is TrackCard -> {
                            CardTitle(card.title, card.track.symbol)
                            TrackProgress(card)
                        }
                        is PersonalCard -> PersonalSummary(card)
                    }
                }
            }
        }
        state.notice?.let { Hint(it) }
    }

    val card = state.cards.find { it.key == selected }
    key(panel, (card as? PersonalCard)?.revision) {
        when (panel) {
            Panel.RANKS -> RankSheet(state, close)
            Panel.SOURCES -> SourcesSheet(state, close)
            Panel.HISTORY -> HistorySheet(state.history, close, submit)
            Panel.DETAILS -> when (card) {
                is TrackCard -> StageSheet(card, close)
                is PersonalCard -> PersonalSheet(card, close, { panel = Panel.EDITOR }, submit)
                null -> Unit
            }
            Panel.EDITOR -> if (selected == null || card is PersonalCard) {
                PersonalEditor(card as? PersonalCard, close, submit)
            }
            null -> Unit
        }
    }
}

@Composable
internal fun Heading(label: String) {
    Text(label, Modifier.semantics { heading() }, style = JournalType.section)
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = JournalType.secondary, color = LocalJournalColors.current.textSecondary)
}

@Composable
internal fun CardTitle(title: String, symbol: Symbol?, accent: Accent = Accent.DEFAULT) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (symbol != null) Outline(symbol, accent.tint())
        Text(title, Modifier.weight(1f), style = JournalType.card)
        LineIcon("Вперёд")
    }
}

@Composable
private fun LevelCard(state: AchievementsUi, open: (Panel) -> Unit) {
    val xp = state.xp
    JournalCard(Modifier.fillMaxWidth().testTag("achievement-level"), large = true) {
        Box(Modifier.fillMaxWidth().heightIn(min = Metric.touch).testTag("achievement-ranks")
            .clickable(role = Role.Button, onClickLabel = "Все звания") { open(Panel.RANKS) },
            contentAlignment = Alignment.CenterStart) {
            CardTitle("Уровень ${xp.level} · ${xp.title}", state.currentRank.rank.symbol)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text("${formatCount(xp.total)} XP", Modifier.testTag("achievement-total"), style = JournalType.number)
            state.caption?.let {
                Text(it, style = JournalType.caption, color = LocalJournalColors.current.textSecondary)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            val label = "До уровня ${xp.level + 1} · ${formatCount(xp.inLevel)} / ${formatCount(xp.nextCost)} XP"
            Hint(label)
            JournalProgressTrack(xp.inLevel.toFloat() / xp.nextCost, label,
                Modifier.semantics { contentDescription = "Прогресс до уровня ${xp.level + 1}" })
        }
        HorizontalDivider(color = LocalJournalColors.current.outline)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            JournalButton("Источники XP", { open(Panel.SOURCES) }, Modifier.testTag("achievement-sources"),
                kind = ButtonKind.TEXT)
            JournalButton("История наград", { open(Panel.HISTORY) }, Modifier.testTag("achievement-history"),
                kind = ButtonKind.TEXT)
        }
    }
}

@Composable
private fun TrackProgress(card: TrackCard) {
    val target = card.target
    val progress = when {
        target == null || card.progress == null -> "— · прогресс неизвестен"
        card.complete -> "${formatCount(card.progress)} ${card.track.unit(card.progress)}"
        else -> "${formatCount(card.progress)} / ${formatCount(target.threshold)} ${card.track.unit(target.threshold.toLong())}"
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (card.progress != null) {
            val current = card.current?.tier?.let { "$it · +${it.bonus} XP" } ?: "Ступеней пока нет"
            val next = card.next?.tier?.let { "Далее $it · +${it.bonus} XP" } ?: "Все ступени получены"
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md, Alignment.Start)) {
                Text(current, style = JournalType.secondary, color = LocalJournalColors.current.textPrimary)
                Text(next, style = JournalType.secondary, color = LocalJournalColors.current.accent)
            }
        }
        Hint(progress)
        JournalProgressTrack(card.fraction, card.title,
            Modifier.testTag("progress-${card.key}"))
    }
}

@Composable
private fun StageSheet(card: TrackCard, close: () -> Unit) {
    JournalSheet(close, fullyExpanded = true) {
        Heading(card.title)
        Hint(card.track.description)
        TrackProgress(card)
        card.stages.forEach { stage ->
            HorizontalDivider(color = LocalJournalColors.current.outline)
            Column(Modifier.fillMaxWidth().testTag("stage-${card.key}-${stage.tier}").semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                val condition = "${formatCount(stage.threshold)} ${card.track.unit(stage.threshold.toLong())}"
                Text("${stage.tier} · $condition · +${stage.tier.bonus} XP", style = JournalType.card)
                val label = stage.status.label + (stage.date?.let { " · ${it.dateLabel()}" } ?: "")
                Text(label, style = JournalType.secondary, color = if (stage.status == AwardStatus.EARNED)
                    LocalJournalColors.current.success else LocalJournalColors.current.textSecondary)
            }
        }
    }
}

@Composable
private fun RankSheet(state: AchievementsUi, close: () -> Unit) {
    JournalSheet(close, fullyExpanded = true) {
        Heading("Путь исследователя знаний")
        Hint("Звания не дают XP. После 30-го уровня степень Мудреца растёт каждые 10 уровней.")
        state.ranks.forEach { rank ->
            Row(Modifier.fillMaxWidth().testTag("rank-${rank.level}").semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Outline(rank.rank.symbol)
                Column(Modifier.weight(1f)) {
                    Text(rank.title, style = JournalType.card)
                    Hint("Уровень ${rank.level} · ${formatCount(rank.threshold)} XP")
                    if (rank == state.currentRank) Text("Ваше звание", style = JournalType.button,
                        color = LocalJournalColors.current.accent)
                }
            }
        }
    }
}

@Composable
private fun SourcesSheet(state: AchievementsUi, close: () -> Unit) {
    JournalSheet(close, fullyExpanded = true) {
        Heading("Источники XP")
        Hint("1 XP за новую страницу, 100 XP за подтверждение завершения. Прочтения до дневника не дают XP.")
        state.sources.forEach { row ->
            HorizontalDivider(color = LocalJournalColors.current.outline)
            Column(Modifier.testTag("source-${row.source}").semantics(mergeDescendants = true) {}) {
                Text(row.source.label, style = JournalType.card)
                Hint("Всё время · ${formatCount(row.total)} XP")
                if (state.period != Period.ALL) Hint("${state.period.label} · ${formatCount(row.selected)} XP")
            }
        }
        Text("Всего · ${formatCount(state.xp.total)} XP", style = JournalType.card)
    }
}

@Composable
private fun HistorySheet(history: List<RewardUi>, close: () -> Unit, submit: (PersonalAction) -> Unit) {
    var revoke by rememberSaveable { mutableStateOf<String?>(null) }
    JournalSheet(close, fullyExpanded = true) {
        Heading("История наград")
        if (history.isEmpty()) Hint("Наград пока нет")
        history.forEach { row ->
            HorizontalDivider(color = LocalJournalColors.current.outline)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(row.title, style = JournalType.card)
                Hint("${row.date.dateLabel()} · +${row.amount} XP")
            }
            row.deletedKey?.let { id ->
                JournalButton("Отменить ошибочную награду №${id.removePrefix("mine-")}", { revoke = id },
                    Modifier.testTag("revoke-$id"), kind = ButtonKind.DANGER)
            }
        }
        history.firstOrNull { it.deletedKey != null && it.deletedKey == revoke }?.let { row ->
            val id = checkNotNull(row.deletedKey)
            val label = "Награда №${id.removePrefix("mine-")} от ${row.date.dateLabel()}"
            RevokeConfirmation(label, row.amount, { revoke = null }) { submit(PersonalAction.Revoke(id, row.grantId)) }
        }
    }
}
