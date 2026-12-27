package com.raven.app.feature.player

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.content.ClipData
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.playback.AudioSleepTimerState
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal val LocalAudioSleepTimerState = staticCompositionLocalOf<StateFlow<AudioSleepTimerState>?> { null }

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
    onOpenTagSearch: (TagRef, Boolean) -> Unit = { tag, _ -> onOpenTag(tag) },
    onOpenAuthorSearch: (AuthorRef, Boolean) -> Unit = { author, _ -> onOpenAuthor(author) },
) {
    val ui by viewModel.structuralUiState.collectAsStateWithLifecycle()
    if (ui.offlineCopyDeleted) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val queue by viewModel.queue.collectAsStateWithLifecycle(initialValue = null)
    val actions = remember(viewModel) { audioWorkActions(viewModel) }
    AudioQueuePlaybackEffects(
        onPlayPrimaryAction = viewModel::playPrimaryAction,
        onAdvanceQueue = { viewModel.advanceQueue(onOpenQueueItem) },
        ui = ui,
        queue = queue,
    )
    var activeSheet by rememberSaveable(ui.compositeKey) { mutableStateOf<AudioWorkSheet?>(null) }
    var longPressedAuthor by remember(ui.compositeKey) { mutableStateOf<AuthorRef?>(null) }
    var longPressedTag by remember(ui.compositeKey) { mutableStateOf<TagRef?>(null) }
    val clipboard = LocalClipboard.current
    val snackbarScope = rememberCoroutineScope()
    val downloads = viewModel.downloads
    val downloadTracks = remember(downloads, ui.detail) { downloads.options(ui.detail) }
    val chooseDownloadTrack = rememberAudioDownloadFolderPicker(downloads)
    AutoOpenDownloadSheetEffect(
        requested = showDownloadOptions,
        ui = ui,
        onOpen = { activeSheet = AudioWorkSheet.Downloads },
    )
    val snackbarHostState = remember { SnackbarHostState() }
    AudioWorkMessageEffect(viewModel.messages, snackbarHostState)

    RavenWorkDetailScaffold(
        item = ui.detail?.item ?: ui.placeholderItem,
        onBack = onBack,
        actions = {
            AudioQueueNextAction(queue?.hasNext == true) { actions.transport.advanceQueue(onOpenQueueItem) }
        },
    ) { layout ->
        CompositionLocalProvider(LocalAudioSleepTimerState provides viewModel.sleepTimerState) {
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
                onLongPressTag = { longPressedTag = it },
                onLongPressAuthor = { longPressedAuthor = it },
            )
        }
        RavenSnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter), bottomClearance = 12.dp)
    }

    val activeAuthor = longPressedAuthor
    if (activeAuthor != null) {
        PlayerAuthorActionsSheet(
            author = activeAuthor,
            onDismiss = { longPressedAuthor = null },
            onCopyAuthorName = { text ->
                longPressedAuthor = null
                snackbarScope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText("raven", text).toClipEntry())
                    snackbarHostState.showSnackbar("已复制作者名「$text」")
                }
            },
            onOpenAuthorFeed = {
                longPressedAuthor = null
                onOpenAuthor(activeAuthor)
            },
            onCrossSiteSearch = {
                longPressedAuthor = null
                onOpenAuthorSearch(activeAuthor, true)
            },
        )
    }

    val activeTag = longPressedTag
    if (activeTag != null) {
        val display = audioTagDisplayLabel(activeTag)
        val copyText = display.trim().ifBlank { activeTag.label.trim() }.ifBlank { activeTag.slug.trim() }
        RavenBottomSheet(
            onDismissRequest = { longPressedTag = null },
            title = display.ifBlank { activeTag.slug },
            subtitle = activeTag.slug.takeIf { it != display && it.isNotBlank() },
            modifier = Modifier.testTag("audio_tag_action_sheet"),
        ) {
            RavenSheetContentColumn {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "复制标签",
                        subtitle = "复制「$copyText」到剪贴板",
                        icon = RavenIcons.Outlined.ContentCopy,
                        enabled = copyText.isNotBlank(),
                        onClick = {
                            longPressedTag = null
                            snackbarScope.launch {
                                clipboard.setClipEntry(ClipData.newPlainText("raven", copyText).toClipEntry())
                                snackbarHostState.showSnackbar("已复制标签名「$copyText」")
                            }
                        },
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "本站查看该标签作品",
                        icon = RavenIcons.Outlined.Tag,
                        showChevron = true,
                        onClick = {
                            longPressedTag = null
                            onOpenTag(activeTag)
                        },
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "跨站搜索该标签",
                        subtitle = "在全部可搜索站点中查找该标签作品",
                        icon = RavenIcons.Outlined.TravelExplore,
                        showChevron = true,
                        onClick = {
                            longPressedTag = null
                            onOpenTagSearch(activeTag, true)
                        },
                    )
                }
            }
        }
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
        sleepTimerState = viewModel.sleepTimerState,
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
private fun AudioWorkMessageEffect(messages: Flow<String>, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(messages, snackbarHostState) {
        messages.collectLatest { message ->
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
