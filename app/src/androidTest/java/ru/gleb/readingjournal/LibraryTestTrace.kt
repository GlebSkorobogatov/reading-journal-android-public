package ru.gleb.readingjournal

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import ru.gleb.readingjournal.testing.FixtureActivity
import java.io.Closeable
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Leaves markers even if the test thread stops returning from Compose or UiAutomation. */
internal class LibraryTestTrace(private val scenario: String, stage: String = "ui03") : Closeable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val directory = File(instrumentation.targetContext.filesDir, "screenshots/$stage/${BuildConfig.SOURCE_SHA}")
    private val traceFile = File(directory, "$scenario.txt")
    private val watchdog = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "ui03-test-watchdog").apply { isDaemon = true }
    }

    init {
        directory.mkdirs()
        traceFile.writeText("")
    }

    @Synchronized
    fun note(message: String) {
        val line = "$scenario +${SystemClock.elapsedRealtime()}ms $message"
        Log.i(TAG, line)
        traceFile.appendText("$line\n")
    }

    fun <T> step(action: String, block: () -> T): T {
        val started = SystemClock.elapsedRealtime()
        note("START $action")
        val stalled = watchdog.schedule({
            note("STALL $action after ${STALL_SECONDS}s")
            dumpThreads()
        }, STALL_SECONDS, TimeUnit.SECONDS)
        try {
            return block().also { note("END $action (${SystemClock.elapsedRealtime() - started}ms)") }
        } catch (failure: Throwable) {
            note("FAIL $action (${SystemClock.elapsedRealtime() - started}ms) $failure")
            throw failure
        } finally {
            stalled.cancel(false)
        }
    }

    fun shell(command: String): String = readShell(command).decodeToString()

    private fun readShell(command: String): ByteArray = step("shell $command") {
        val descriptor = AtomicReference<ParcelFileDescriptor>()
        val cancelled = AtomicBoolean()
        try {
            platformCall("execute/read $command") {
                val pipe = instrumentation.uiAutomation.executeShellCommand(command)
                descriptor.set(pipe)
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                        check(!cancelled.get()) { "Shell command was already cancelled: $command" }
                        note("READ $command")
                        input.readBytes().also { note("EOF $command (${it.size} bytes)") }
                    }
                } finally {
                    descriptor.compareAndSet(pipe, null)
                }
            }
        } finally {
            // Closing the descriptor also releases a read still waiting for EOF after a timeout.
            cancelled.set(true)
            descriptor.getAndSet(null)?.close()
        }
    }

    fun capture(name: String) {
        val file = File(directory, "$name.png")
        val screen = step("UiAutomation.takeScreenshot $name") {
            platformCall("takeScreenshot $name") { instrumentation.uiAutomation.takeScreenshot() }
        }
        step("write screenshot $name") {
            if (screen != null) {
                try {
                    file.outputStream().use { check(screen.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally {
                    screen.recycle()
                }
            } else {
                file.writeBytes(readShell("screencap -p"))
                val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, dimensions)
                check(dimensions.outWidth > 0 && dimensions.outHeight > 0) { "Android capture unavailable: $name" }
            }
        }
    }

    private fun <T> platformCall(label: String, block: () -> T): T {
        val task = FutureTask(block)
        Thread(task, "ui03-$label").apply { isDaemon = true }.start()
        try {
            return task.get(PLATFORM_SECONDS, TimeUnit.SECONDS)
        } catch (timeout: TimeoutException) {
            note("STALL $label after ${PLATFORM_SECONDS}s")
            watchdog.execute { dumpThreads() }
            throw AssertionError("Timed out waiting for $label", timeout)
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        } finally {
            task.cancel(true)
        }
    }

    private fun dumpThreads() {
        File(directory, "$scenario-threads.txt").appendText(buildString {
            appendLine("--- ${SystemClock.elapsedRealtime()}ms ---")
            Thread.getAllStackTraces().forEach { (thread, stack) ->
                appendLine("${thread.name} ${thread.state}")
                stack.take(32).forEach { appendLine("  at $it") }
            }
        })
    }

    override fun close() {
        watchdog.shutdown()
        if (!watchdog.awaitTermination(3, TimeUnit.SECONDS)) watchdog.shutdownNow()
    }

    companion object {
        private const val TAG = "UI03Test"
        private const val STALL_SECONDS = 75L
        private const val PLATFORM_SECONDS = 30L
    }
}

/**
 * Do not query semantics while Android may still detach the old Compose root.
 * The frame source belongs to the main looper, not to either Activity's View.
 */
internal fun LibraryTestTrace.awaitWindow(
    rule: ComposeTestRule,
    description: String,
    replaced: FixtureActivity? = null,
    timeoutMillis: Long = 30_000,
    matches: (Configuration) -> Boolean = { true },
): FixtureActivity {
    val ready = CompletableFuture<FixtureActivity>()
    val last = AtomicReference("no frame")
    val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (ready.isDone) return
            try {
                val activity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<FixtureActivity>().singleOrNull()
                if (activity != null) {
                    val decor = activity.window.decorView
                    val config = activity.resources.configuration
                    last.set("$activity font=${config.fontScale} orientation=${config.orientation} " +
                        "night=${config.uiMode and Configuration.UI_MODE_NIGHT_MASK} dpi=${config.densityDpi} " +
                        "decor=${decor.width}x${decor.height} attached=${decor.isAttachedToWindow} focus=${decor.hasWindowFocus()}")
                    if ((replaced == null || activity !== replaced && replaced.isDestroyed) &&
                        !activity.isFinishing && !activity.isDestroyed && matches(config) &&
                        decor.isAttachedToWindow && decor.hasWindowFocus() && decor.isShown &&
                        decor.isLaidOut && !decor.isLayoutRequested && decor.width > 0 && decor.height > 0 &&
                        (decor.width > decor.height) == (config.orientation == Configuration.ORIENTATION_LANDSCAPE)
                    ) {
                        ready.complete(activity)
                        return
                    }
                } else last.set("no unique RESUMED FixtureActivity")
                Choreographer.getInstance().postFrameCallback(this)
            } catch (failure: Throwable) {
                ready.completeExceptionally(failure)
            }
        }
    }
    val activity = step("RESUMED window $description") {
        Handler(Looper.getMainLooper()).post { Choreographer.getInstance().postFrameCallback(callback) }
        try {
            ready.get(timeoutMillis, TimeUnit.MILLISECONDS).also { note("READY ${last.get()}") }
        } catch (timeout: TimeoutException) {
            throw AssertionError("Waiting for $description, last ${last.get()}", timeout)
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        } finally {
            ready.cancel(false)
        }
    }
    step("Compose idle $description") { rule.waitForIdle() }
    return activity
}

