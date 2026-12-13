package ru.gleb.readingjournal.ui.designsystem

/** Reached pages are independent of the reading status and the confirmed total. */
internal data class ReachedProgress(val reached: Int?, val pages: Int?) {
    private val known = reached != null && pages != null && pages > 0 && reached in 0..pages
    val fraction = if (known) checkNotNull(reached).toFloat() / checkNotNull(pages) else null
    val percent = if (known) {
        val total = checkNotNull(pages)
        ((checkNotNull(reached) * 100L + total / 2L) / total).toInt()
    } else null

    val label = when {
        percent != null -> "$reached из $pages стр. — $percent%"
        reached != null -> "Рубеж: $reached стр. · объём неизвестен"
        else -> "Достигнутый рубеж неизвестен"
    }
}
