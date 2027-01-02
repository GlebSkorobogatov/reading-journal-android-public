package ru.gleb.readingjournal

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect as Frame
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.WindowInsets
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties as P
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.toSize
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Only for the empty-catalog test, inside its isolation rule and before MainActivity closes. */
internal class Rel02nLibraryTrace(
    private val rule: AndroidComposeTestRule<*, *>,
    private val context: Context,
) {
    private val events = StringBuilder()
    private var identity: Pair<Long, Long>? = null

    fun observe(cleanup: () -> Unit, test: () -> Unit) {
        AutoCloseable { cleanup() }.use {
            try {
                mark("ru.gleb.readingjournal.LocalLibraryFlowTest#" +
                    "manualMarkdownFromSettingsAndBeforeDeletionUsesOnlyNewDocuments")
                test()
            } catch (primary: Throwable) {
                runCatching { finish(primary) }.onFailure { primary.addSuppressed(it) }
                throw primary
            }
            runCatching { finish(null) }.onFailure { Log.e("REL02N-A", "PASS, diagnostics incomplete", it) }
        }
    }

    fun mark(message: String) {
        events.appendLine("epochMs=${System.currentTimeMillis()} monoNs=${System.nanoTime()} $message")
    }

    private fun collect(label: String, read: () -> Unit) {
        mark(label)
        runCatching(read).onFailure { mark("$label unavailable: UNKNOWN ${it.javaClass.name}") }
    }

    private fun fileIdentity(file: File): Pair<Long, Long> {
        val stat = Os.lstat(file.path)
        check(OsConstants.S_ISREG(stat.st_mode) && stat.st_uid == Process.myUid())
        return stat.st_dev to stat.st_ino
    }

    fun bindDatabase() = collect("after startLocal") {
        check(BuildConfig.DEBUG && context.packageName == "ru.gleb.readingjournal")
        check(InstrumentationRegistry.getInstrumentation().context.packageName == "${context.packageName}.test")
        identity = fileIdentity(context.getDatabasePath("journal.db"))
        mark("bound test database pid=${Process.myPid()}")
    }

    // One snapshot of the fresh fixture. Keep unexpected field values and books without cycles.
    private fun database() {
        val file = context.getDatabasePath("journal.db")
        val expected = checkNotNull(identity)
        check(fileIdentity(file) == expected)
        val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        // Android's default corruption handler can delete files even on a diagnostic open.
        val refuseRepair = DatabaseErrorHandler { error("Corrupt test database") }
        SQLiteDatabase.openDatabase(file.path, null, flags, refuseRepair).use { db ->
            check(db.isReadOnly && fileIdentity(file) == expected)
            val sql = """
                SELECT n.books, n.cycles, CASE WHEN b.id IS NOT NULL THEN hex(b.id) END AS bookId,
                       b.title, b.author, b.pageCount, CASE WHEN c.id IS NOT NULL THEN hex(c.id) END AS cycleId,
                       CASE WHEN c.bookId IS NOT NULL THEN hex(c.bookId) END AS linkedBookId,
                       c.ordinal, c.status, c.initialAnchor, c.reachedMax, c.independentReached
                FROM (SELECT (SELECT count(*) FROM books) AS books,
                             (SELECT count(*) FROM reading_cycles) AS cycles) n
                LEFT JOIN books b ON 1=1
                LEFT JOIN reading_cycles c ON c.bookId=b.id ORDER BY b.id, c.ordinal
            """
            db.rawQuery(sql, null).use { cursor ->
                while (cursor.moveToNext()) {
                    mark(cursor.columnNames.mapIndexed { i, key ->
                        "$key=" + if (cursor.isNull(i)) "NULL" else cursor.getString(i)
                    }.joinToString())
                }
            }
        }
    }

    fun sample(label: String) = collect(label) {
        val fields = setOf("form-title", "form-author", "form-pages", "form-initial", "form-save",
            "status-WANTED", "status-READING", "status-COMPLETE", "status-DEFERRED")
        var viewport: Rect? = null
        collect("window") {
            rule.runOnUiThread {
                val activity = rule.activity
                val decor = activity.window.decorView
                val frame = Frame().also { decor.getWindowVisibleDisplayFrame(it) }
                val bounds = activity.windowManager.currentWindowMetrics.bounds
                val ime = WindowInsets.Type.ime()
                val insets = decor.rootWindowInsets
                viewport = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(),
                    minOf(frame.bottom, bounds.bottom - (insets?.getInsets(ime)?.bottom ?: 0)).toFloat())
                mark("screenPx=$bounds visiblePx=$frame windowFocus=${decor.hasWindowFocus()} " +
                    "viewFocus=${activity.currentFocus?.javaClass?.simpleName} ime=${insets?.isVisible(ime)} " +
                    "imePx=${insets?.getInsets(ime)} systemBarsPx=${insets?.getInsets(WindowInsets.Type.systemBars())}")
            }
        }
        rule.runWithoutImplicitWait {
            val nodes = rule.onAllNodes(SemanticsMatcher("form and library") { node ->
                val config = node.config
                val tag = config.getOrNull(P.TestTag).orEmpty()
                tag == "book-form" || tag in fields || tag.startsWith("library-") ||
                    config.getOrNull(P.Focused) == true || P.Error in config || P.IsDialog in config ||
                    P.ProgressBarRangeInfo in config || P.VerticalScrollAxisRange in config
            }).fetchSemanticsNodes(atLeastOneRootRequired = false)
            rule.runOnUiThread {
                val missing = fields.toMutableSet()
                for (node in nodes) {
                    runCatching {
                        missing.remove(node.config.getOrNull(P.TestTag))
                        describe(node, viewport)
                    }.onFailure { mark("node ${node.id} unavailable: UNKNOWN ${it.javaClass.name}") }
                }
                mark("mergedNodes=${nodes.size} absentFormTags=$missing")
            }
        }
    }

    private fun describe(node: SemanticsNode, viewport: Rect?) {
        val config = node.config
        val tag = config.getOrNull(P.TestTag)
        val clipped = node.boundsInWindow.translate(node.positionOnScreen - node.positionInWindow)
        val scroll = config.getOrNull(P.VerticalScrollAxisRange)
        val button = if (tag == "form-save") {
            " centerPx=${clipped.center} visibleAboveImePx=${viewport?.let { clipped.intersect(it) }}"
        } else ""
        mark("tag=$tag id=${node.id} EditableText=${config.getOrNull(P.EditableText)?.text} " +
            "InputText=${config.getOrNull(P.InputText)?.text} Text=${config.getOrNull(P.Text)} " +
            "Error=${config.getOrNull(P.Error)} Selected=${config.getOrNull(P.Selected)} " +
            "focused=${config.getOrNull(P.Focused)} enabled=${P.Disabled !in config} " +
            "click=${SemanticsActions.OnClick in config} dialog=${P.IsDialog in config} " +
            "progress=${config.getOrNull(P.ProgressBarRangeInfo)} screenPx=${Rect(node.positionOnScreen, node.size.toSize())} " +
            "clippedScreenPx=$clipped$button scroll=${scroll?.let { "${it.value()}/${it.maxValue()} reverse=${it.reverseScrolling}" }}")
    }

    private fun finish(primary: Throwable?) {
        mark(if (primary == null) "PASS" else "FAIL ${primary.stackTraceToString()}")
        val dir = File(context.filesDir, "rel02n-diagnostics/A")
        collect("directory") { check(dir.isDirectory || dir.mkdirs()) }
        if (primary != null) sample("first failure")
        collect("Room read-only") { database() }
        if (primary != null) {
            saveEvents(dir)
            collect("screenshot") {
                val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                try {
                    File(dir, "failure.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            for (unmerged in listOf(false, true)) {
                val name = if (unmerged) "unmerged" else "merged"
                collect(name) {
                    val tree = rule.runWithoutImplicitWait {
                        rule.onAllNodes(isRoot(), useUnmergedTree = unmerged).printToString(100)
                    }
                    File(dir, "$name.txt").writeText(tree)
                }
            }
        }
        saveEvents(dir)
    }

    private fun saveEvents(dir: File) {
        runCatching { File(dir, "events.txt").writeText(events.toString()) }
            .onFailure { Log.e("REL02N-A", "Cannot save events", it) }
    }
}
