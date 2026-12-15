package com.raven.app.core.media.playback

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The playback controller feeds this on its main thread, including a final snapshot before stop or switch. */
internal class AudioProgressRecorder(
    scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val save: suspend (WatchProgress) -> Unit,
) {
    private val pending = linkedMapOf<Pair<SiteId, String>, WatchProgress>()
    private val pendingChanged = Channel<Unit>(Channel.CONFLATED)
    private var last: AudioPlaybackState? = null

    init {
        scope.launch(io) {
            for (signal in pendingChanged) {
                while (isActive) {
                    val progress = takeNextProgress() ?: break
                    try {
                        save(progress)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        RavenLog.w("AudioProgressRecorder", "Unable to save listening progress", error)
                    }
                }
            }
        }
    }

    private fun takeNextProgress(): WatchProgress? = synchronized(pending) {
        val iterator = pending.values.iterator()
        if (iterator.hasNext()) iterator.next().also { iterator.remove() } else null
    }

    // The second display line keeps the folder with the track, without changing the indexed track marker.
    private fun AudioPlaybackState.historyTitle(): String {
        val label = trackLabels.getOrNull(currentTrackIndex)?.trim()
            ?.takeIf { it.isNotEmpty() && "://" !in it && it != title } ?: return title
        return title.lineSequence().joinToString(" ") + "\n" + label.lineSequence().joinToString(" ").take(240)
    }

    fun record(state: AudioPlaybackState, force: Boolean = false) {
        if (state.currentTrackIndex == 0 && state.positionMs <= 0) return
        val previous = last
        if (!force && previous?.compositeKey == state.compositeKey &&
            previous.currentTrackIndex == state.currentTrackIndex && previous.durationMs == state.durationMs
        ) {
            if (previous.positionMs == state.positionMs ||
                (state.isPlaying && abs(previous.positionMs - state.positionMs) < 3_000L)
            ) return
        }
        val completed = state.currentTrackIndex >= state.trackLabels.lastIndex && state.durationMs > 0L &&
            state.positionMs >= (state.durationMs * 0.95).toLong()
        val progress = WatchProgress(
            siteId = state.siteId,
            mediaId = state.mediaId,
            url = state.workUrl,
            title = state.historyTitle(),
            coverUrl = state.coverUrl,
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            completed = completed,
            quality = "track:${state.currentTrackIndex}",
            updatedAt = System.currentTimeMillis(),
        )
        // History stores one resume position per work. Keep only the newest pending position for it.
        synchronized(pending) { pending[state.siteId to state.mediaId] = progress }
        pendingChanged.trySend(Unit)
        last = state
    }
}
