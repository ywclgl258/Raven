package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class MirrorHostProbeResult(
    val host: String,
    val latencyMs: Long?,
    val weight: Double,
)

data class MirrorBenchmarkResult(
    val siteId: SiteId,
    val results: List<MirrorHostProbeResult>,
    val selectedHost: String?,
    val skippedDueToRevisionChange: Boolean,
)

/**
 * Latency-weighted mirror selector inspired by Kira's `recordNodeProbe`:
 * failed hosts keep [MIN_HOST_WEIGHT] (`0.01`) instead of dropping to `0.0` so they can
 * recover automatically after transient blips. [currentRevision] prevents stale background
 * benchmarks from overwriting a newer manual selection or reset.
 */
class MirrorLatencyWeightedSelector {
    private val lock = Any()
    private val weights = HashMap<String, Double>()
    private val revision = AtomicLong(0L)

    fun currentRevision(): Long = revision.get()

    fun bumpSelectionRevision(): Long = revision.incrementAndGet()

    fun recordProbe(host: String, latencyMs: Long?): Double {
        val key = host.trim().lowercase(Locale.ROOT)
        val weight = if (latencyMs == null || latencyMs <= 0L) {
            MIN_HOST_WEIGHT
        } else {
            1000.0 / latencyMs.toDouble()
        }
        synchronized(lock) { weights[key] = weight }
        return weight
    }

    fun weightOf(host: String): Double {
        val key = host.trim().lowercase(Locale.ROOT)
        return synchronized(lock) { weights[key] ?: DEFAULT_HOST_WEIGHT }
    }

    fun rankHosts(hosts: List<String>): List<String> =
        hosts.withIndex()
            .sortedWith(compareByDescending<IndexedValue<String>> { weightOf(it.value) }.thenBy { it.index })
            .map { it.value }

    fun pickWeighted(hosts: List<String>, randomUnit: Double): String {
        require(hosts.isNotEmpty()) { "hosts must not be empty" }
        val total = hosts.sumOf { weightOf(it) }
        if (total <= 0.0) return hosts.first()
        var target = randomUnit.coerceIn(0.0, 0.999999) * total
        for (host in hosts) {
            target -= weightOf(host)
            if (target <= 0.0) return host
        }
        return hosts.last()
    }

    companion object {
        const val MIN_HOST_WEIGHT: Double = 0.01
        const val DEFAULT_HOST_WEIGHT: Double = 1.0
    }
}
