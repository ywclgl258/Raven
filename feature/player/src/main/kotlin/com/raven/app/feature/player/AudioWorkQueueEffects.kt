package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.delay

@Composable
internal fun AudioQueuePlaybackEffects(
    viewModel: AudioWorkViewModel,
    ui: AudioWorkUiState,
    queue: PlaybackQueueSession?,
    onOpenQueueItem: (MediaItem, String) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var startedQueueWork by rememberSaveable(ui.route.queueToken, ui.route.mediaId) { mutableStateOf(false) }
    LaunchedEffect(queue?.token, ui.detail) {
        if (queue == null || queue.offlineOnly || ui.detail == null || startedQueueWork) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!startedQueueWork) {
                startedQueueWork = true
                if (!ui.isLoadedWorkActive) viewModel.playPrimaryAction()
            }
        }
    }
    LaunchedEffect(queue?.hasNext, ui.isLoadedWorkActive, ui.playback?.isEnded, ui.autoContinueQueue) {
        if (queue?.hasNext == true && ui.isLoadedWorkActive && ui.playback?.isEnded == true && ui.autoContinueQueue) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS)
                viewModel.advanceQueue(onOpenQueueItem)
            }
        }
    }
}
