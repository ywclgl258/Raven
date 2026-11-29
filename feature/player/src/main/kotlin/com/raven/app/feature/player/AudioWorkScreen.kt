package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious

/** 音声倍速档位，短按循环切换。 */
private val AUDIO_SPEED_STEPS = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)

/**
 * 音声（ASMR）作品详情 + 播放页。
 *
 * 页面在主 Activity 导航栈内：离开本页去看漫画/写真/设置不销毁播放会话，
 * 由底部迷你控制栏接管；只有点开视频（PlayerActivity）才会中断播放。
 */
@Composable
fun AudioWorkScreen(
    viewModel: AudioWorkViewModel,
    onBack: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (com.raven.app.core.model.MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    val ui by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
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
            else -> Column {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(modifier = Modifier.height(18.dp))
                    AudioWorkCover(
                        coverUrl = ui.detail?.item?.coverUrl ?: ui.route.coverUrl,
                        siteId = ui.siteId,
                        title = ui.detail?.item?.title ?: ui.route.title,
                        isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
                        onToggle = {
                            if (ui.isLoadedWorkActive) viewModel.togglePlayPause() else viewModel.startPlayback()
                        },
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    AudioWorkMeta(
                        ui = ui,
                        onTagClick = { tag ->
                            onOpenSearch(tag.label)
                        },
                    )
                    ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
                        Spacer(modifier = Modifier.height(12.dp))
                        AudioWorkDescription(description)
                    }
                    val trackLabels = ui.playback?.trackLabels.orEmpty()
                    if (ui.isLoadedWorkActive && trackLabels.size > 1) {
                        Spacer(modifier = Modifier.height(14.dp))
                        AudioTrackList(
                            labels = trackLabels,
                            currentIndex = ui.playback?.currentTrackIndex ?: 0,
                            onSelect = viewModel::seekToTrack,
                        )
                    }
                    ui.detail?.related?.takeIf { it.isNotEmpty() }?.let { related ->
                        Spacer(modifier = Modifier.height(16.dp))
                        AudioRelatedRow(
                            items = related,
                            onOpen = onOpenMedia,
                        )
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }
                AudioPlaybackPanel(
                    ui = ui,
                    onToggle = viewModel::togglePlayPause,
                    onStartWork = { viewModel.startPlayback() },
                    onSeekTo = viewModel::seekTo,
                    onSeekBy = viewModel::seekBy,
                    onSeekTrack = viewModel::seekToTrack,
                    onSpeed = { current ->
                        val idx = AUDIO_SPEED_STEPS.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
                        viewModel.setSpeed(AUDIO_SPEED_STEPS[(idx + 1).mod(AUDIO_SPEED_STEPS.size)])
                    },
                )
            }
        }
    }
}

@Composable
private fun AudioWorkCover(
    coverUrl: String,
    siteId: com.raven.app.core.model.SiteId,
    title: String,
    isPlaying: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            .aspectRatio(0.72f)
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
                .padding(12.dp)
                .size(46.dp)
                .clip(CircleShape)
                .background(colors.crimson.copy(alpha = 0.9f)),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                size = 20.dp,
                tint = colors.inkPrimary,
            )
        }
    }
}