/** Restore both the effective scale and the original setting, including an absent key. */
internal fun LibraryTestTrace.withFixtureDisplay(rule: AndroidComposeTestRule<*, FixtureActivity>, test: (Float) -> Unit) {
    val host = awaitWindow(rule, "initial display")
    val original = rule.runOnUiThread { Configuration(host.resources.configuration) }
    val requested = rule.runOnUiThread { host.requestedOrientation }
    val setting = shell("settings get system font_scale").trim()
    val scale = if (setting == "null") original.fontScale.toString() else setting
    // Observe the system policy separately from the Activity's requested orientation.
    fun noteAutoRotation(phase: String) {
        val raw = shell("settings get system accelerometer_rotation").trim()
        note("REL02L_$phase accelerometer_rotation=$raw")
    }
    noteAutoRotation("BEFORE")
    var replaced: FixtureActivity? = null
    withRestoration(
        {
            replaced = rule.runOnUiThread {
                rule.activity.takeIf { abs(it.resources.configuration.fontScale - original.fontScale) >= .01f }
            }
        },
        { shell("settings put system font_scale $scale") },
        { awaitWindow(rule, "original font", replaced) { abs(it.fontScale - original.fontScale) < .01f } },
        {
            replaced = rule.runOnUiThread {
                val current = rule.activity
                val previous = current.takeIf { it.resources.configuration.orientation != original.orientation }
                current.requestedOrientation = requested
                previous
            }
        },
        {
            awaitWindow(rule, "original orientation and font", replaced) {
                it.orientation == original.orientation && abs(it.fontScale - original.fontScale) < .01f
            }
        },
        // Deleting while the active scale is still changing can persist Android's default.
        { if (setting == "null") shell("settings delete system font_scale") },
        {
            val restored = shell("settings get system font_scale").trim()
            check(restored == setting) { "font_scale: expected $setting, found $restored" }
        },
        { noteAutoRotation("AFTER") },
    ) { test(original.fontScale) }
}

// Attempt every restoration even on failure. Keep the original assertion as the primary error.
internal fun withRestoration(vararg restore: () -> Unit, test: () -> Unit) {
    var failure = runCatching(test).exceptionOrNull()
    for (action in restore) {
        val error = runCatching(action).exceptionOrNull() ?: continue
        if (failure == null) failure = error else failure.addSuppressed(error)
    }
    failure?.let { throw it }
}
