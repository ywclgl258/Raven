package com.raven.app.feature.player

import com.raven.app.core.media.playback.SeekPreviewController
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun PlayerMediaLoader.requestSeekPreviewFrame(positionMs: Long) {
    val controller = seekPreviewController ?: return
    if (!session.localState.value.ui.hasSeekPreview) return
    val requests = seekPreviewRequests ?: Channel<Long>(Channel.CONFLATED).also { channel ->
        seekPreviewRequests = channel
        seekPreviewJob = session.scope.launch {
            for (position in channel) {
                val frame = runCatchingCancellable {
                    controller.frameAt(
                        positionMs = position,
                        durationMs = progress.currentEffectiveDurationMs(),
                        vttUrl = session.localState.value.ui.detail?.seekPreviewVttUrl,
                    )
                }.getOrNull()
                currentCoroutineContext().ensureActive()
                _seekPreviewFrame.value = frame
            }
        }
    }
    requests.trySend(positionMs)
}

internal fun PlayerMediaLoader.clearSeekPreviewFrame() {
    seekPreviewJob?.cancel()
    seekPreviewJob = null
    seekPreviewRequests?.cancel()
    seekPreviewRequests = null
    _seekPreviewFrame.value = null
}

internal suspend fun PlayerMediaLoader.closeSeekPreview() {
    clearSeekPreviewFrame()
    val existing = seekPreviewController
    seekPreviewController = null
    session.localState.update { it.copy(ui = it.ui.copy(hasSeekPreview = false)) }
    if (existing != null) {
        withContext(NonCancellable) {
            runCatching { existing.close() }
        }
    }
}

/** Releases decoder/trackers when the ViewModel is cleared; persistence outlives the VM. */
internal fun PlayerMediaLoader.dispose() {
    metadataEnrichJob?.cancel()
    refreshStreamJob?.cancel()
    sourceRetryJob?.cancel()
    clearSeekPreviewFrame()
    val controller = seekPreviewController
    seekPreviewController = null
    if (controller != null) {
        session.backgroundScope.launch {
            withContext(NonCancellable) {
                runCatching { controller.close() }
            }
        }
    }
}

internal fun PlayerMediaLoader.attachSeekPreview(siteId: SiteId, vttUrl: String? = null) {
    val controller = runCatching { playback.openSeekPreview(siteId) }.getOrNull()
    seekPreviewController = controller
    session.localState.update {
        it.copy(ui = it.ui.copy(hasSeekPreview = controller != null && (controller.hasLocalDecoder || !vttUrl.isNullOrBlank())))
    }
}

internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
