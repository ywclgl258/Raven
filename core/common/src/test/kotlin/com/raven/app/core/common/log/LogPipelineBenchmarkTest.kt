package com.raven.app.core.common.log

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Reproducible JVM micro-benchmark for the diagnostic log pipeline.
 *
 * Opt-in only (`RAVEN_BENCHMARK=true`) so normal unit-test runs stay fast. Results are written to
 * `build/reports/raven-benchmarks/` as one JSON file per benchmark, meant to be compared
 * before/after a change:
 *
 * `RAVEN_BENCHMARK=true ./gradlew :core:common:test --tests '*LogPipelineBenchmarkTest' --rerun-tasks`
 */
class LogPipelineBenchmarkTest {

    @Before
    fun requireBenchmarkMode() {
        assumeTrue(System.getenv(BENCHMARK_ENV) == "true")
        RavenLog.resetForTest()
    }

    @After
    fun tearDown() {
        RavenLog.resetForTest()
    }

    @Test
    fun ringBufferThroughput() {
        var sinkWrites = 0
        RavenLog.addSink { sinkWrites++ }

        val elapsed = measure {
            repeat(RING_ITERATIONS) { index -> RavenLog.i("Bench", "reader page $index loaded") }
        }

        require(sinkWrites == RING_ITERATIONS) { "sink fan-out lost entries: $sinkWrites" }
        require(RavenLog.snapshot(1).size == 1)
        writeReport(
            "log-pipeline-ring",
            linkedMapOf(
                "iterations" to RING_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to opsPerSecond(RING_ITERATIONS, elapsed),
                "ringCapacity" to RavenLog.DEFAULT_RING_CAPACITY,
            ),
        )
    }

    @Test
    fun fileSinkThroughput() {
        val file = Files.createTempFile("raven-log-bench", ".log").toFile()
        try {
            val sink = LogFileSink(file, maxBytes = 64L * 1024L * 1024L)
            val elapsed = measure {
                repeat(FILE_ITERATIONS) { index ->
                    sink.write(
                        RavenLog.Entry(
                            timestampMs = index.toLong(),
                            level = RavenLog.Level.INFO,
                            tag = "Bench",
                            message = "download progress $index",
                        ),
                    )
                }
            }
            val bytes = sink.totalBytes()
            val tail = sink.tail(16_000)
            require(bytes > 0L) { "file sink wrote no bytes" }
            require(tail.contains("download progress")) { "file sink tail missing entries" }
            writeReport(
                "log-pipeline-file-sink",
                linkedMapOf(
                    "iterations" to FILE_ITERATIONS,
                    "elapsedNs" to elapsed,
                    "opsPerSecond" to opsPerSecond(FILE_ITERATIONS, elapsed),
                    "bytesWritten" to bytes,
                ),
            )
        } finally {
            file.delete()
            File(file.parentFile, file.name + ".1").delete()
        }
    }

    @Test
    fun redactionThroughput() {
        val line = "GET https://site.example/path?token=bench-secret-value " +
            "Cookie: sessionid=abcdefghijklmnopqrstuvwxyz " +
            "Authorization: Bearer aaaaaaaa.bbbbbbbb.cccccccc search=private-query"
        val redacted = LogRedactor.redact(line)
        require(!redacted.contains("bench-secret-value")) { "token survived redaction" }
        require(!redacted.contains("abcdefghijklmnopqrstuvwxyz")) { "cookie survived redaction" }
        require(!redacted.contains("private-query")) { "search term survived redaction" }

        val elapsed = measure {
            repeat(REDACTION_ITERATIONS) { LogRedactor.redact(line) }
        }
        writeReport(
            "log-pipeline-redaction",
            linkedMapOf(
                "iterations" to REDACTION_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to opsPerSecond(REDACTION_ITERATIONS, elapsed),
            ),
        )
    }

    @Test
    fun reportAssemblyThroughput() {
        repeat(RavenLog.DEFAULT_RING_CAPACITY) { index ->
            RavenLog.i("Bench", "event $index")
        }
        repeat(20) { index ->
            RavenLog.e("Bench", "download failed $index", IllegalStateException("boom"))
        }
        val header = mapOf("应用版本" to "bench", "设备" to "bench-device")
        val elapsed = measure {
            repeat(REPORT_ITERATIONS) { RavenLog.report(header) }
        }
        val report = RavenLog.report(header)
        require(report.contains("Bench")) { "report lost timeline entries" }
        require(!report.contains("Bearer ")) { "report leaked an authorization header" }
        writeReport(
            "log-pipeline-report",
            linkedMapOf(
                "iterations" to REPORT_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to opsPerSecond(REPORT_ITERATIONS, elapsed),
                "ringEntries" to RavenLog.DEFAULT_RING_CAPACITY,
            ),
        )
    }

    private inline fun measure(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start).coerceAtLeast(1L)
    }

    private fun opsPerSecond(iterations: Int, elapsedNs: Long): Long =
        (iterations.toDouble() * 1_000_000_000.0 / elapsedNs).toLong()

    private fun writeReport(name: String, values: Map<String, Any>) {
        val directory = File("build/reports/raven-benchmarks").apply { mkdirs() }
        val body = values.entries.joinToString(",\n  ") { (key, value) ->
            val rendered = if (value is Number) value.toString() else "\"$value\""
            "\"$key\": $rendered"
        }
        File(directory, "$name.json").writeText("{\n  $body\n}\n")
    }

    private companion object {
        const val BENCHMARK_ENV = "RAVEN_BENCHMARK"
        const val RING_ITERATIONS = 5_000
        const val FILE_ITERATIONS = 600
        const val REDACTION_ITERATIONS = 5_000
        const val REPORT_ITERATIONS = 20
    }
}
