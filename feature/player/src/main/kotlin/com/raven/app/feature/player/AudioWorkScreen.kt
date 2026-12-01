package com.raven.app.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.designsystem.theme.extractAmbientCoverColor
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val WIDE_AUDIO_BREAKPOINT = 600.dp

private enum class AudioWorkSheet {
    Playlist,
    SleepTimer,
    Speed,
    ShelfPicker,
}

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
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val density = LocalDensity.current
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle(initialValue = null)
    AudioQueuePlaybackEffects(viewModel, ui, queue, onOpenQueueItem)
    var activeSheet by remember { mutableStateOf<AudioWorkSheet?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val compactListState = rememberLazyListState()
    val wideLeftScrollState = rememberScrollState()
    val compactScrollFraction by rememberRavenTopBarScrollFraction(listState = compactListState)
    val scrollThresholdPx = with(density) { 72.dp.toPx() }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var measuredTopBarHeightDp by remember { mutableStateOf(0.dp) }
    val topBarClearance = if (measuredTopBarHeightDp > 0.dp) {
        measuredTopBarHeightDp
    } else {
        statusBarTop + 60.dp
    }

    val coverUrl = ui.detail?.item?.coverUrl?.takeIf { it.isNotBlank() } ?: ui.route.coverUrl
    val extractedAmbientColor = rememberAudioCoverAmbientColor(
        coverUrl = coverUrl,
        siteId = ui.siteId,
        fallback = colors.crimson,
    )
    val animatedAmbientTint by animateColorAsState(
        targetValue = extractedAmbientColor ?: colors.crimson,
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 320),
        label = "audioWorkTopBarAmbientTint",
    )
    val effectiveAmbientTint = if (extractedAmbientColor != null) animatedAmbientTint else null

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        val isWide = maxWidth >= WIDE_AUDIO_BREAKPOINT
        val hasContentBody = !ui.isLoading && !(ui.loadError != null && ui.detail == null)
        val topBarFrostedFraction by remember(
            isWide,
            hasContentBody,
            compactListState,
            wideLeftScrollState,
            scrollThresholdPx,
        ) {
            derivedStateOf {
                when {
                    !hasContentBody -> 0f
                    isWide -> if (scrollThresholdPx > 0f) {
                        (wideLeftScrollState.value.toFloat() / scrollThresholdPx).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    else -> compactScrollFraction
                }
            }
        }

        when {
            ui.isLoading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topBarClearance),
                contentAlignment = Alignment.Center,
            ) {
                RavenCircularProgress(color = colors.crimson)
            }
            ui.loadError != null && ui.detail == null -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topBarClearance),
            ) {
                AudioWorkErrorPane(
                    message = ui.loadError.orEmpty(),
                    onRetry = viewModel::reload,
                )
            }
            else -> Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val tagClickHandler: (TagRef) -> Unit = { tag ->
                        onOpenSearch(tag.slug.ifBlank { tag.label })
                    }
                    if (isWide) {
                        AudioWorkWideBody(
                            ui = ui,
                            leftScrollState = wideLeftScrollState,
                            topContentInset = topBarClearance,
                            ambientTint = effectiveAmbientTint,
                            onPrimaryPlayPause = viewModel::playPrimaryAction,
                            onRestartFromBeginning = viewModel::restartFromBeginning,
                            onSelectTrack = viewModel::selectTrack,
                            onSearchQuery = onOpenSearch,
                            onTagClick = tagClickHandler,
                            onOpenMedia = onOpenMedia,
                        )
                    } else {
                        AudioWorkCompactBody(
                            ui = ui,
                            listState = compactListState,
                            topContentInset = topBarClearance,
                            ambientTint = effectiveAmbientTint,
                            onPrimaryPlayPause = viewModel::playPrimaryAction,
                            onRestartFromBeginning = viewModel::restartFromBeginning,
                            onSelectTrack = viewModel::selectTrack,
                            onSearchQuery = onOpenSearch,
                            onTagClick = tagClickHandler,
                            onOpenMedia = onOpenMedia,
                        )
                    }
                }
                AudioPlaybackPanel(
                    ui = ui,
                    onPrimaryPlayPause = viewModel::playPrimaryAction,
                    onSeekTo = viewModel::seekTo,
                    onSeekBy = viewModel::seekBy,
                    onPrevTrack = viewModel::skipToPreviousTrack,
                    onNextTrack = viewModel::skipToNextTrack,
                    onCycleRepeatMode = viewModel::cycleRepeatMode,
                    onOpenSpeedSheet = { activeSheet = AudioWorkSheet.Speed },
                    onOpenSleepTimerSheet = { activeSheet = AudioWorkSheet.SleepTimer },
                    onOpenPlaylist = { activeSheet = AudioWorkSheet.Playlist },
                    onRetryPlayback = viewModel::retryPlayback,
                )
            }
        }

        RavenTopBar(
            title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声" },
            frostedFraction = topBarFrostedFraction,
            ambientTint = effectiveAmbientTint,
            ambientGlowAlpha = 0.12f,
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = RavenIcons.AutoMirrored.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.inkPrimary,
                    )
                }
            },
            actions = {
                if (queue?.hasNext == true) {
                    IconButton(onClick = { viewModel.advanceQueue(onOpenQueueItem) }) {
                        Icon(RavenIcons.Filled.SkipNext, contentDescription = "播放队列下一项")
                    }
                }
                AudioWorkTopBarActions(
                    ui = ui,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onOpenShelfPicker = { activeSheet = AudioWorkSheet.ShelfPicker },
                    onStopPlayback = viewModel::stopPlayback,
                    onOpenPlaylist = { activeSheet = AudioWorkSheet.Playlist },
                )
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        measuredTopBarHeightDp = with(density) { size.height.toDp() }
                    }
                },
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RavenShapes.CardShape,
                containerColor = colors.surface2,
                contentColor = colors.inkPrimary,
                actionColor = colors.crimson,
            )
        }
    }

    AudioWorkSheetHost(
        activeSheet = activeSheet,
        ui = ui,
        viewModel = viewModel,
        onDismiss = { activeSheet = null },
    )
}

