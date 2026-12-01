package com.raven.app.core.media.playback

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The playback controller feeds this on its main thread, including a final snapshot before stop or switch. */
internal class AudioProgressRecorder(
    scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val save: suspend (WatchProgress) -> Unit,
) {
    private val pending = Channel<WatchProgress>(Channel.UNLIMITED)
    private var last: AudioPlaybackState? = null

    init {
        scope.launch(io) {
            for (progress in pending) {
                try {
                    save(progress)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    RavenLog.w("AudioProgressRecorder", "Unable to save listening progress")
                }
            }
        }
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
        pending.trySend(
            WatchProgress(
                siteId = state.siteId,
                mediaId = state.mediaId,
                url = state.workUrl,
                title = state.title,
                coverUrl = state.coverUrl,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                completed = completed,
                quality = "track:${state.currentTrackIndex}",
                updatedAt = System.currentTimeMillis(),
            ),
        )
        last = state
    }
}
