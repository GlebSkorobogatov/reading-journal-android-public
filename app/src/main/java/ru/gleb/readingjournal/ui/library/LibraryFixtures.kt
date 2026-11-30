package ru.gleb.readingjournal.ui.library

import java.time.LocalDate
import ru.gleb.readingjournal.R
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId

internal enum class LibraryScenario(val label: String, val count: Int) {
    EMPTY("Библиотека · пусто", 0), ONE("Библиотека · одна книга", 1),
    MANY("Библиотека · 24 книги", 24), LARGE("Библиотека · 96 книг", 96),
}

internal object LibraryFixtures {
    val tags = listOf(
        LibraryTag("nature", "Природа"), LibraryTag("science", "Наука"),
        LibraryTag("city", "Города"), LibraryTag("craft", "Ремесло"),
        LibraryTag("history", "История"), LibraryTag("travel", "Путешествия"),
        LibraryTag("fiction", "Вымысел"), LibraryTag("music", "Музыка"),
        LibraryTag("letters", "Письма"), LibraryTag("maps", "Карты"),
        LibraryTag("sea", "Море"), LibraryTag("night", "Ночь"),
    )

    private val titles = listOf(
        "Атлас тихих островов", "Сад за северным окном", "Голоса воды", "Мастерская ветра",
        "Свет на чердаке", "Словарь речных дорог и забытых троп далёкого северного берега",
        "Полуночный квартал", "Голоса воды", "Мелодии пустых станций", "Записки картографа",
        "Синяя мастерская", "Стекло и облака", "По ту сторону бухты", "Линии на песке",
        "Семь комнат для писем", "Снег над пристанью", "Нити созвездий", "Станция в тумане",
        "Равнина ветров", "Сон трамвая", "Архив фонарей", "Чертежи прилива",
        "Тетрадь береговых огней", "Облака над мостом",
    )
    private val authors = listOf(
        "Мира Севрина", "Лев Туманцев", "Ада Мостова", "Илья Вязов", "Марта Ветлина",
        "Александра Мирославовна Северолесская",
    )
    private val date = LocalDate.of(2026, 11, 20)

    fun books(scenario: LibraryScenario): List<LibraryBook> = List(scenario.count) { index ->
        val title = titles[index % titles.size]
        val pages = if (index == 0) 500 else 240 + index * 3
        val reached = when (index % 6) {
            0 -> if (index == 0) 180 else pages / 3
            1, 4 -> 0
            2 -> pages
            else -> pages / 2
        }
        LibraryBook(
            id = BookId("library-${index + 1}"),
            title = if (index < titles.size) title else "$title · ${index / titles.size + 1}",
            author = authors[if (index == 7) 2 else index % authors.size],
            status = ReadingStatus.entries[index % ReadingStatus.entries.size],
            added = date.minusDays(index.toLong()),
            lastRead = if (index % 4 == 1) null else date.minusDays((index + 1L) % 18),
            pages = pages,
            reached = reached,
            bookmark = if (index == 0) 120 else reached,
            confirmedPages = if (index == 0) 41 else reached / 2,
            tagIds = when (index) {
                0 -> setOf("nature", "travel", "maps")
                1 -> setOf("nature", "science")
                2, 7 -> emptySet()
                else -> if (index % 7 == 0) emptySet() else setOf(tags[index % tags.size].id)
            },
            cycles = if (index % 3 == 0) {
                listOf(DemoCycle(3, null), DemoCycle(1, 2.0), DemoCycle(2, 4.5))
            } else emptyList(),
            cover = when (index % 6) {
                0 -> R.drawable.demo_cover_atlas
                1 -> R.drawable.demo_cover_garden
                else -> null
            },
        )
    }
}
