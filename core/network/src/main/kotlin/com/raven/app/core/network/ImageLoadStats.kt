package com.raven.app.core.network

/** Aggregated rolling-window latency snapshot for real network image fetches (cache hits excluded). */
data class ImageLoadStatsSnapshot(
    val sampleCount: Int = 0,
    val averageMs: Long? = null,
    val failureCount: Int = 0,
)

/**
 * Tracks real network image fetch latency inside a sliding window (default 10 minutes).
 * Thread-safe and bounded in memory for runtime diagnostics display.
 */
class ImageLoadStats(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private data class Entry(val timestampMs: Long, val elapsedMs: Long, val succeeded: Boolean)

    private val lock = Any()
    private val entries = ArrayDeque<Entry>()

    fun record(elapsedMs: Long, succeeded: Boolean) {
        val now = clockMs()
        synchronized(lock) {
            pruneLocked(now)
            entries.addLast(Entry(now, elapsedMs.coerceAtLeast(0L), succeeded))
            while (entries.size > maxEntries) {
                entries.removeFirst()
            }
        }
    }

    fun snapshot(): ImageLoadStatsSnapshot {
        val now = clockMs()
        return synchronized(lock) {
            pruneLocked(now)
            if (entries.isEmpty()) return@synchronized ImageLoadStatsSnapshot()
            var okCount = 0
            var okTotalMs = 0L
            var failures = 0
            for (entry in entries) {
                if (entry.succeeded) {
                    okCount += 1
                    okTotalMs += entry.elapsedMs
                } else {
                    failures += 1
                }
            }
            ImageLoadStatsSnapshot(
                sampleCount = entries.size,
                averageMs = if (okCount > 0) okTotalMs / okCount else null,
                failureCount = failures,
            )
        }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (entries.isNotEmpty() && entries.first().timestampMs < cutoff) {
            entries.removeFirst()
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MS: Long = 10 * 60 * 1_000L
        private const val DEFAULT_MAX_ENTRIES: Int = 512
    }
}
