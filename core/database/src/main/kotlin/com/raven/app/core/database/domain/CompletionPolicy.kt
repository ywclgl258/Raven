package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.WatchProgress

/**
 * Deterministic completion and resume thresholds for playback and gallery/comic reading.
 *
 * Video rules (aligned with proven R34V behavior):
 * - Short clips (`1ms..40_000ms`): completing requires reaching `durationMs` (or explicit `completed = true`),
 *   so a 20-second end-credits grace window never marks half of a short clip finished; resumable from `>= 1s`.
 * - Long videos (`> 40_000ms`): marked completed once `positionMs >= durationMs - 20_000ms` (or explicit
 *   `completed = true`); resumable when not completed and `positionMs >= 15s`.
 *
 * Audio records carry a `track:<index>` quality marker and store a track-relative position.
 * The recorder decides work completion. An unfinished track can resume after any progress,
 * including at the start of a later track.
 *
 * Reading rules:
 * - Started when `currentPage > 0` or `completed = true`.
 * - Completed when `completed = true` or (`totalPages > 0 && currentPage >= totalPages`).
 */
object CompletionPolicy {
    private const val PROGRESS_BATCH_SIZE = 50_000 // At most 24 bytes per row.

    const val SHORT_CLIP_MAX_DURATION_MS: Long = 40_000L
    const val LONG_VIDEO_END_GRACE_MS: Long = 20_000L
    const val SHORT_CLIP_RESUME_MIN_MS: Long = 1_000L
    const val LONG_VIDEO_RESUME_MIN_MS: Long = 15_000L

    fun isShortClip(durationMs: Long): Boolean = durationMs in 1L..SHORT_CLIP_MAX_DURATION_MS

    fun isWatchStarted(progress: WatchProgress): Boolean =
        progress.positionMs > 0L || progress.completed

    fun isWatchCompleted(progress: WatchProgress): Boolean =
        progress.completed || (progress.audioTrackMarker() == null && reachesVideoCompletionThreshold(progress))

    private fun reachesVideoCompletionThreshold(progress: WatchProgress): Boolean {
        val duration = progress.durationMs
        val position = progress.positionMs
        if (duration <= 0L || position <= 0L) return false
        return if (isShortClip(duration)) {
            position >= duration
        } else {
            position >= duration - LONG_VIDEO_END_GRACE_MS
        }
    }

    fun isWatchResumable(progress: WatchProgress): Boolean {
        if (progress.completed) return false
        val audioTrack = progress.audioTrackMarker()
        if (audioTrack != null) return progress.positionMs > 0L || audioTrack.any { it != '0' }
        if (reachesVideoCompletionThreshold(progress)) return false
        val threshold = if (isShortClip(progress.durationMs)) {
            SHORT_CLIP_RESUME_MIN_MS
        } else {
            LONG_VIDEO_RESUME_MIN_MS
        }
        return progress.positionMs >= threshold
    }

    internal fun watchKind(progress: WatchProgress): MediaKind =
        if (progress.audioTrackMarker() != null) MediaKind.AUDIO else MediaKind.VIDEO

    private fun WatchProgress.audioTrackMarker(): String? = quality?.takeIf { it.startsWith("track:") }
        ?.substringAfter(':')
        ?.takeIf { index -> index.isNotEmpty() && index.all { it in '0'..'9' } }

    private fun RustParsers.Packet.watch(progress: WatchProgress) {
        long(progress.positionMs)
        long(progress.durationMs)
        flag(progress.completed)
        flag(progress.audioTrackMarker() != null)
    }

    private fun RustParsers.Packet.reading(progress: ReadingProgress) {
        int(progress.currentPage)
        int(progress.totalPages)
        flag(progress.completed)
    }

