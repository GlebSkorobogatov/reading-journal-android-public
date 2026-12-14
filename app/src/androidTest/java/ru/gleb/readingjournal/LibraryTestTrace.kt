package ru.gleb.readingjournal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
