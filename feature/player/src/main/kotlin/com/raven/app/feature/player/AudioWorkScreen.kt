package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/** 音声倍速档位，短按循环切换。 */
private val AUDIO_SPEED_STEPS = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
private val WIDE_AUDIO_BREAKPOINT = 600.dp

/**
 * 音声（ASMR）作品详情 + 播放页。
 *
 * 页面在主 Activity 导航栈内：离开本页去看漫画/写真/设置不销毁播放会话，
 * 由底部迷你控制栏接管；只有点开视频（PlayerActivity）才会中断播放。
 * 平板/宽屏采用左右双栏直出播放列表，手机采用紧凑头部 + 首屏音轨列表，
 * 底部播放栏同时提供「播放列表」弹窗快捷入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioWorkScreen(
    viewModel: AudioWorkViewModel,
    onBack: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showShelfPicker by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            RavenTopBar(
                title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声" },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.inkSecondary,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::toggleFavorite) {
                        RavenMorphIcon(
                            glyph = if (ui.isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
                            contentDescription = if (ui.isFavorite) "取消收藏" else "收藏",
                            tint = if (ui.isFavorite) colors.crimson else colors.inkPrimary,
                            size = 20.dp,
                            springPreset = MorphSpringPreset.BOUNCY,
                        )
                    }
                    IconButton(onClick = { showShelfPicker = true }) {
                        Icon(
                            imageVector = Icons.Rounded.CollectionsBookmark,
                            contentDescription = "加入片单",
                            tint = if (ui.containingShelfIds.isNotEmpty()) colors.crimson else colors.inkPrimary,
                        )
                    }
                    if (ui.tracks.isNotEmpty()) {
                        IconButton(onClick = { showPlaylistSheet = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                                contentDescription = "打开播放列表",
                                tint = colors.inkPrimary,
                            )
                        }
                    }
                },
            )
            when {
                ui.isLoading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.crimson)
                }
                ui.loadError != null && ui.detail == null -> AudioWorkErrorPane(
                    message = ui.loadError.orEmpty(),
                    onRetry = viewModel::reload,
                )
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        val tagClickHandler: (TagRef) -> Unit = { tag ->
                            onOpenSearch(tag.slug.ifBlank { tag.label })
                        }
                        if (maxWidth >= WIDE_AUDIO_BREAKPOINT) {
                            AudioWorkWideBody(
                                ui = ui,
                                onToggleCover = {
                                    if (ui.isLoadedWorkActive) viewModel.togglePlayPause() else viewModel.startPlayback()
                                },
                                onSelectTrack = viewModel::selectTrack,
                                onTagClick = tagClickHandler,
                                onOpenMedia = onOpenMedia,
                            )
                        } else {
                            AudioWorkCompactBody(
                                ui = ui,
                                onToggleCover = {
                                    if (ui.isLoadedWorkActive) viewModel.togglePlayPause() else viewModel.startPlayback()
                                },
                                onSelectTrack = viewModel::selectTrack,
                                onTagClick = tagClickHandler,
                                onOpenMedia = onOpenMedia,
                            )
                        }
                    }
                    AudioPlaybackPanel(
                        ui = ui,
                        onToggle = viewModel::togglePlayPause,
                        onStartWork = { viewModel.startPlayback() },
                        onSeekTo = viewModel::seekTo,
                        onSeekBy = viewModel::seekBy,
                        onSelectTrack = viewModel::selectTrack,
                        onOpenPlaylist = { showPlaylistSheet = true },
                        onSpeed = { current ->
                            val idx = AUDIO_SPEED_STEPS.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
                            viewModel.setSpeed(AUDIO_SPEED_STEPS[(idx + 1).mod(AUDIO_SPEED_STEPS.size)])
                        },
                    )
                }
            }
        }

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

    if (showPlaylistSheet && ui.tracks.isNotEmpty()) {
        AudioPlaylistSheet(
            tracks = ui.tracks,
            activeIndex = ui.activeTrackIndex,
            isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
            onSelect = { index ->
                viewModel.selectTrack(index)
                showPlaylistSheet = false
            },
            onDismiss = { showPlaylistSheet = false },
        )
    }

    if (showShelfPicker) {
        RavenShelfPickerSheet(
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
            onDismiss = { showShelfPicker = false },
        )
    }
}

@Composable
private fun AudioWorkWideBody(
    ui: AudioWorkUiState,
    onToggleCover: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AudioWorkCover(
                coverUrl = ui.detail?.item?.coverUrl ?: ui.route.coverUrl,
                siteId = ui.siteId,
                title = ui.detail?.item?.title ?: ui.route.title,
                isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
                onToggle = onToggleCover,
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
            Spacer(modifier = Modifier.height(14.dp))
            AudioWorkMeta(ui = ui, onTagClick = onTagClick, centered = true)
            ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
                Spacer(modifier = Modifier.height(12.dp))
                AudioWorkDescription(description)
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
            activeIndex = ui.activeTrackIndex,
            isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
            onSelect = onSelectTrack,
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun AudioWorkCompactBody(
    ui: AudioWorkUiState,
    onToggleCover: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    val tracks = ui.tracks
    val activeIndex = ui.activeTrackIndex
    val isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true)
    val item = ui.detail?.item
    val tags = (ui.detail?.tags ?: item?.tags.orEmpty()).take(16)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AudioWorkCover(
                    coverUrl = item?.coverUrl ?: ui.route.coverUrl,
                    siteId = ui.siteId,
                    title = item?.title ?: ui.route.title,
                    isPlaying = isPlaying,
                    onToggle = onToggleCover,
                    compactBadge = true,
                    modifier = Modifier.size(96.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AudioWorkMetaSubline(ui = ui)
                }
            }
        }
        if (tracks.isNotEmpty()) {
            item(key = "playlist_header") {
                Spacer(modifier = Modifier.height(4.dp))
                AudioPlaylistHeader(
                    trackCount = tracks.size,
                    activeIndex = activeIndex,
                )
            }
            items(items = tracks, key = { "track_${it.index}" }) { track ->
                AudioTrackRowItem(
                    track = track,
                    active = track.index == activeIndex,
                    isPlaying = isPlaying,
                    onClick = { onSelectTrack(track.index) },
                )
            }
        }
        if (tags.isNotEmpty()) {
            item(key = "tags") {
                Spacer(modifier = Modifier.height(6.dp))
                FlowTagChips(tags = tags, onTagClick = onTagClick)
            }
        }
        ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
            item(key = "description") {
                Spacer(modifier = Modifier.height(4.dp))
                AudioWorkDescription(description)
            }
        }
        ui.filteredRelated.takeIf { it.isNotEmpty() }?.let { related ->
            item(key = "related") {
                Spacer(modifier = Modifier.height(6.dp))
                AudioRelatedRow(items = related, onOpen = onOpenMedia)
            }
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
                .background(colors.crimson.copy(alpha = 0.9f)),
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
    onTagClick: (TagRef) -> Unit,
    centered: Boolean,
) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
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
        AudioWorkMetaSubline(ui = ui)
        val tags = (ui.detail?.tags ?: item?.tags.orEmpty()).take(16)
        if (tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            FlowTagChips(tags = tags, onTagClick = onTagClick)
        }
    }
}

@Composable
private fun AudioWorkMetaSubline(ui: AudioWorkUiState) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    val cvNames = ui.detail?.authors.orEmpty().map { it.name }.filter { it.isNotBlank() }.take(3)
    val circle = item?.author?.name?.takeIf { it.isNotBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(colors.crimson),
            )
            Text(
                text = buildString {
                    append(circle ?: ui.siteId.value)
                    if (ui.tracks.isNotEmpty()) append(" · ${ui.tracks.size} 轨")
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item?.dateLabel?.takeIf { it.isNotBlank() }?.let { date ->
                Text(
                    text = date,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkTertiary,
                )
            }
        }
        if (cvNames.isNotEmpty()) {
            Text(
                text = "CV：${cvNames.joinToString(" / ")}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowTagChips(
    tags: List<TagRef>,
    onTagClick: (TagRef) -> Unit,
) {
    val colors = LocalRavenColors.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tags.forEach { tag ->
            Text(
                text = tag.label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.crimson,
                maxLines = 1,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.10f))
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.28f), RavenShapes.PillShape)
                    .clickable(role = Role.Button) { onTagClick(tag) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun AudioWorkDescription(description: String) {
    val colors = LocalRavenColors.current
    var expanded by remember { mutableStateOf(false) }
    Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = colors.inkSecondary,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable(role = Role.Button) { expanded = !expanded },
    )
}

@Composable
private fun AudioRelatedRow(
    items: List<MediaItem>,
    onOpen: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "相关推荐",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        items.take(6).forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.CardShape)
                    .background(colors.surface1)
                    .clickable(role = Role.Button) { onOpen(item) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenImage(
                    url = item.coverUrl,
                    siteId = item.siteId,
                    contentDescription = item.title,
                    modifier = Modifier
                        .size(width = 64.dp, height = 44.dp)
                        .clip(RavenShapes.SmallShape),
                )
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun AudioWorkErrorPane(
    message: String,
    onRetry: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "重试",
                style = MaterialTheme.typography.labelLarge,
                color = colors.crimson,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.4f), RavenShapes.PillShape)
                    .clickable(role = Role.Button) { onRetry() }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            )
        }
    }
}