    internal fun watchRows(rows: List<WatchProgress>): List<WatchProgress> {
        if (rows.isEmpty()) return emptyList()
        if (rows.size > PROGRESS_BATCH_SIZE) return rows.chunked(PROGRESS_BATCH_SIZE).flatMap(::watchRows)
        return checkNotNull(RustParsers.request(53, {
            int(rows.size)
            rows.forEach { watch(it) }
        }) {
            rows.map { it.copy(positionMs = long(), durationMs = long(), completed = flag()) }
        }) { "Rust watch progress (op 53) unavailable" }
    }

    internal fun readingRows(rows: List<ReadingProgress>): List<ReadingProgress> {
        if (rows.isEmpty()) return emptyList()
        if (rows.size > PROGRESS_BATCH_SIZE) return rows.chunked(PROGRESS_BATCH_SIZE).flatMap(::readingRows)
        return checkNotNull(RustParsers.request(54, {
            int(rows.size)
            rows.forEach { reading(it) }
        }) {
            rows.map { it.copy(currentPage = int(), totalPages = int(), completed = flag()) }
        }) { "Rust reading progress (op 54) unavailable" }
    }

    /** Stable indices into watches followed by readings. No URLs, titles or IDs cross JNI. */
    fun continueOrder(watches: List<WatchProgress>, readings: List<ReadingProgress>): IntArray {
        if (watches.isEmpty() && readings.isEmpty()) return IntArray(0)
        val packetBytes = 8L + 32L * watches.size + 24L * readings.size
        if (packetBytes > MAX_DATABASE_PACKET_BYTES) return kotlinContinueOrder(watches, readings)
        return checkNotNull(RustParsers.request(55, {
            int(watches.size)
            watches.forEach {
                watch(it)
                long(it.updatedAt)
            }
            int(readings.size)
            readings.forEach {
                reading(it)
                flag(it.seriesId != null)
                long(it.updatedAt)
            }
        }) {
            indices(watches.size + readings.size)
        }) { "Rust continue order (op 55) unavailable" }
    }

    internal fun kotlinContinueOrder(watches: List<WatchProgress>, readings: List<ReadingProgress>): IntArray {
        val video = watches.indices.filter { isWatchStarted(watches[it]) && !isWatchCompleted(watches[it]) }
        val books = readings.indices.filter {
            val row = readings[it]
            isReadingStarted(row) && (row.seriesId != null || !isReadingCompleted(row))
        }.map { it + watches.size }
        return (video + books).sortedByDescending { i ->
            if (i < watches.size) watches[i].updatedAt else readings[i - watches.size].updatedAt
        }.toIntArray()
    }

    fun resolveWatchProgress(progress: WatchProgress): WatchProgress =
        watchRows(listOf(progress)).single()

    internal fun normalizeWatch(progress: WatchProgress): WatchProgress {
        val safePosition = progress.positionMs.coerceAtLeast(0L)
        val safeDuration = progress.durationMs.coerceAtLeast(0L)
        val normalized = progress.copy(positionMs = safePosition, durationMs = safeDuration)
        return normalized.copy(completed = isWatchCompleted(normalized))
    }

    fun isReadingStarted(progress: ReadingProgress): Boolean =
        progress.currentPage > 0 || progress.completed

    fun isReadingCompleted(progress: ReadingProgress): Boolean =
        progress.completed || (progress.totalPages > 0 && progress.currentPage >= progress.totalPages)

    fun isReadingResumable(progress: ReadingProgress): Boolean =
        isReadingStarted(progress) && !isReadingCompleted(progress)

    fun resolveReadingProgress(progress: ReadingProgress): ReadingProgress =
        readingRows(listOf(progress)).single()

    internal fun normalizeReading(progress: ReadingProgress): ReadingProgress {
        val safeTotal = progress.totalPages.coerceAtLeast(0)
        val safePage = if (safeTotal > 0) {
            progress.currentPage.coerceIn(1, safeTotal)
        } else {
            progress.currentPage.coerceAtLeast(1)
        }
        val normalized = progress.copy(currentPage = safePage, totalPages = safeTotal)
        return normalized.copy(completed = isReadingCompleted(normalized))
    }
}
