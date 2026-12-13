package com.raven.app.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopBarStyle
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private val WIDE_AUDIO_BREAKPOINT = 600.dp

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
    AutoOpenDownloadSheetEffect(
        requested = showDownloadOptions,
        ui = ui,
        onOpen = { activeSheet = AudioWorkSheet.Downloads },
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val compactListState = rememberLazyListState()
    val wideLeftScrollState = rememberScrollState()
    val compactScrollFraction by rememberRavenTopBarScrollFraction(listState = compactListState)
    val scrollThresholdPx = with(density) { 72.dp.toPx() }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val measuredTopBarHeightDpState = remember { mutableStateOf(0.dp) }
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) measuredTopBarHeightDp else statusBarTop + 60.dp

    val effectiveAmbientTint = rememberAudioTint(ui)

    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { message ->
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    AudioWorkViewport(
        actions = actions,
        viewportActions = audioWorkViewportActions(onBack, onOpenSearch, onOpenMedia, onOpenQueueItem),
        viewportState = audioWorkViewportState(
            ui, queue, snackbarHostState, compactListState, wideLeftScrollState,
            scrollThresholdPx, topBarClearance, compactScrollFraction, effectiveAmbientTint, density,
        ),
        viewportChrome = audioWorkViewportChrome(
            activeSheetState, measuredTopBarHeightDpState, downloadTracks.isNotEmpty(),
        ),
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
        onOpenSheet = { activeSheet = it },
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
private fun AudioWorkViewport(
    actions: AudioWorkActions,
    viewportActions: AudioWorkViewportActions,
    viewportState: AudioWorkViewportState,
    viewportChrome: AudioWorkViewportChrome,
) {
    val ui = viewportState.ui
    val scrollThresholdPx = viewportState.scrollThresholdPx
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        AudioImmersiveBackdrop(tint = viewportState.effectiveAmbientTint)
        val isWide = maxWidth >= WIDE_AUDIO_BREAKPOINT
        val hasContentBody = !ui.isLoading && !(ui.loadError != null && ui.detail == null)
        val topBarFrostedFraction by remember(
            isWide,
            hasContentBody,
            viewportState.compactListState,
            viewportState.wideLeftScrollState,
            scrollThresholdPx,
        ) {
            derivedStateOf {
                when {
                    !hasContentBody -> 0f
                    isWide -> if (scrollThresholdPx > 0f) {
                        (viewportState.wideLeftScrollState.value.toFloat() / scrollThresholdPx).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    else -> viewportState.compactScrollFraction
                }
            }
        }

        AudioWorkBody(
            actions, viewportActions.onOpenSearch, viewportActions.onOpenMedia, ui,
            viewportState.compactListState, viewportState.wideLeftScrollState,
            viewportState.topBarClearance, viewportState.effectiveAmbientTint, isWide,
            viewportChrome.activeSheetState, viewportChrome.canDownloadAudio,
        )

        AudioWorkTopBar(
            actions, viewportActions.onBack, viewportActions.onOpenQueueItem, ui,
            viewportState.queue, viewportState.effectiveAmbientTint, topBarFrostedFraction,
            viewportState.density, viewportChrome.measuredTopBarHeightDpState,
        )

        AudioSnackbar(viewportState.snackbarHostState)
    }
}

private fun audioWorkViewportActions(
    onBack: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
): AudioWorkViewportActions = AudioWorkViewportActions(
    onBack = onBack,
    onOpenSearch = onOpenSearch,
    onOpenMedia = onOpenMedia,
    onOpenQueueItem = onOpenQueueItem,
)

private fun audioWorkViewportState(
    ui: AudioWorkUiState,
    queue: PlaybackQueueSession?,
    snackbarHostState: SnackbarHostState,
    compactListState: LazyListState,
    wideLeftScrollState: ScrollState,
    scrollThresholdPx: Float,
    topBarClearance: Dp,
    compactScrollFraction: Float,
    effectiveAmbientTint: Color?,
    density: Density,
): AudioWorkViewportState = AudioWorkViewportState(
    ui = ui,
    queue = queue,
    snackbarHostState = snackbarHostState,
    compactListState = compactListState,
    wideLeftScrollState = wideLeftScrollState,
    scrollThresholdPx = scrollThresholdPx,
    topBarClearance = topBarClearance,
    compactScrollFraction = compactScrollFraction,
    effectiveAmbientTint = effectiveAmbientTint,
    density = density,
)

private fun audioWorkViewportChrome(
    activeSheetState: MutableState<AudioWorkSheet?>,
    measuredTopBarHeightDpState: MutableState<Dp>,
    canDownloadAudio: Boolean,
): AudioWorkViewportChrome = AudioWorkViewportChrome(
    activeSheetState = activeSheetState,
    measuredTopBarHeightDpState = measuredTopBarHeightDpState,
    canDownloadAudio = canDownloadAudio,
)

@Composable
private fun rememberAudioTint(ui: AudioWorkUiState): Color? {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val coverUrl = ui.detail?.item?.coverUrl?.takeIf { it.isNotBlank() } ?: ui.route.coverUrl
    val extractedAmbientColor = rememberRavenCoverTint(coverUrl, ui.siteId)
    val animatedAmbientTint by animateColorAsState(
        targetValue = extractedAmbientColor ?: colors.crimson,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = RavenMotion.PUSH_TRANSITION_DURATION_MS),
        label = "audioWorkTopBarAmbientTint",
    )
    return animatedAmbientTint.takeIf { extractedAmbientColor != null }
}

/**
 * 音声详情页沉浸式流光背景：封面取色自上而下淡出至画布，叠一层低饱和环境光晕。
 * 减弱动效 / 降低透明度由 [ambientHeroGlow] 自行处理；无封面取色时仅保留画布底色。
 */
@Composable
private fun AudioImmersiveBackdrop(tint: Color?, modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    val backdropBrush = remember(tint, colors.canvas) {
        if (tint == null) {
            null
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    tint.copy(alpha = 0.32f),
                    tint.copy(alpha = 0.12f),
                    colors.canvas,
                ),
                endY = 1400f,
            )
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .then(if (backdropBrush != null) Modifier.background(backdropBrush) else Modifier)
            .then(
                if (tint != null) {
                    Modifier.ambientHeroGlow(tint = tint, alpha = 0.16f)
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
private fun BoxScope.AudioSnackbar(snackbarHostState: SnackbarHostState) {
    RavenSnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter),
        bottomClearance = 12.dp,
    )
}

@Composable
private fun BoxScope.AudioWorkTopBar(
    actions: AudioWorkActions,
    onBack: () -> Unit,
    onOpenQueueItem: (MediaItem, String) -> Unit,
    ui: AudioWorkUiState,
    queue: PlaybackQueueSession?,
    effectiveAmbientTint: Color?,
    topBarFrostedFraction: Float,
    density: Density,
    measuredTopBarHeightDpState: MutableState<Dp>,
) {
    val colors = LocalRavenColors.current
    var measuredTopBarHeightDp by measuredTopBarHeightDpState
    RavenTopBar(
        title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声" },
        style = RavenTopBarStyle(
            frostedFraction = topBarFrostedFraction,
            ambientTint = effectiveAmbientTint,
            ambientGlowAlpha = 0.12f,
        ),
        navigationIcon = {
            RavenBackAction(onClick = onBack)
        },
        actions = {
            if (queue?.hasNext == true) {
                RavenIconButton(onClick = { actions.transport.advanceQueue(onOpenQueueItem) }, contentDescription = "播放队列下一项") {
                    Icon(RavenIcons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
            if (ui.detail != null) {
                AudioWorkTopBarActions(ui = ui, onToggleFavorite = actions.library.toggleFavorite)
            }
        },
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { size ->
                if (size.height > 0) {
                    measuredTopBarHeightDp = with(density) { size.height.toDp() }
                }
            },
    )
}

@Composable
private fun AudioWorkTopBarActions(
    ui: AudioWorkUiState,
    onToggleFavorite: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val favoriteBurst = rememberRavenLikeBurst()
    RavenIconButton(
        onClick = {
            if (!ui.isFavorite) favoriteBurst?.play()
            onToggleFavorite()
        },
        contentDescription = if (ui.isFavorite) "取消收藏" else "收藏",
    ) {
        RavenMorphIcon(
            glyph = if (ui.isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
            contentDescription = null,
            tint = if (ui.isFavorite) colors.crimson else colors.inkPrimary,
            size = 22.dp,
            springPreset = MorphSpringPreset.BOUNCY,
            modifier = Modifier.ravenLikeBurst(favoriteBurst, colors.crimson),
        )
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
