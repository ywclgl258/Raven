package com.raven.app.feature.player

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * 音声（ASMR）作品详情 + 播放页。
 *
 * 页面在主 Activity 导航栈内：首次进入保持待播浏览态（不自动起播），用户浏览元数据与音轨列表后
 * 显式点击播放或点选音轨再起播；离开本页去看漫画/写真/设置不销毁播放会话，由底部迷你控制栏接管；
 * 只有点开视频（PlayerActivity）才会中断播放。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioWorkScreen(
    viewModel: AudioWorkViewModel,
    onBack: () -> Unit,
    onOpenTag: (TagRef) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
    showDownloadOptions: Boolean = false,
) {
    val ui by viewModel.structuralUiState.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle(initialValue = null)
    val actions = remember(viewModel) { audioWorkActions(viewModel) }
    AudioQueuePlaybackEffects(
        onPlayPrimaryAction = viewModel::playPrimaryAction,
        onAdvanceQueue = { viewModel.advanceQueue(onOpenQueueItem) },
        ui = ui,
        queue = queue,
    )
    var activeSheet by rememberSaveable(ui.compositeKey) { mutableStateOf<AudioWorkSheet?>(null) }
    val downloads = viewModel.downloads
    val downloadTracks = remember(downloads, ui.detail) { downloads.options(ui.detail) }
    val chooseDownloadTrack = rememberAudioDownloadFolderPicker(downloads)
    AutoOpenDownloadSheetEffect(
        requested = showDownloadOptions,
        ui = ui,
        onOpen = { activeSheet = AudioWorkSheet.Downloads },
    )
    val snackbarHostState = remember { SnackbarHostState() }
    AudioWorkMessageEffect(viewModel, snackbarHostState)

    RavenWorkDetailScaffold(
        item = ui.detail?.item ?: ui.placeholderItem,
        onBack = onBack,
        actions = {
            AudioQueueNextAction(queue?.hasNext == true) { actions.transport.advanceQueue(onOpenQueueItem) }
        },
    ) { layout ->
        AudioWorkBody(
            actions = actions,
            onOpenTag = onOpenTag,
            onOpenAuthor = onOpenAuthor,
            onOpenMedia = onOpenMedia,
            ui = ui,
            playbackProgress = viewModel.playbackProgress,
            layout = layout,
            onOpenSheet = { activeSheet = it },
            canDownloadAudio = downloadTracks.isNotEmpty(),
        )
        RavenSnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter), bottomClearance = 12.dp)
    }

    AudioWorkSheetHost(
        activeSheet = activeSheet,
        ui = ui,
        actions = actions,
        queue = queue,
        downloadTracks = downloadTracks,
        downloads = downloads,
        canDownloadToLibrary = viewModel.canDownloadAudio,
        onChooseDownloadTrack = chooseDownloadTrack,
        onOpenSheet = { activeSheet = it },
        onDismiss = { activeSheet = null },
    )

    if (ui.lyricsOpen) {
        AudioLyricsDialog(
            ui = ui,
            playbackProgress = viewModel.playbackProgress,
            onSeek = viewModel::seekTo,
            onDismiss = viewModel::closeLyrics,
        )
    }
}

/** 队列有下一项时才显示跳转按钮，避免长期占用标题栏。 */
@Composable
private fun AudioQueueNextAction(hasNext: Boolean, onAdvance: () -> Unit) {
    if (!hasNext) return
    RavenIconButton(onClick = onAdvance, contentDescription = "播放队列下一项") {
        Icon(RavenIcons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(22.dp))
    }
}

/** 把 ViewModel 的一次性提示转成 Snackbar，离开页面即随组合销毁。 */
@Composable
private fun AudioWorkMessageEffect(viewModel: AudioWorkViewModel, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { message ->
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }
}

/** 外部请求下载选项时自动切到下载面板；同一作品只自动切一次。 */
@Composable
private fun AutoOpenDownloadSheetEffect(
    requested: Boolean,
    ui: AudioWorkUiState,
    onOpen: () -> Unit,
) {
    var opened by rememberSaveable(ui.compositeKey) { mutableStateOf(false) }
    LaunchedEffect(requested, ui.isLoading, ui.detail) {
        if (requested && !opened && !ui.isLoading && ui.detail != null) {
            opened = true
            onOpen()
        }
    }
}

@Composable
private fun AudioQueuePlaybackEffects(
    onPlayPrimaryAction: () -> Unit,
    onAdvanceQueue: () -> Unit,
    ui: AudioWorkUiState,
    queue: PlaybackQueueSession?,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var startedQueueWork by rememberSaveable(ui.route.queueToken, ui.route.mediaId) { mutableStateOf(false) }
    LaunchedEffect(queue?.token, ui.detail) {
        if (queue == null || queue.offlineOnly || ui.detail == null || startedQueueWork) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!startedQueueWork) {
                startedQueueWork = true
                if (!ui.isLoadedWorkActive) onPlayPrimaryAction()
            }
        }
    }
    LaunchedEffect(queue?.hasNext, ui.isLoadedWorkActive, ui.playback?.isEnded, ui.autoContinueQueue) {
        if (queue?.hasNext == true && ui.isLoadedWorkActive && ui.playback?.isEnded == true && ui.autoContinueQueue) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS)
                onAdvanceQueue()
            }
        }
    }
}