@Composable
private fun AudioQueuePlaybackEffects(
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

/**
 * Samples a small cover bitmap off the main thread and extracts the ambient hero tint.
 * Returns `null` until a colour is available (blank cover, load failure, or still sampling).
 */
@Composable
private fun rememberAudioCoverAmbientColor(
    coverUrl: String,
    siteId: SiteId,
    fallback: Color,
): Color? {
    val platformContext = LocalPlatformContext.current
    val imageDecorator = LocalRavenImageRequestDecorator.current
    var extractedAmbientColor by remember(coverUrl, siteId) { mutableStateOf<Color?>(null) }
    LaunchedEffect(coverUrl, siteId, platformContext, imageDecorator) {
        if (coverUrl.isBlank()) {
            extractedAmbientColor = null
            return@LaunchedEffect
        }
        val sampled = try {
            withContext(Dispatchers.IO) {
                val builder = ImageRequest.Builder(platformContext)
                    .data(coverUrl)
                    .size(64, 64)
                    .allowHardware(false)
                val request = imageDecorator(builder, siteId).build()
                val result = SingletonImageLoader.get(platformContext).execute(request)
                if (result is SuccessResult) {
                    val bmp = runCatching { result.image.toBitmap() }.getOrNull()
                    withContext(Dispatchers.Default) {
                        extractAmbientCoverColor(bmp, fallback = fallback)
                    }
                } else {
                    null
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        extractedAmbientColor = sampled
    }
    return extractedAmbientColor
}

@Composable
private fun AudioWorkTopBarActions(
    ui: AudioWorkUiState,
    onToggleFavorite: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onStopPlayback: () -> Unit,
    onOpenPlaylist: () -> Unit,
) {
    val colors = LocalRavenColors.current
    IconButton(onClick = onToggleFavorite) {
        RavenMorphIcon(
            glyph = if (ui.isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
            contentDescription = if (ui.isFavorite) "取消收藏" else "收藏",
            tint = if (ui.isFavorite) colors.crimson else colors.inkPrimary,
            size = 20.dp,
            springPreset = MorphSpringPreset.BOUNCY,
        )
    }
    IconButton(onClick = onOpenShelfPicker) {
        Icon(
            imageVector = if (ui.containingShelfIds.isNotEmpty()) {
                RavenIcons.Filled.CollectionsBookmark
            } else {
                RavenIcons.Outlined.CollectionsBookmark
            },
            contentDescription = "加入片单",
            tint = if (ui.containingShelfIds.isNotEmpty()) colors.crimson else colors.inkPrimary,
        )
    }
    if (ui.isLoadedWorkActive) {
        IconButton(onClick = onStopPlayback) {
            Icon(
                imageVector = RavenIcons.Filled.StopCircle,
                contentDescription = "停止音声播放",
                tint = colors.inkSecondary,
            )
        }
    }
    if (ui.tracks.isNotEmpty()) {
        IconButton(onClick = onOpenPlaylist) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.QueueMusic,
                contentDescription = "打开播放列表",
                tint = colors.inkPrimary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioWorkSheetHost(
    activeSheet: AudioWorkSheet?,
    ui: AudioWorkUiState,
    viewModel: AudioWorkViewModel,
    onDismiss: () -> Unit,
) {
    when (activeSheet) {
        null -> Unit

        AudioWorkSheet.Playlist -> if (ui.tracks.isNotEmpty()) {
            AudioPlaylistSheet(
                tracks = ui.tracks,
                folders = ui.trackFolders,
                activeIndex = ui.activeTrackIndex,
                resumeTrackIndex = ui.savedResume?.trackIndex,
                isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
                onSelect = { index ->
                    viewModel.selectTrack(index)
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }

        AudioWorkSheet.SleepTimer -> AudioSleepTimerSheet(
            sleepTimer = ui.sleepTimer,
            onDismiss = onDismiss,
            onSetMinutes = viewModel::setSleepTimerMinutes,
            onSetAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
            onCancelTimer = viewModel::cancelSleepTimer,
        )

        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = ui.effectiveSpeed,
            onDismiss = onDismiss,
            onSelectSpeed = viewModel::setSpeed,
        )

        AudioWorkSheet.ShelfPicker -> RavenShelfPickerSheet(
            title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声作品" },
            shelves = ui.shelves.map { summary ->
                RavenShelfOption(
                    id = summary.shelf.id,
                    name = summary.shelf.name,
                    itemCount = summary.itemCount,
                    selected = summary.shelf.id in ui.containingShelfIds,
                    isSystem = summary.shelf.isSystem,
                )
            },
            onToggleShelf = viewModel::setShelfMembership,
            onCreateShelf = viewModel::createShelfAndAdd,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun AudioWorkWideBody(
    ui: AudioWorkUiState,
    leftScrollState: ScrollState,
    topContentInset: Dp,
    ambientTint: Color?,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onSearchQuery: (String) -> Unit,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(0.44f)
                .fillMaxHeight()
                .verticalScroll(leftScrollState)
                .then(
                    if (ambientTint != null) {
                        Modifier.ambientHeroGlow(tint = ambientTint, alpha = 0.10f)
                    } else {
                        Modifier
                    },
                )
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = topContentInset + 16.dp,
                    bottom = 16.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AudioWorkCover(
                coverUrl = ui.detail?.item?.coverUrl ?: ui.route.coverUrl,
                siteId = ui.siteId,
                title = ui.detail?.item?.title ?: ui.route.title,
                isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
                onToggle = onPrimaryPlayPause,
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
            Spacer(modifier = Modifier.height(14.dp))
            AudioWorkMeta(
                ui = ui,
                onSearchQuery = onSearchQuery,
                onTagClick = onTagClick,
                centered = true,
            )
            Spacer(modifier = Modifier.height(12.dp))
            AudioPrimaryActionBar(
                ui = ui,
                onPrimaryPlayPause = onPrimaryPlayPause,
                onRestartFromBeginning = onRestartFromBeginning,
            )
            ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
                Spacer(modifier = Modifier.height(12.dp))
                AudioWorkDescription(description)
            }
            ui.detail?.comments?.takeIf { it.isNotEmpty() }?.let { comments ->
                Spacer(modifier = Modifier.height(14.dp))
                AudioCommentsSection(comments = comments)
            }
            ui.filteredRelated.takeIf { it.isNotEmpty() }?.let { related ->
                Spacer(modifier = Modifier.height(16.dp))
                AudioRelatedRow(items = related, onOpen = onOpenMedia)
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(0.5.dp)
                .background(colors.hairline),
        )
        AudioTrackListPane(
            tracks = ui.tracks,
            folders = ui.trackFolders,
            activeIndex = ui.activeTrackIndex,
            resumeTrackIndex = ui.savedResume?.trackIndex,
            isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
            onSelect = onSelectTrack,
            modifier = Modifier
                .weight(0.56f)
                .fillMaxHeight()
                .padding(top = topContentInset),
        )
    }
}

@Composable
private fun AudioWorkCompactBody(
    ui: AudioWorkUiState,
    listState: LazyListState,
    topContentInset: Dp,
    ambientTint: Color?,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onSearchQuery: (String) -> Unit,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val tracks = ui.tracks
    val folders = ui.trackFolders
    var selectedFolder by remember(ui.resolvedCompositeKey, folders) { mutableStateOf<String?>(null) }
    val visibleTracks = remember(tracks, selectedFolder) {
        if (selectedFolder == null) tracks else tracks.filter { it.folder == selectedFolder }
    }
    val activeIndex = ui.activeTrackIndex
    val isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true)
    val item = ui.detail?.item
    val tags = collectAudioDisplayTags(ui)

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (ambientTint != null) {
                    Modifier.ambientHeroGlow(tint = ambientTint, alpha = 0.10f)
                } else {
                    Modifier
                },
            ),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topContentInset + 14.dp,
            bottom = 14.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AudioWorkCover(
                    coverUrl = item?.coverUrl ?: ui.route.coverUrl,
                    siteId = ui.siteId,
                    title = item?.title ?: ui.route.title,
                    isPlaying = isPlaying,
                    onToggle = onPrimaryPlayPause,
                    compactBadge = true,
                    modifier = Modifier.size(104.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalRavenColors.current.inkPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AudioWorkStatsRow(ui = ui)
                }
            }
        }
        item(key = "creators") {
            AudioCreatorChips(ui = ui, onSearchQuery = onSearchQuery)
        }
        item(key = "primary_actions") {
            AudioPrimaryActionBar(
                ui = ui,
                onPrimaryPlayPause = onPrimaryPlayPause,
                onRestartFromBeginning = onRestartFromBeginning,
            )
        }
        if (tracks.isNotEmpty()) {
            item(key = "playlist_header") {
                AudioPlaylistHeader(
                    trackCount = tracks.size,
                    activeIndex = activeIndex,
                    resumeTrackIndex = ui.savedResume?.trackIndex,
                )
            }
            if (folders.size >= 2) {
                item(key = "folder_filters") {
                    AudioFolderFilterRow(
                        tracks = tracks,
                        folders = folders,
                        selectedFolder = selectedFolder,
                        onSelectFolder = { selectedFolder = it },
                    )
                }
            }
            items(items = visibleTracks, key = { "track_${it.index}" }) { track ->
                AudioTrackRowItem(
                    track = track,
                    active = track.index == activeIndex,
                    isResumeMark = activeIndex !in tracks.indices && track.index == ui.savedResume?.trackIndex,
                    isPlaying = isPlaying,
                    showFolder = selectedFolder == null,
                    onClick = { onSelectTrack(track.index) },
                )
            }
        }
        if (tags.isNotEmpty()) {
            item(key = "tags") {
                ExpandableTagChips(tags = tags, onTagClick = onTagClick)
            }
        }
        ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
            item(key = "description") {
                AudioWorkDescription(description)
            }
        }
        ui.detail?.comments?.takeIf { it.isNotEmpty() }?.let { comments ->
            item(key = "comments") {
                AudioCommentsSection(comments = comments)
            }
        }
        ui.filteredRelated.takeIf { it.isNotEmpty() }?.let { related ->
            item(key = "related") {
                AudioRelatedRow(items = related, onOpen = onOpenMedia)
            }
        }
    }
}

@Composable
private fun AudioPrimaryActionBar(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val hasStreams = ui.tracks.isNotEmpty()
    val isActive = ui.isLoadedWorkActive
    val isPlaying = isActive && (ui.playback?.isPlaying == true)
    val savedResume = ui.savedResume

    val primaryText = when {
        isPlaying -> "暂停播放"
        isActive -> "继续播放"
        savedResume != null -> {
            val pos = RavenFormatters.formatDurationMs(savedResume.positionMs)
            "继续收听 · 第 ${savedResume.trackIndex + 1} 轨 $pos"
        }
        ui.tracks.size > 1 -> "开始播放 · ${ui.tracks.size} 轨"
        else -> "开始播放"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenPrimaryButton(
                text = primaryText,
                onClick = onPrimaryPlayPause,
                enabled = hasStreams || isActive,
                size = RavenButtonSize.Medium,
                variant = if (isPlaying) RavenPrimaryButtonVariant.Crimson else RavenPrimaryButtonVariant.Cta,
                leadingIcon = if (isPlaying) RavenIcons.Filled.Pause else RavenIcons.Filled.PlayArrow,
                modifier = Modifier.weight(1f),
            )
            if (!isActive && savedResume != null && hasStreams) {
                RavenSecondaryButton(
                    text = "从头",
                    onClick = onRestartFromBeginning,
                    size = RavenButtonSize.Medium,
                    variant = RavenSecondaryButtonVariant.Surface2,
                    leadingIcon = RavenIcons.Outlined.RestartAlt,
                )
            }
        }
        if (ui.hasOtherActiveAudio) {
            val otherTitle = ui.playback?.title.orEmpty()
            Text(
                text = if (otherTitle.isNotBlank()) {
                    "后台正在播放「$otherTitle」· 点击播放或选轨将切换至此作品"
                } else {
                    "后台正在播放其他音声 · 点击播放或选轨将切换至此作品"
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun AudioWorkCover(
    coverUrl: String,
    siteId: SiteId,
    title: String,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    compactBadge: Boolean = false,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .clickable(role = Role.Button, onClickLabel = if (isPlaying) "暂停" else "播放") { onToggle() },
    ) {
        RavenImage(
            url = coverUrl,
            siteId = siteId,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(if (compactBadge) 6.dp else 10.dp)
                .size(if (compactBadge) 32.dp else 44.dp)
                .clip(CircleShape)
                .background(colors.crimsonFill.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                size = if (compactBadge) 15.dp else 20.dp,
                tint = colors.inkPrimary,
            )
        }
    }
}

@Composable
private fun AudioWorkMeta(
    ui: AudioWorkUiState,
    onSearchQuery: (String) -> Unit,
    onTagClick: (TagRef) -> Unit,
    centered: Boolean,
) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val tags = collectAudioDisplayTags(ui)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(
            text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioWorkStatsRow(ui = ui)
        Spacer(modifier = Modifier.height(8.dp))
        AudioCreatorChips(ui = ui, onSearchQuery = onSearchQuery)
        if (tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            ExpandableTagChips(tags = tags, onTagClick = onTagClick)
        }
    }
}