@Composable
private fun AudioWorkMeta(
    ui: AudioWorkUiState,
    onTagClick: (TagRef) -> Unit,
) {
    val colors = LocalRavenColors.current
    val item = ui.detail?.item
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = item?.title ?: ui.route.title.ifBlank { "音声作品" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(6.dp))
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
                text = "音声 · ${ui.siteId.value}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
            )
            item?.dateLabel?.takeIf { it.isNotBlank() }?.let { date ->
                Text(
                    text = date,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkTertiary,
                )
            }
        }
        val tags = (ui.detail?.tags ?: item?.tags.orEmpty()).take(16)
        if (tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            FlowTagChips(tags = tags, onTagClick = onTagClick)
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
private fun AudioTrackList(
    labels: List<String>,
    currentIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "音轨（${labels.size}）",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        labels.forEachIndexed { index, label ->
            val active = index == currentIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .background(if (active) colors.crimson.copy(alpha = 0.10f) else colors.surface1)
                    .clickable(role = Role.Button) { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenMorphIcon(
                    glyph = if (active) RavenMorphIcons.VolumeOn else RavenMorphIcons.Play,
                    size = 14.dp,
                    tint = if (active) colors.crimson else colors.inkTertiary,
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = label.ifBlank { "音轨 ${index + 1}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) colors.crimson else colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (index != labels.lastIndex) {
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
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

@Composable
private fun AudioPlaybackPanel(
    ui: AudioWorkUiState,
    onToggle: () -> Unit,
    onStartWork: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTrack: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
) {
    val colors = LocalRavenColors.current
    val playback = ui.playback
    val active = playback != null && ui.isLoadedWorkActive
    val hasStreams = ui.detail?.streams?.isNotEmpty() == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        var dragging by remember { mutableStateOf(false) }
        var dragPosition by remember { mutableFloatStateOf(0f) }
        val positionMs = if (active) playback.positionMs else 0L
        val durationMs = if (active) playback.durationMs else 0L

        Slider(
            value = when {
                dragging -> dragPosition
                durationMs > 0L && active -> positionMs.toFloat() / durationMs.toFloat()
                else -> 0f
            },
            onValueChange = {
                dragging = true
                dragPosition = it
            },
            onValueChangeFinished = {
                if (durationMs > 0L && active) {
                    onSeekTo((dragPosition * durationMs).toLong())
                }
                dragging = false
            },
            enabled = active && durationMs > 0L,
            colors = SliderDefaults.colors(
                thumbColor = colors.crimson,
                activeTrackColor = colors.crimson,
                inactiveTrackColor = colors.surface2,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "播放进度" },
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = RavenFormatters.formatDurationMs(positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = RavenFormatters.formatDurationMs(if (durationMs > 0L) durationMs else 0L),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))

        val trackCount = if (active) playback.trackLabels.size else 0
        val currentIndex = if (active) playback.currentTrackIndex else 0
        val multiTrack = active && trackCount > 1
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            AudioControlIcon(
                imageVector = Icons.Filled.Replay10,
                label = "后退10秒",
                enabled = active,
                onClick = { onSeekBy(-10_000L) },
            )
            if (multiTrack) {
                AudioControlIcon(
                    imageVector = Icons.Filled.SkipPrevious,
                    label = "上一轨",
                    enabled = currentIndex > 0,
                    onClick = { onSeekTrack(currentIndex - 1) },
                )
            }
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(if (active || hasStreams) colors.crimson else colors.surface2)
                    .semantics {
                        contentDescription = if (active && playback.isPlaying) "暂停" else "播放"
                    }
                    .clickable(enabled = active || hasStreams, role = Role.Button) {
                        if (active) onToggle() else onStartWork()
                    },
                contentAlignment = Alignment.Center,
            ) {
                val playing = active && playback.isPlaying
                RavenMorphIcon(
                    glyph = if (playing) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                    size = 26.dp,
                    tint = colors.inkPrimary,
                )
            }
            if (multiTrack) {
                AudioControlIcon(
                    imageVector = Icons.Filled.SkipNext,
                    label = "下一轨",
                    enabled = currentIndex < trackCount - 1,
                    onClick = { onSeekTrack(currentIndex + 1) },
                )
            }
            AudioControlIcon(
                imageVector = Icons.Filled.Forward30,
                label = "前进30秒",
                enabled = active,
                onClick = { onSeekBy(30_000L) },
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        val speed = if (active) playback.speed else 1.0f
        val errorText = if (active) playback.errorMessage else ui.loadError
        Text(
            text = "倍速 ×${trimSpeed(speed)}" + (errorText?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = if (errorText != null) colors.crimson else colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .clickable(enabled = active, role = Role.Button) { onSpeed(speed) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun AudioControlIcon(
    imageVector: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = imageVector,
            contentDescription = label,
            tint = if (enabled) colors.inkSecondary else colors.inkTertiary,
        )
    }
}

private fun trimSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    return if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
}
