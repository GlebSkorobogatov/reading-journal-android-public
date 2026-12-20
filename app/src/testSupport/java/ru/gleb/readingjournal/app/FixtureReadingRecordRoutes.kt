package ru.gleb.readingjournal.app

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import java.time.LocalDate
import ru.gleb.readingjournal.ui.book.ReadingRecordForm
import ru.gleb.readingjournal.ui.forms.DemoEdition
import ru.gleb.readingjournal.ui.forms.readingCycles
import ru.gleb.readingjournal.ui.forms.saveReadingRecord
import ru.gleb.readingjournal.ui.overview.BookId

internal object F15FixtureTapTrace {
    @Volatile var sink: ((String) -> Unit)? = null

    inline fun capture(event: () -> String) {
        sink?.invoke(event())
    }
}

internal fun NavGraphBuilder.readingRecordDestinations(
    nav: NavHostController,
    find: (BookId) -> DemoEdition?,
    today: () -> LocalDate,
    update: (BookId, (DemoEdition) -> DemoEdition?) -> Boolean,
) {
    readingScreens(nav, previousTitle = "Диапазон чтения · UI-08", findCycle = { book, id ->
        find(book)?.let { edition ->
            edition.readingCycles().find { it.id == id }?.let { ReadingTarget(edition.details, it) }
        }
    }) { form ->
        val (book, cycle) = form.target
        ReadingRecordForm(book, cycle, form.range, form.original, today, rangeTitle = form.title,
            onClose = {
                F15FixtureTapTrace.capture { "reading form onClose; isCurrent=${form.isCurrent()}" }
                form.close()
                F15FixtureTapTrace.capture { "destination after close=${nav.currentDestination?.route}" }
            }, onSave = { draft, day ->
                F15FixtureTapTrace.capture { "reading form onSave; isCurrent=${form.isCurrent()} date=${draft.date}" }
                val saved = form.isCurrent() && update(book.id) {
                    it.saveReadingRecord(cycle.id, form.original?.id, draft, form.range, day)
                }
                if (saved) form.close()
                F15FixtureTapTrace.capture { "saved=$saved destination after save=${nav.currentDestination?.route}" }
                saved
            })
    }
}
