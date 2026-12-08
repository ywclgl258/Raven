package com.raven.app.feature.player

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.flow.collectLatest

internal val WIDE_AUDIO_BREAKPOINT = 600.dp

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
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
    showDownloadOptions: Boolean = false,
) {
    val density = LocalDensity.current
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle(initialValue = null)
    val actions = remember(viewModel) { audioWorkActions(viewModel) }
    AudioQueuePlaybackEffects(
        onPlayPrimaryAction = viewModel::playPrimaryAction,
        onAdvanceQueue = { viewModel.advanceQueue(onOpenQueueItem) },
        ui = ui,
        queue = queue,
    )
    val activeSheetState = rememberSaveable(ui.compositeKey) { mutableStateOf<AudioWorkSheet?>(null) }
    var activeSheet by activeSheetState
    val downloads = viewModel.downloads
    val downloadTracks = remember(downloads, ui.detail) { downloads.options(ui.detail) }
    val chooseDownloadTrack = rememberAudioDownloadFolderPicker(downloads)
    var downloadOptionsShown by rememberSaveable(ui.compositeKey) { mutableStateOf(false) }
    LaunchedEffect(showDownloadOptions, ui.isLoading, ui.detail) {
        if (showDownloadOptions && !downloadOptionsShown && !ui.isLoading && ui.detail != null) {
            downloadOptionsShown = true
            activeSheet = AudioWorkSheet.Downloads
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val compactListState = rememberLazyListState()
    val wideLeftScrollState = rememberScrollState()
    val compactScrollFraction by rememberRavenTopBarScrollFraction(listState = compactListState)
    val scrollThresholdPx = with(density) { 72.dp.toPx() }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val measuredTopBarHeightDpState = remember { mutableStateOf(0.dp) }
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }

    val effectiveAmbientTint = rememberAudioTint(ui)
    val dlsiteCodeState = rememberSaveable(ui.compositeKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { message ->
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    AudioWorkViewport(
        actions, onBack, onOpenSearch, onOpenMedia, onOpenQueueItem, ui, queue,
        snackbarHostState, compactListState, wideLeftScrollState, compactScrollFraction,
        scrollThresholdPx, topBarClearance, effectiveAmbientTint, density,
        activeSheetState, measuredTopBarHeightDpState,
        canDownloadAudio = downloadTracks.isNotEmpty(),
        dlsiteCodeState = dlsiteCodeState,
    )

    AudioWorkSheetHost(
        activeSheet = activeSheet,
        ui = ui,
        actions = actions,
        queue = queue,
        downloadTracks = downloadTracks,
        downloads = downloads,
        canDownloadToLibrary = viewModel.canDownloadAudio,
        onChooseDownloadTrack = chooseDownloadTrack,
        onOpenQueueEdit = { activeSheet = AudioWorkSheet.QueueEdit },
        onDismiss = { activeSheet = null },
    )

    if (ui.lyricsOpen) {
        AudioLyricsDialog(
            ui = ui,
            onSeek = viewModel::seekTo,
            onDismiss = viewModel::closeLyrics,
        )
    }
}
