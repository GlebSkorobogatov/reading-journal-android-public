package ru.gleb.readingjournal.ui.forms


internal data class ConflictAnswer(
    val value: String = "",
    val end: String = "",
    val removePage: Boolean = false,
) {
    val label: String get() = when {
        removePage -> "без номера страницы"
        end.isNotEmpty() -> "$value–$end"
        else -> value
    }
}

internal enum class ConflictKind { INITIAL, REACHED, RANGE, REFERENCE }

internal data class PageConflict(
    val id: String,
    val label: String,
    val kind: ConflictKind,
    val old: ConflictAnswer,
)

internal fun String.pageWithin(min: Int, pages: Int): Int? =
    toIntOrNull()?.takeIf { it in min..pages && all(Char::isDigit) }

internal interface ConflictReview {
    val pages: Int
    val oldPages: Int?
    val bookTitle: String
    val items: List<PageConflict>
    val changes: List<String>
    val inconsistentDates: List<String>
    val summary: String get() = "Статус книги останется прежним. Объём и исправления сохранятся вместе."
    val changesCurrentHistory: Boolean
    val reason: String

    fun minimumReached(id: String, answers: Map<String, ConflictAnswer>): Int
    fun consequences(answers: Map<String, ConflictAnswer>): List<String>

    /** Validate the linked values together. Changing an earlier answer can invalidate a later one. */
    fun error(item: PageConflict, answers: Map<String, ConflictAnswer>): String? {
        val answer = answers[item.id] ?: return "Укажите исправление"
        if (answer.removePage) {
            return if (item.kind == ConflictKind.REFERENCE && answer.value.isEmpty() && answer.end.isEmpty()) null
            else "Проверьте номер страницы"
        }
        if (item.kind != ConflictKind.RANGE && answer.end.isNotEmpty()) return "Укажите одно значение"
        val min = when (item.kind) {
            ConflictKind.INITIAL -> 0
            ConflictKind.REACHED -> minimumReached(item.id, answers)
            else -> 1
        }
        val value = answer.value.pageWithin(min, pages)
        if (value == null) {
            return if (item.kind == ConflictKind.REACHED && min > 0) {
                "С учётом опоры и диапазонов укажите рубеж от $min до $pages"
            } else "Укажите целое число от $min до $pages"
        }
        if (item.kind == ConflictKind.RANGE) {
            if (answer.end.pageWithin(value, pages) == null) {
                return "Укажите конец диапазона от $value до $pages"
            }
        }
        return null
    }

    fun valid(answers: Map<String, ConflictAnswer>) =
        inconsistentDates.isEmpty() && items.all { error(it, answers) == null }
}
