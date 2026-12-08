package com.raven.app.core.common.log

import java.io.File
import java.nio.file.Files
import org.junit.Test

/** Verifies the async [LogFileSink] preserves ordering and flushes before reads/rotation/clear. */
class LogFileSinkAsyncTest {

    @Test
    fun entriesArePersistedInOrderAfterTailFlushes() {
        withSink { sink ->
            repeat(120) { index -> sink.write(entry(index)) }
            val tail = sink.tail(200_000)
            val first = tail.indexOf("line 0")
            val last = tail.indexOf("line 119")
            require(first >= 0 && last > first) { "tail lost or reordered entries" }
        }
    }

    @Test
    fun totalBytesFlushesQueuedWrites() {
        withSink { sink ->
            repeat(64) { index -> sink.write(entry(index)) }
            require(sink.totalBytes() > 0L) { "queued writes were not flushed before reading size" }
        }
    }

    @Test
    fun clearFlushesThenRemovesBothFiles() {
        withSink { sink ->
            repeat(32) { index -> sink.write(entry(index)) }
            require(sink.totalBytes() > 0L)
            sink.clear()
            require(sink.totalBytes() == 0L) { "clear left bytes behind" }
        }
    }

    private fun withSink(block: (LogFileSink) -> Unit) {
        val file = Files.createTempFile("raven-log-async", ".log").toFile()
        try {
            block(LogFileSink(file, maxBytes = 8L * 1024L * 1024L))
        } finally {
            file.delete()
            File(file.parentFile, file.name + ".1").delete()
        }
    }

    private fun entry(index: Int): RavenLog.Entry = RavenLog.Entry(
        timestampMs = index.toLong(),
        level = RavenLog.Level.INFO,
        tag = "Async",
        message = "line $index",
    )
}
