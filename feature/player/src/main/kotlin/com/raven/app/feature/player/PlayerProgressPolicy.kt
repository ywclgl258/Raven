package com.raven.app.feature.player

import androidx.media3.common.Player
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Watch-progress ownership extracted from [PlayerViewModel]: resume-position policy, completion
 * judgement, throttled 5s persistence, and the final flush on background/clear.
 *
 * ExoPlayer may only be read from the application thread, so every snapshot is built on
 * [PlayerSessionState.dispatchers]`.main` before the write moves to IO (NonCancellable).
 */
internal class PlayerProgressPolicy(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val historyRepository: HistoryRepository,
    private val preferencesRepository: PreferencesRepository,
) {
    private val progressWrites = Mutex()
    private var lastSavedCompositeKey: String? = null
    private var lastSavedPositionMs: Long = -1L
    private var lastSavedCompleted: Boolean = false
    @Volatile
    private var readyMediaKey: String? = null
    @Volatile
    private var userSeekedMediaKey: String? = null

    /** Clears throttling markers when the player switches to a different media target. */
    fun reset() {
        lastSavedCompositeKey = null
        lastSavedPositionMs = -1L
        lastSavedCompleted = false
        readyMediaKey = null
        userSeekedMediaKey = null
    }

    fun markPlaybackReady(compositeKey: String) {
        readyMediaKey = compositeKey
    }

    fun markUserSeeked(compositeKey: String) {
        userSeekedMediaKey = compositeKey
    }

    suspend fun progressFor(siteId: SiteId, mediaId: String): WatchProgress? =
        runCatchingCancellable { historyRepository.getWatchProgress(siteId, mediaId) }.getOrNull()

    /** Completed (or nearly completed) entries restart from zero; see [CompletionPolicy]. */
    fun resumePositionOf(progress: WatchProgress?): Long =
        if (progress != null && CompletionPolicy.isWatchResumable(progress)) progress.positionMs else 0L

    /** Current live position, falling back to the engine snapshot when the direct read fails. */
    fun currentPlaybackPositionMs(): Long {
        val direct = runCatching { playback.currentPositionMs() }.getOrNull()
        val fallback = playback.state.value.positionMs
        return (direct ?: fallback).coerceAtLeast(0L)
    }

    fun currentEffectiveDurationMs(): Long =
        playback.state.value.durationMs.takeIf { it > 0L }
            ?: session.localState.value.ui.detail?.item?.durationSeconds?.takeIf { it > 0 }?.let { it * 1_000L }
            ?: 0L

    /** Binds service checkpoints to the item whose playback was handed off. */
    fun backgroundCheckpoint(): (Boolean) -> Unit {
        val target = session.activeTarget.value
        return { force ->
            if (target != null && session.activeTarget.value?.compositeKey == target.compositeKey) {
                persistAsync(target, force)
            }
        }
    }

    /** Captures progress on main before the service or lifecycle callback can release the engine. */
    fun persistAsync(target: PlayerLaunchArgs, force: Boolean = true) {
        if (session.latestAppSettings.value.isIncognitoForSite(target.siteId)) return
        val snapshot = buildSnapshot(target, force) ?: return
        session.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                writeSnapshot(target, snapshot)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w("Player", "Unable to save playback progress (${error.javaClass.simpleName})")
            }
        }
    }

    suspend fun flush(target: PlayerLaunchArgs) {
        persist(target, force = true)
    }

    suspend fun persist(target: PlayerLaunchArgs, force: Boolean) = withContext(session.dispatchers.main) {
        if (session.latestAppSettings.value.isIncognitoForSite(target.siteId)) return@withContext
        val snapshot = buildSnapshot(target, force) ?: return@withContext
        writeSnapshot(target, snapshot)
    }

    private suspend fun writeSnapshot(target: PlayerLaunchArgs, snapshot: WatchProgress) = progressWrites.withLock {
        val saved = withContext(NonCancellable + session.dispatchers.io) {
            // Confirm the persisted setting even if the ViewModel has yet to observe it.
            if (session.latestAppSettings.value.isIncognitoForSite(target.siteId) ||
                preferencesRepository.currentSettings().isIncognitoForSite(target.siteId)
            ) return@withContext false
            historyRepository.saveWatchProgress(snapshot)
            true
        }
        if (!saved) return@withLock
        withContext(session.dispatchers.main) {
            lastSavedCompositeKey = target.compositeKey
            lastSavedPositionMs = snapshot.positionMs
            lastSavedCompleted = snapshot.completed
        }
    }

    private fun buildSnapshot(target: PlayerLaunchArgs, force: Boolean): WatchProgress? {
        val engine = playback.state.value
        if (!engine.isInitialized) return null
        if (engine.siteId != target.siteId || engine.mediaId != target.mediaId) return null

        val local = session.localState.value
        val detail = local.ui.detail
        val rawPos = currentPlaybackPositionMs()
        val durationMs = engine.durationMs.takeIf { it > 0L }
            ?: detail?.item?.durationSeconds?.takeIf { it > 0 }?.let { it * 1_000L }
            ?: 0L
        val completed = engine.isEnded
        val effectivePos = if (completed && durationMs > 0L) durationMs else rawPos

        if (!completed && effectivePos <= 0L) {
            if (!force) return null
            val key = target.compositeKey
            val userSeeked = userSeekedMediaKey == key
            val reachedReady = engine.playbackState == Player.STATE_READY ||
                engine.isVideoFrameReady ||
                engine.isPlaying ||
                readyMediaKey == key
            // P0-13: Never overwrite an existing resume point with 0ms before playback actually
            // reaches STATE_READY / renders a frame or the user explicitly scrubbed to 0ms.
            if (!reachedReady && !userSeeked) return null
            val resumedFromMs = local.ui.resumedFromMs
            if (resumedFromMs != null && resumedFromMs > 0L && !userSeeked &&
                !engine.isVideoFrameReady && !engine.isPlaying
            ) {
                return null
            }
        }
        if (!force &&
            !completed &&
            lastSavedCompositeKey == target.compositeKey &&
            lastSavedCompleted == completed &&
            abs(effectivePos - lastSavedPositionMs) < PlayerViewModel.PROGRESS_SAVE_DELTA_MS
        ) {
            return null
        }

        val title = detail?.item?.title?.takeIf { it.isNotBlank() }
            ?: target.title.ifBlank { target.mediaId }
        val coverUrl = detail?.item?.coverUrl?.takeIf { it.isNotBlank() } ?: target.coverUrl
        val url = detail?.item?.url?.takeIf { it.isNotBlank() } ?: target.url

        return WatchProgress(
            siteId = target.siteId,
            mediaId = target.mediaId,
            url = url,
            title = title,
            coverUrl = coverUrl,
            positionMs = effectivePos,
            durationMs = durationMs,
            updatedAt = session.clockMs(),
            completed = completed,
            quality = engine.currentStream?.quality?.ifBlank { engine.currentStream?.label },
        )
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
}
