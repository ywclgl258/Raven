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

    fun project(siteId: SiteId, mediaId: String, sample: AudioPlaybackSample): AudioTick {
        val previous = last?.takeIf { it.siteId == siteId && it.mediaId == mediaId }
        return sample.native(previous) ?: sample.local(previous)
    }

    fun enqueue(state: AudioPlaybackState, action: AudioHistoryAction) {
        if (action == AudioHistoryAction.SKIP) return
        val progress = WatchProgress(
            siteId = state.siteId,
            mediaId = state.mediaId,
            url = state.workUrl,
            title = state.historyTitle(),
            coverUrl = state.coverUrl,
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            completed = action == AudioHistoryAction.COMPLETE,
            quality = "track:${state.currentTrackIndex}",
            updatedAt = System.currentTimeMillis(),
        )
        // History stores one resume position per work. Keep only the newest pending position for it.
        synchronized(pending) { pending[state.siteId to state.mediaId] = progress }
        if (pendingChanged.trySend(Unit).isSuccess) last = state
    }
}
