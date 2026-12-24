package com.raven.app.core.media.download

import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.SiteException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Reproducible JVM benchmark for download failure classification. The classifier runs on the
 * download worker path, so regressions here directly affect retry latency and diagnostics.
 *
 * Opt-in only (`RAVEN_BENCHMARK=true`). Results land in `build/reports/raven-benchmarks`.
 */
class DownloadClassificationBenchmarkTest {

    @Before
    fun requireBenchmarkMode() {
        assumeTrue(System.getenv(BENCHMARK_ENV) == "true")
    }

    @Test
    fun classifyThroughput() {
        val cases = listOf(
            IOException("connection reset"),
            SocketTimeoutException("timeout"),
            SSLPeerUnverifiedException("peer"),
            SiteException.Network("network down"),
            SiteException.RateLimited(retryAfterSeconds = 5),
            SiteException.NotFound("missing"),
            SiteException.ParseError("structure changed"),
            SiteException.TlsError("handshake failed"),
            IllegalStateException("unknown"),
        )
        val categories = cases.map { case ->
            DownloadErrorClassifier.classify(case, DownloadStage.DOWNLOADING_PAGE, NOW_MS).category
        }
        require(categories[0] == DownloadErrorCategory.NETWORK)
        require(categories[4] == DownloadErrorCategory.RATE_LIMITED)
        require(categories[5] == DownloadErrorCategory.NOT_FOUND)
        require(categories[6] == DownloadErrorCategory.SOURCE_CHANGED)

        val elapsed = measure {
            repeat(CLASSIFY_ITERATIONS) { index ->
                DownloadErrorClassifier.classify(cases[index % cases.size], DownloadStage.DOWNLOADING_PAGE, NOW_MS)
            }
        }
        writeJson(
            "download-classification",
            linkedMapOf(
                "iterations" to CLASSIFY_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to (CLASSIFY_ITERATIONS.toDouble() * 1_000_000_000.0 / elapsed).toLong(),
                "cases" to cases.size,
            ),
        )
    }

    @Test
    fun retryBackoffAndRetryAfterThroughput() {
        val hugeRetryAfter = DownloadErrorClassifier.classify(
            SiteException.RateLimited(retryAfterSeconds = 120),
            DownloadStage.DOWNLOADING_PAGE,
            NOW_MS,
        )
        require(hugeRetryAfter.retryAtEpochMs != null) { "Retry-After deadline was dropped" }
        require(DownloadErrorClassifier.automaticDelayMs(hugeRetryAfter, NOW_MS) == null) {
            "long Retry-After must defer instead of blocking the worker"
        }

        val elapsed = measure {
            repeat(RETRY_ITERATIONS) { index ->
                val attempt = index % 4 + 1
                DownloadErrorClassifier.exponentialWaitMs(attempt)
                DownloadErrorClassifier.parseRetryAfterMs("${index % 300}", NOW_MS)
            }
        }
        val parsed = DownloadErrorClassifier.parseRetryAfterMs("60", NOW_MS)
        require(parsed == 60_000L) { "Retry-After seconds parsing regressed" }
        writeJson(
            "download-retry-policy",
            linkedMapOf(
                "iterations" to RETRY_ITERATIONS,
                "elapsedNs" to elapsed,
                "opsPerSecond" to (RETRY_ITERATIONS.toDouble() * 1_000_000_000.0 / elapsed).toLong(),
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
        const val CLASSIFY_ITERATIONS = 20_000
        const val RETRY_ITERATIONS = 50_000
        const val NOW_MS = 1_700_000_000_000L
    }
}
