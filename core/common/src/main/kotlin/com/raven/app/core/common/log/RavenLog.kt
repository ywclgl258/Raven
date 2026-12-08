package com.raven.app.core.common.log

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-JVM diagnostic log facade shared by every module.
 *
 * Design goals:
 * - One call site ([RavenLog.w] / [RavenLog.e]) captures the rolling file and the in-memory timeline.
 * - Secrets never reach disk: [LogRedactor] runs before any sink sees the line.
 * - Cheap when idle: level filtering short-circuits before formatting, and the ring buffer is a
 *   fixed-size deque (no unbounded growth on long sessions).
 * - Testable without Android: no `android.util.Log`, no `Context`; the platform bits live in `:app`.
 */
object RavenLog {
    const val DEFAULT_RING_CAPACITY: Int = 1200
    private const val MAX_MESSAGE_CHARS: Int = 1000
    private const val MAX_THROWABLE_CHARS: Int = 1200

    enum class Level {
        VERBOSE,
        DEBUG,
        INFO,
        WARN,
        ERROR,
    }

    data class Entry(
        val timestampMs: Long,
        val level: Level,
        val tag: String,
        val message: String,
        val throwable: String? = null,
    ) {
        fun format(): String = buildString {
            append(LogClock.iso(timestampMs))
            append(' ')
            append(level.name.padEnd(5))
            append(' ')
            append(tag)
            append(": ")
            append(message)
            if (!throwable.isNullOrBlank()) {
                append('\n')
                append(throwable)
            }
        }
    }

    fun interface Sink {
        fun write(entry: Entry)
    }

    private val lock = Any()
    private val sinks = ArrayList<Sink>(4)
    private val ring = ArrayDeque<Entry>(128)
    private var lastError: Entry? = null
    private var verbose: Boolean = false
    private var clearGeneration = 0L

    /** Session-scoped verbose capture; DEBUG/VERBOSE lines are dropped unless enabled. */
    fun setVerbose(enabled: Boolean) {
        synchronized(lock) { verbose = enabled }
    }

    fun isVerbose(): Boolean = synchronized(lock) { verbose }

    fun addSink(sink: Sink) {
        synchronized(lock) { sinks.add(sink) }
    }

    fun removeSink(sink: Sink) {
        synchronized(lock) { sinks.remove(sink) }
    }

    /** Flushes queued disk sinks; called before crash delegation so the timeline survives death. */
    fun flush() {
        LogWriteDispatcher.flush()
    }

    internal fun clearCapturedLogs(clearFiles: () -> Unit) = synchronized(lock) {
        clearGeneration++
        ring.clear()
        lastError = null
        clearFiles()
    }

    fun resetForTest() {
        synchronized(lock) {
            sinks.clear()
            clearGeneration++
            ring.clear()
            lastError = null
            verbose = false
        }
    }

    fun v(tag: String, message: String) = log(Level.VERBOSE, tag, message, null)

    fun d(tag: String, message: String) = log(Level.DEBUG, tag, message, null)

    fun i(tag: String, message: String) = log(Level.INFO, tag, message, null)

    fun w(tag: String, message: String, error: Throwable? = null) = log(Level.WARN, tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = log(Level.ERROR, tag, message, error)

    /** Short user-visible or navigation breadcrumb, kept at INFO so release builds retain it. */
    fun breadcrumb(tag: String, message: String) = log(Level.INFO, tag, message, null)

    fun log(level: Level, tag: String, message: String, error: Throwable?): Entry? {
        val generation = synchronized(lock) {
            if (!verbose && level.ordinal < Level.INFO.ordinal) return null
            clearGeneration
        }
        val entry = Entry(
            timestampMs = LogClock.now(),
            level = level,
            tag = tag.take(48),
            message = LogRedactor.redact(message).take(MAX_MESSAGE_CHARS),
            throwable = error?.let { LogRedactor.redact(stackDigest(it)).take(MAX_THROWABLE_CHARS) },
        )
        synchronized(lock) {
            if (generation != clearGeneration) return null
            ring.addLast(entry)
            while (ring.size > DEFAULT_RING_CAPACITY) ring.removeFirst()
            if (level == Level.ERROR) lastError = entry
            for (index in sinks.indices) {
                runCatching { sinks[index].write(entry) }
            }
        }
        return entry
    }

    fun snapshot(limit: Int = DEFAULT_RING_CAPACITY): List<Entry> = synchronized(lock) {
        if (ring.size <= limit) ring.toList() else ring.toList().takeLast(limit)
    }

    fun lastError(): Entry? = synchronized(lock) { lastError }

    fun errors(limit: Int = 40): List<Entry> = snapshot().filter { it.level == Level.ERROR || it.level == Level.WARN }.takeLast(limit)

    /**
     * Renders the report with environment data, errors, the recent timeline, and crash records.
     */
    fun report(
        header: Map<String, String>,
        crashTail: String? = null,
        timelineLimit: Int = 600,
    ): String = buildString {
        appendLine("== Raven 诊断报告 ==")
        header.forEach { (key, value) -> appendLine("$key: ${LogRedactor.redact(value)}") }
        appendLine()
        val errorEntries = errors()
        appendLine("== 错误与警告（最近 ${errorEntries.size} 条）==")
        if (errorEntries.isEmpty()) {
            appendLine("（本次运行没有记录到错误）")
        } else {
            errorEntries.forEach { appendLine(it.format()) }
        }
        appendLine()
        val last = lastError()
        if (last != null) {
            appendLine("== 最近一次错误 ==")
            appendLine(last.format())
            appendLine()
        }
        appendLine("== 事件时间线（最近 $timelineLimit 条）==")
        val timeline = snapshot(timelineLimit)
        if (timeline.isEmpty()) {
            appendLine("（没有事件）")
        } else {
            timeline.forEach { appendLine(it.format()) }
        }
        appendLine()
        if (!crashTail.isNullOrBlank()) {
            appendLine("== 上次崩溃 ==")
            appendLine(LogRedactor.redactMultiline(crashTail, 60_000))
            appendLine()
        }
    }

    /** Retains exception types and frames. Exception messages can contain arbitrary request data. */
    fun stackDigest(error: Throwable): String = buildString {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 3) {
            if (depth > 0) append("Caused by: ")
            append(current.javaClass.name)
            append('\n')
            current.stackTrace
                .asSequence()
                .filterNot { frame -> frame.className.startsWith("java.") || frame.className.startsWith("kotlinx.") }
                .take(14)
                .forEach { frame -> append("    at ").append(frame).append('\n') }
            val next = current.cause
            if (next === current) break
            current = next
            depth++
        }
    }.trimEnd()
}

/** Injectable clock so unit tests can assert stable formatting. */
object LogClock {
    @Volatile
    private var override: (() -> Long)? = null

    fun now(): Long = override?.invoke() ?: System.currentTimeMillis()

    fun setForTest(clock: (() -> Long)?) {
        override = clock
    }

    private val formatter = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)
    }

    fun iso(timestampMs: Long): String = formatter.get().format(Date(timestampMs))
}
