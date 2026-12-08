package com.raven.app

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteErrorType
import java.io.File
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Reproducible JVM benchmark for the diagnostic snapshot pipeline: anonymous site-error
 * aggregation and full report assembly.
 *
 * Opt-in only (`RAVEN_BENCHMARK=true`). Results land in `build/reports/raven-benchmarks`.
 * Every assertion is also a privacy guard: no URL, cookie, token, or search term may survive.
 */
class DiagnosticsSnapshotBenchmarkTest {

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
    fun siteErrorAggregationThroughput() {
        val counts = AnonymousSiteErrorCounts()
        val site = SiteId.ALL_LIVE.first()
        val types = SiteErrorType.entries
        val elapsed = measure {
            repeat(AGGREGATION_ITERATIONS) { index ->
                counts.record(
                    siteId = site,
                    type = types[index % types.size],
                    mirrorHost = "img${index % 16}.example.com",
                    httpStatus = 400 + index % 100,
                )
            }
        }
        val summary = requireNotNull(counts.summary()) { "aggregation dropped every event" }
        require(!summary.contains("://")) { "summary leaked a URL scheme" }
        require(!summary.contains("Cookie", ignoreCase = true)) { "summary leaked a cookie header" }
        require(!summary.contains("token", ignoreCase = true)) { "summary leaked a token field" }
        writeJson(
            "diagnostics-site-errors",
            linkedMapOf(
                "iterations" to AGGREGATION_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to (AGGREGATION_ITERATIONS.toDouble() * 1_000_000_000.0 / elapsed).toLong(),
                "summaryLines" to summary.lineSequence().count(),
            ),
        )
    }

    @Test
    fun diagnosticReportAssemblyThroughput() {
        repeat(RavenLog.DEFAULT_RING_CAPACITY) { index -> RavenLog.i("Bench", "download event $index") }
        repeat(20) { index -> RavenLog.e("Bench", "download failed $index", IllegalStateException("boom")) }
        RavenLog.w(
            "Bench",
            "GET https://site.example/path?token=bench-secret-value " +
                "Cookie: sessionid=abcdefghijklmnopqrstuvwxyz",
        )
        val header = linkedMapOf("应用版本" to "bench", "设备" to "bench-device")

        val elapsed = measure {
            repeat(REPORT_ITERATIONS) { RavenLog.report(header) }
        }
        val report = RavenLog.report(header)
        require(report.contains("Bench")) { "report lost timeline entries" }
        require(!report.contains("bench-secret-value")) { "report leaked a token value" }
        require(!report.contains("abcdefghijklmnopqrstuvwxyz")) { "report leaked a cookie value" }
        require(!report.contains("private-query")) { "report leaked a search term" }
        writeJson(
            "diagnostics-report-assembly",
            linkedMapOf(
                "iterations" to REPORT_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to (REPORT_ITERATIONS.toDouble() * 1_000_000_000.0 / elapsed).toLong(),
                "ringEntries" to RavenLog.DEFAULT_RING_CAPACITY,
            ),
        )
    }

    private inline fun measure(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start).coerceAtLeast(1L)
    }

    private fun writeJson(name: String, values: Map<String, Any>) {
        val directory = File("build/reports/raven-benchmarks").apply { mkdirs() }
        val body = values.entries.joinToString(",\n  ") { (key, value) ->
            val rendered = if (value is Number) value.toString() else "\"$value\""
            "\"$key\": $rendered"
        }
        File(directory, "$name.json").writeText("{\n  $body\n}\n")
    }

    private companion object {
        const val BENCHMARK_ENV = "RAVEN_BENCHMARK"
        const val AGGREGATION_ITERATIONS = 20_000
        const val REPORT_ITERATIONS = 10
    }
}
