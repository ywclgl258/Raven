package com.raven.app.core.media.playback

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Tracks decoder fallbacks and one refresh of an expired URL per video. */
internal class PlayerStreamRecovery(
    private val state: MutableStateFlow<PlayerEngineState>,
    private val dispatchers: AppDispatchers,
    private val linkSpeedEstimator: LinkSpeedEstimator,
    private val generation: () -> Long,
    private val switchStream: (VideoStream, Boolean, String?) -> Unit,
) {
    private val attemptedUrls = LinkedHashSet<String>()
    private var pendingRefresh: RefreshAttempt? = null

    /** Invalidates an in-flight refresh on the playback thread and returns whether the quota was used. */
    fun invalidateRefresh(): Boolean {
        val used = pendingRefresh == null && state.value.hasRefreshedExpiredStream
        pendingRefresh = null
        return used
    }

    fun reset() = attemptedUrls.clear()

    fun recordSelection(stream: VideoStream) {
        attemptedUrls.add(stream.url)
    }

    fun tryCompatibleStream(reason: String): Boolean {
        val snapshot = state.value
        if (snapshot.isOffline || snapshot.isLocal) return false
        val current = snapshot.currentStream ?: return false
        recordSelection(current)
        val fallback = chooseSameTierFallbackStream(snapshot.availableStreams, current, attemptedUrls) ?: return false
        recordSelection(fallback)
        RavenLog.w("Player", "Switching to a same-tier compatible video stream")
        switchStream(fallback, true, "$reason，已自动切换同清晰度备用源")
        return true
    }

    fun suggestLowerStream(reason: String): Boolean {
        val snapshot = state.value
        if (snapshot.isOffline || snapshot.isLocal) return false
        val current = snapshot.currentStream ?: return false
        recordSelection(current)
        val lower = chooseLowerFallbackStream(snapshot.availableStreams, current, attemptedUrls) ?: return false
        state.update { it.copy(pendingDowngrade = PendingQualityDowngrade(lower, reason)) }
        return true
    }

    suspend fun refresh(refresher: suspend () -> List<VideoStream>): Boolean {
        val requestedGeneration = generation()
        var ownedAttempt: RefreshAttempt? = null
        return try {
            val attempt = withContext(dispatchers.main) {
                // The caller can be cancelled before receiving the reservation from main.
                beginRefresh(requestedGeneration)?.also { ownedAttempt = it }
            } ?: return false
            if (generation() != requestedGeneration) return false
            val freshStreams = tryMediaOperation("Player", "Could not refresh expired video stream") { refresher() }.orEmpty()
            withContext(dispatchers.main) {
                if (!finishRefresh(attempt) || freshStreams.isEmpty()) return@withContext false
                val selected = StreamSelector.afterRefresh(freshStreams, attempt.previous, linkSpeedEstimator.estimateKbps())
                val withSubtitles = selected.copy(
                    subtitles = selected.subtitles.ifEmpty { attempt.previous.subtitles },
                )
                state.update { it.copy(availableStreams = freshStreams) }
                switchStream(withSubtitles, true, "播放地址已自动刷新")
                true
            }
        } catch (cancelled: CancellationException) {
            ownedAttempt?.let { attempt ->
                withContext(NonCancellable + dispatchers.main) {
                    if (finishRefresh(attempt)) state.update { it.copy(hasRefreshedExpiredStream = false) }
                }
            }
            throw cancelled
        }
    }

    private fun beginRefresh(requestedGeneration: Long): RefreshAttempt? {
        if (generation() != requestedGeneration) return null
        val snapshot = state.value
        if (snapshot.isOffline || snapshot.isLocal || snapshot.hasRefreshedExpiredStream) return null
        val previous = snapshot.currentStream ?: return null
        return RefreshAttempt(requestedGeneration, snapshot.siteId, snapshot.mediaId, previous).also {
            pendingRefresh = it
            state.update { current -> current.copy(hasRefreshedExpiredStream = true) }
        }
    }

    private fun finishRefresh(attempt: RefreshAttempt): Boolean {
        if (pendingRefresh !== attempt || generation() != attempt.generation) return false
        val current = state.value
        if (current.siteId != attempt.siteId || current.mediaId != attempt.mediaId) return false
        pendingRefresh = null
        // A manual selection made during the request supersedes this response.
        if (current.currentStream != attempt.previous) {
            state.update { it.copy(hasRefreshedExpiredStream = false) }
            return false
        }
        return true
    }

    private class RefreshAttempt(
        val generation: Long,
        val siteId: SiteId?,
        val mediaId: String?,
        val previous: VideoStream,
    )
}
