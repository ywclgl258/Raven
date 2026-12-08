package com.raven.app.core.media.reader

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Reproducible JVM benchmark for reader memory behaviour: decode sampling budgets and the
 * [ReaderBuffer] prefetch/eviction window.
 *
 * Opt-in only (`RAVEN_BENCHMARK=true`). Results are written under
 * `build/reports/raven-benchmarks/` so before/after runs can be compared:
 *
 * `RAVEN_BENCHMARK=true ./gradlew :core:media:test --tests '*ReaderMemoryBenchmarkTest' --rerun-tasks`
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderMemoryBenchmarkTest {

    @Before
    fun requireBenchmarkMode() {
        assumeTrue(System.getenv(BENCHMARK_ENV) == "true")
    }

    @Test
    fun decodeSamplingByViewportBudget() {
        val deviceBudget = 4_000_000L
        val rows = mutableListOf<String>()
        var devicePixels = 0L
        var viewportPixels = 0L
        var improved = 0
        for (source in SOURCES) {
            for (viewport in VIEWPORTS) {
                val viewportBudget = (viewport.width.toLong() * viewport.height * ZOOM_HEADROOM).toLong()
                val effectiveBudget = minOf(deviceBudget, viewportBudget)
                val decodedAtDevice = decodedPixels(source.width, source.height, deviceBudget)
                val decodedAtViewport = decodedPixels(source.width, source.height, effectiveBudget)
                devicePixels += decodedAtDevice
                viewportPixels += decodedAtViewport
                if (decodedAtViewport < decodedAtDevice) improved++
                rows += "${source.width}x${source.height},${viewport.name},$deviceBudget," +
                    "$viewportBudget,$effectiveBudget,$decodedAtDevice,$decodedAtViewport"
            }
        }
        writeCsv("decode-sampling.csv", "source,viewport,deviceBudget,viewportBudget,effectiveBudget,decodedAtDevice,decodedAtViewport", rows)
        require(improved > 0) { "viewport budget never reduced decode pixels" }
        require(viewportPixels <= devicePixels) { "viewport budget increased decode pixels" }
        writeJson(
            "decode-sampling",
            linkedMapOf(
                "cases" to rows.size,
                "zoomHeadroom" to ZOOM_HEADROOM,
                "decodedPixelsAtDeviceBudget" to devicePixels,
                "decodedPixelsAtViewportBudget" to viewportPixels,
                "reductionPercent" to percentReduction(devicePixels, viewportPixels),
            ),
        )
    }

    @Test
    fun readerBufferEvictionThroughput() = runTest {
        val pageCount = 180
        val pageBytes = 2L * 1024L * 1024L
        // Deliberately smaller than the 5-page prefetch window so the eviction path runs on every step.
        val budget = 6L * 1024L * 1024L
        var maxLoaded = 0
        var maxOffscreen = 0L
        var totalLoaded = 0L
        val testScope = this

        val elapsedNs = measureSuspend {
            val buffer = ReaderBuffer<FakePage>(
                pageNumbers = (1..pageCount).toList(),
                scope = testScope,
                byteSizeOf = { page -> page.byteSize },
                aspectRatioOf = { 0.72f },
                offscreenBudgetBytes = budget,
                maxConcurrency = 4,
                loader = { number, _ -> FakePage(number, pageBytes) },
            )
            for (page in 1..pageCount) {
                buffer.updateWindow(page = page, visible = setOf(page))
                testScope.advanceUntilIdle()
                val snapshot = buffer.state.value
                maxLoaded = maxOf(maxLoaded, snapshot.pages.size)
                maxOffscreen = maxOf(maxOffscreen, snapshot.offscreenBytes)
                totalLoaded += snapshot.pages.size
            }
            buffer.close()
        }

        require(maxLoaded <= 12) { "reader buffer retained $maxLoaded pages" }
        require(maxOffscreen >= pageBytes) { "reader buffer loaded no offscreen pages" }
        require(maxOffscreen <= budget + 3L * pageBytes) { "offscreen bytes exceeded budget: $maxOffscreen" }
        writeJson(
            "reader-buffer-eviction",
            linkedMapOf(
                "pages" to pageCount,
                "pageBytes" to pageBytes,
                "offscreenBudget" to budget,
                "maxLoadedPages" to maxLoaded,
                "maxOffscreenBytes" to maxOffscreen,
                "totalLivePageSum" to totalLoaded,
                "elapsedNs" to elapsedNs,
                "stepsPerSecond" to (pageCount.toDouble() * 1_000_000_000.0 / elapsedNs).toLong(),
            ),
        )
    }

    @Test
    fun offscreenBudgetProfiles() {
        val profiles = listOf(
            Triple(false, 480, 599),
            Triple(false, 320, 600),
            Triple(false, 320, 840),
            Triple(true, 480, 599),
            Triple(true, 320, 600),
        )
        val rows = profiles.map { (lowRam, density, width) ->
            val bytes = ReaderBuffer.recommendedOffscreenBudgetBytes(lowRam, density, width)
            "$lowRam,$density,$width,${bytes / (1024L * 1024L)}"
        }
        writeCsv("offscreen-budget-profiles.csv", "lowRam,densityDpi,smallestWidthDp,budgetMb", rows)
        val lowRamBudget = ReaderBuffer.recommendedOffscreenBudgetBytes(true, 320, 600)
        val largeTabletBudget = ReaderBuffer.recommendedOffscreenBudgetBytes(false, 320, 840)
        require(lowRamBudget < largeTabletBudget) { "low-RAM budget should stay below tablet budget" }
        writeJson(
            "offscreen-budget-profiles",
            linkedMapOf(
                "profiles" to rows.size,
                "lowRamBudgetMb" to lowRamBudget / (1024L * 1024L),
                "highDensityTabletBudgetMb" to largeTabletBudget / (1024L * 1024L),
            ),
        )
    }

    private data class FakePage(val number: Int, val byteSize: Long)

    private data class Viewport(val name: String, val width: Int, val height: Int)

    private fun decodedPixels(width: Int, height: Int, maxPixels: Long): Long {
        val sample = ImageStructureValidator.computeInSampleSize(width, height, maxPixels)
        val sampledWidth = (width + sample - 1) / sample
        val sampledHeight = (height + sample - 1) / sample
        return sampledWidth.toLong() * sampledHeight.toLong()
    }

    private fun percentReduction(before: Long, after: Long): String {
        if (before <= 0L) return "0.0"
        val percent = (before - after) * 100.0 / before
        return String.format(java.util.Locale.ROOT, "%.1f", percent)
    }

    private suspend fun measureSuspend(block: suspend () -> Unit): Long {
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

    private fun writeCsv(name: String, header: String, rows: List<String>) {
        val directory = File("build/reports/raven-benchmarks").apply { mkdirs() }
        File(directory, name).writeText((listOf(header) + rows).joinToString("\n", postfix = "\n"))
    }

    private companion object {
        const val BENCHMARK_ENV = "RAVEN_BENCHMARK"
        const val ZOOM_HEADROOM = 2.0
        val SOURCES = listOf(Viewport("source-3x4k", 3000, 4000), Viewport("source-5x8k", 5000, 8000), Viewport("source-1x4k", 1080, 4000))
        val VIEWPORTS = listOf(Viewport("phone-720", 720, 1600), Viewport("phone-1080", 1080, 2340), Viewport("tablet-1600", 1600, 2560))
    }
}
