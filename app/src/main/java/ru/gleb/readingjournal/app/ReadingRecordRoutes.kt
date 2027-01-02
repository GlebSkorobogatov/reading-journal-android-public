package ru.gleb.readingjournal.app

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import ru.gleb.readingjournal.ui.book.BookDetails
import ru.gleb.readingjournal.ui.book.BookReadingCycle
import ru.gleb.readingjournal.ui.book.BookReadingSample
import ru.gleb.readingjournal.ui.book.ReadingMapScreen
import ru.gleb.readingjournal.ui.designsystem.ReadingStatus
import ru.gleb.readingjournal.ui.overview.BookId
import ru.gleb.readingjournal.ui.overview.CycleId

private const val RecordPath = "RecordReading"
private const val PreviousPath = "PreviousPages"
private const val MapPath = "ReadingMap"
private const val CycleTarget = "{bookId}/{cycleId}"

internal const val ReadingMapRoute = "$MapPath/$CycleTarget"

internal val readingRouteArguments = listOf(
    navArgument("bookId") { type = NavType.StringType },
    navArgument("cycleId") { type = NavType.StringType },
)

internal fun NavBackStackEntry.readingTarget() =
    BookId(requireNotNull(arguments?.getString("bookId"))) to CycleId(requireNotNull(arguments?.getString("cycleId")))

internal fun NavHostController.openReadingRecord(
    bookId: BookId,
    cycleId: CycleId,
    range: Boolean = false,
    recordId: Long? = null,
) {
    val target = "$RecordPath/${Uri.encode(bookId.value)}/${Uri.encode(cycleId.value)}?range=$range"
    navigate(if (recordId == null) target else "$target&recordId=$recordId") { launchSingleTop = true }
}

internal fun NavHostController.openPreviousPages(bookId: BookId, cycleId: CycleId) {
    navigate("$PreviousPath/${Uri.encode(bookId.value)}/${Uri.encode(cycleId.value)}") { launchSingleTop = true }
}

internal fun NavHostController.openReadingMap(bookId: BookId, cycleId: CycleId) {
    navigate("$MapPath/${Uri.encode(bookId.value)}/${Uri.encode(cycleId.value)}") { launchSingleTop = true }
}

internal data class ReadingTarget(val book: BookDetails, val cycle: BookReadingCycle) {
    val canAdd get() = book.cycleId == cycle.id && cycle.status == ReadingStatus.READING
}

internal class RecordEditor(
    val target: ReadingTarget,
    val original: BookReadingSample?,
    val range: Boolean,
    val title: String?,
    val isCurrent: () -> Boolean,
    val close: () -> Unit,
)

internal fun NavGraphBuilder.readingScreens(
    nav: NavHostController,
    previousTitle: String = "Диапазон чтения",
    findCycle: (BookId, CycleId) -> ReadingTarget?,
    editor: @Composable (RecordEditor) -> Unit,
) {
    fun close(page: NavBackStackEntry) {
        if (nav.currentBackStackEntry == page) nav.popBackStack()
    }
    @Composable
    fun Editor(page: NavBackStackEntry, rangeInput: Boolean, rangeTitle: String? = null) {
        val (bookId, cycleId) = page.readingTarget()
        val target = findCycle(bookId, cycleId)
        val argument = page.arguments?.getString("recordId")
        val original = argument?.toLongOrNull()?.let { id -> target?.cycle?.history?.find { it.id == id } }
        val available = if (argument != null) original != null else target?.canAdd == true
        if (target == null || !available) {
            UnavailableBook(nav, page)
        } else {
            editor(RecordEditor(target, original, rangeInput || original != null, rangeTitle,
                isCurrent = { nav.currentBackStackEntry == page }, close = { close(page) }))
        }
    }
    composable("$PreviousPath/$CycleTarget", arguments = readingRouteArguments) { page ->
        Editor(page, rangeInput = true, rangeTitle = previousTitle)
    }
    composable("$RecordPath/$CycleTarget?range={range}&recordId={recordId}",
        arguments = readingRouteArguments + listOf(
            navArgument("range") {
                type = NavType.BoolType
                defaultValue = false
            },
            navArgument("recordId") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
        ),
    ) { page ->
        Editor(page, rangeInput = page.arguments?.getBoolean("range") == true)
    }
    composable(ReadingMapRoute, arguments = readingRouteArguments) { page ->
        val (bookId, cycleId) = page.readingTarget()
        val target = findCycle(bookId, cycleId)
        if (target == null) UnavailableBook(nav, page)
        else {
            val onMark: (() -> Unit)? = if (target.canAdd) {
                { if (nav.currentBackStackEntry == page) nav.openReadingRecord(bookId, cycleId, range = true) }
            } else null
            ReadingMapScreen(target.book, target.cycle, onMark, onBack = { close(page) })
        }
    }
}
