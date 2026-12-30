package com.raven.app.core.media.playback

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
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
    private val generation: () -> Long,
    private val switchStream: (VideoStream, Boolean, String?) -> Unit,
) {
    private val attemptedUrls = LinkedHashSet<String>()
    private var pendingRefresh: RefreshAttempt? = null

    /** Invalidates an in-flight refresh on the playback thread and returns whether the quota was used. */
    fun invalidateRefresh(): Boolean {
        val decision = refreshAction("INVALIDATE") {
            flag(pendingRefresh != null)
            flag(state.value.hasRefreshedExpiredStream)
        }
        pendingRefresh = null
        return decision == RefreshAction.CONSUME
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
                if (!finishRefresh(attempt, freshStreams.isNotEmpty())) return@withContext false
                val selected = StreamSelector.refreshedOrNull(freshStreams, attempt.previous) ?: return@withContext false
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
                    finishRefresh(attempt, hasResult = false, cancelled = true)
                }
            }
            throw cancelled
        }
    }

    private fun beginRefresh(requestedGeneration: Long): RefreshAttempt? {
        val snapshot = state.value
        val decision = refreshAction("BEGIN") {
            long(generation())
            long(requestedGeneration)
            flag(snapshot.isOffline)
            flag(snapshot.isLocal)
            flag(snapshot.hasRefreshedExpiredStream)
            flag(snapshot.currentStream != null)
        }
        if (decision != RefreshAction.RESERVE) return null
        return RefreshAttempt(
            requestedGeneration, snapshot.siteId, snapshot.mediaId, checkNotNull(snapshot.currentStream),
        ).also {
            pendingRefresh = it
            state.update { current -> current.copy(hasRefreshedExpiredStream = true) }
        }
    }

    private fun finishRefresh(attempt: RefreshAttempt, hasResult: Boolean, cancelled: Boolean = false): Boolean {
        val current = state.value
        val decision = refreshAction("FINISH") {
            long(generation())
            long(attempt.generation)
            flag(pendingRefresh === attempt)
            flag(current.siteId == attempt.siteId)
            flag(current.mediaId == attempt.mediaId)
            flag(current.currentStream == attempt.previous)
            flag(cancelled)
            flag(hasResult)
        }
        if (decision == RefreshAction.IGNORE) return false
        pendingRefresh = null
        if (decision == RefreshAction.RELEASE) {
            state.update { it.copy(hasRefreshedExpiredStream = false) }
        }
        return decision == RefreshAction.APPLY
    }

    private enum class RefreshAction { IGNORE, RESERVE, RELEASE, CONSUME, APPLY }

    private fun refreshAction(event: String, write: RustParsers.Packet.() -> Unit): RefreshAction =
        checkNotNull(RustParsers.request(730, {
            text(event)
            write()
        }) { RefreshAction.valueOf(text()) }) { "Rust refresh policy unavailable for $event" }

    private class RefreshAttempt(
        val generation: Long,
        val siteId: SiteId?,
        val mediaId: String?,
        val previous: VideoStream,
    )
}
