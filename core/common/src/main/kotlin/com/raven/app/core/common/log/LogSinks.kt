package com.raven.app.core.common.log

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Serialized disk writer for the rolling timeline.
 *
 * One daemon thread drains a bounded queue so [RavenLog] callers never block on file I/O. The old
 * implementation opened/appended/closed the file on the calling thread, which meant startup
 * breadcrumbs performed disk I/O on the main thread. [flush] is a FIFO barrier: it returns after
 * every previously submitted line has been appended. When the queue saturates, `CallerRunsPolicy`
 * applies backpressure instead of dropping entries.
 */
internal object LogWriteDispatcher {
    private const val CAPACITY = 8_192
    private const val FLUSH_TIMEOUT_MS = 2_000L
    private const val THREAD_NAME = "raven-log-writer"

    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(CAPACITY),
        { runnable -> Thread(runnable, THREAD_NAME).apply { isDaemon = true } },
        ThreadPoolExecutor.CallerRunsPolicy(),
    )

    fun submit(task: () -> Unit) {
        runCatching { executor.execute(task) }.onFailure { task() }
    }

    fun flush() {
        if (Thread.currentThread().name == THREAD_NAME) return
        val barrier = CountDownLatch(1)
        if (runCatching { executor.execute { barrier.countDown() } }.isFailure) return
        runCatching { barrier.await(FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
    }
}

/**
 * Rolling diagnostic log on disk.
 *
 * Two files only (`raven.log` + `raven.log.1`), each capped at [maxBytes]. Writes are serialized and
 * appended, so a crash mid-write loses at most one line. Rotation is a rename, never a truncate, so
 * the previous session survives the next launch.
 */
class LogFileSink(
    private val file: File,
    private val maxBytes: Long = 384 * 1024,
) : RavenLog.Sink {

    init {
        file.parentFile?.mkdirs()
    }

    override fun write(entry: RavenLog.Entry) {
        val line = entry.format() + "\n"
        LogWriteDispatcher.submit { append(line) }
    }

    /** Blocks until every submitted line is on disk; used before reads, rotation, or clear. */
    fun flush() = LogWriteDispatcher.flush()

    fun tail(maxChars: Int = 200_000): String {
        flush()
        return synchronized(this) {
            runCatching {
                val current = if (file.isFile) file.readText() else ""
                val previous = rotatedFile().takeIf { it.isFile }?.readText().orEmpty()
                LogRedactor.redactMultiline(previous + current, maxChars)
            }.getOrDefault("")
        }
    }

    fun totalBytes(): Long {
        flush()
        return synchronized(this) {
            val current = if (file.isFile) file.length() else 0L
            val previous = rotatedFile().takeIf { it.isFile }?.length() ?: 0L
            current + previous
        }
    }

    fun clear() {
        flush()
        synchronized(this) {
            runCatching { file.delete() }
            runCatching { rotatedFile().delete() }
        }
    }

    private fun append(line: String) {
        synchronized(this) {
            runCatching {
                rotateIfNeeded(line.length)
                file.appendText(line)
            }
        }
    }

    private fun rotateIfNeeded(incoming: Int) {
        if (!file.isFile) return
        if (file.length() + incoming <= maxBytes) return
        val rotated = rotatedFile()
        runCatching { rotated.delete() }
        runCatching { file.renameTo(rotated) }
    }

    private fun rotatedFile(): File = File(file.parentFile, file.name + ".1")
}

/**
 * Append-only crash record. Kept separate from the timeline so an OOM-killed process still leaves
 * a readable stack on the next launch, even if the rolling log rotated past it.
 */
class CrashFileSink(
    private val file: File,
    private val maxBytes: Long = 96 * 1024,
) : RavenLog.Sink {

    init {
        file.parentFile?.mkdirs()
    }

    override fun write(entry: RavenLog.Entry) {
        if (entry.level != RavenLog.Level.ERROR || entry.throwable.isNullOrBlank()) return
        synchronized(this) {
            runCatching {
                if (file.isFile && file.length() > maxBytes) {
                    file.writeText(file.readText().takeLast((maxBytes / 2).toInt()))
                }
                file.appendText(entry.format() + "\n\n")
            }
        }
    }

    fun tail(maxChars: Int = 60_000): String = synchronized(this) {
        runCatching { if (file.isFile) LogRedactor.redactMultiline(file.readText(), maxChars) else "" }.getOrDefault("")
    }

    fun totalBytes(): Long = synchronized(this) {
        if (file.isFile) file.length() else 0L
    }

    fun clear() = synchronized(this) { runCatching { file.delete() }; Unit }
}

/**
 * Captures the JVM default uncaught-exception handler chain: records once, then delegates so the
 * platform still shows/collects the crash as before.
 */
object CrashRecorder {
    fun install(onCrash: (RavenLog.Entry?) -> Unit = {}): Boolean {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Recording) return false
        Thread.setDefaultUncaughtExceptionHandler(Recording(previous, onCrash))
        return true
    }

    fun isInstalled(): Boolean = Thread.getDefaultUncaughtExceptionHandler() is Recording

    private class Recording(
        private val previous: Thread.UncaughtExceptionHandler?,
        private val onCrash: (RavenLog.Entry?) -> Unit,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            val entry = runCatching {
                RavenLog.e(TAG, "未捕获异常 thread=${thread.name}", error)
            }.getOrNull()
            runCatching { RavenLog.flush() }
            runCatching { onCrash(entry) }
            previous?.uncaughtException(thread, error)
        }

        private companion object {
            const val TAG = "Crash"
        }
    }
}
