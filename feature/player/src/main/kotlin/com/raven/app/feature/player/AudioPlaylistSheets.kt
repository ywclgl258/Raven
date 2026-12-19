@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.download.PlaybackQueueSession

@Composable
internal fun AudioPlaylistSheet(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onMoveTrack: (Int, Int) -> Unit,
    onRemoveTrack: (Int) -> Unit,
    onDismiss: () -> Unit,
    queueCount: Int? = null,
    onOpenQueueEdit: (() -> Unit)? = null,
    editable: Boolean = true,
) {
    var selectedFolder by remember(folders) { mutableStateOf(resolveDefaultAudioFolder(folders)) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val visibleTracks = remember(tracks, selectedFolder) {
        filterAudioTracks(tracks, selectedFolder)
    }
    // v4.0 Medium detent: half-screen inset Regular glass, expanded edge-to-edge ULTRA_THICK.
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Medium,
        title = "播放列表（${tracks.size}）",
        subtitle = when {
            activeIndex in tracks.indices -> "当前第 ${activeIndex + 1} / ${tracks.size} 轨"
            else -> null
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AudioPlaylistToolbar(
                editing = editing,
                canEdit = editable && tracks.size > 1 && selectedFolder == null,
                queueCount = queueCount,
                onToggleEdit = { editing = !editing },
                onOpenQueueEdit = onOpenQueueEdit,
            )
            if (folders.size >= 2 && !editing) {
                AudioFolderFilterRow(
                    tracks = tracks,
                    folders = folders,
                    selectedFolder = selectedFolder,
                    onSelectFolder = { selectedFolder = it },
                )
            }
            if (editing) {
                AudioPlaylistEditList(
                    tracks = tracks,
                    activeIndex = activeIndex,
                    isPlaying = isPlaying,
                    onSelect = onSelect,
                    onMove = onMoveTrack,
                    onRemove = onRemoveTrack,
                    modifier = Modifier.weight(1f),
                )
            } else {
                AudioPlaylistReadOnlyList(
                    visibleTracks = visibleTracks,
                    activeIndex = activeIndex,
                    resumeTrackIndex = resumeTrackIndex,
                    isPlaying = isPlaying,
                    showFolder = selectedFolder == null,
                    onSelect = onSelect,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AudioPlaylistToolbar(
    editing: Boolean,
    canEdit: Boolean,
    queueCount: Int?,
    onToggleEdit: () -> Unit,
    onOpenQueueEdit: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (queueCount != null && onOpenQueueEdit != null) {
            RavenFilterChip(
                label = "书架队列 ($queueCount)",
                selected = false,
                onClick = onOpenQueueEdit,
            )
        }
        if (canEdit) {
            RavenTextButton(
                text = if (editing) "完成" else "编辑音轨",
                onClick = onToggleEdit,
                size = RavenButtonSize.Small,
            )
        }
    }
}

@Composable
private fun AudioPlaylistEditList(
    tracks: List<AudioTrackEntry>,
    activeIndex: Int,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    AudioReorderList(
        items = tracks,
        onMove = onMove,
        modifier = modifier.fillMaxWidth(),
    ) { _, track, handle ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            AudioTrackRowItem(
                track = track,
                active = track.index == activeIndex,
                isPlaying = isPlaying,
                onClick = { onSelect(track.index) },
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = RavenIcons.Outlined.SwapVert,
                contentDescription = "拖动排序",
                tint = colors.inkTertiary,
                modifier = handle.size(28.dp).padding(horizontal = 2.dp),
            )
            RavenIconButton(onClick = { onRemove(track.index) }, contentDescription = "移除音轨") {
                Icon(RavenIcons.Outlined.Delete, contentDescription = null, tint = colors.inkTertiary)
            }
        }
    }
}

@Composable
private fun AudioPlaylistReadOnlyList(
    visibleTracks: List<AudioTrackEntry>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    showFolder: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val initialPos = remember(visibleTracks, activeIndex) {
        visibleTracks.indexOfFirst { it.index == activeIndex }.let { if (it >= 0) (it - 1).coerceAtLeast(0) else 0 }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPos)
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        items(items = visibleTracks, key = { it.index }) { track ->
            AudioTrackRowItem(
                track = track,
                active = track.index == activeIndex,
                isResumeMark = activeIndex < 0 && track.index == resumeTrackIndex,
                isPlaying = isPlaying,
                showFolder = showFolder,
                onClick = { onSelect(track.index) },
            )
        }
    }
}

/** 音声目录筛选芯片条：多版本/多目录（如 SE有 / SE無 / 特典）一键切换。 */
@Composable
internal fun AudioFolderFilterRow(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    selectedFolder: String?,
    onSelectFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "folder_all") {
            RavenFilterChip(
                label = "全部 (${tracks.size})",
                selected = selectedFolder == null,
                onClick = { onSelectFolder(null) },
            )
        }
        items(items = folders, key = { "folder_$it" }) { folder ->
            val count = tracks.count { it.folder == folder }
            RavenFilterChip(
                label = "$folder ($count)",
                selected = selectedFolder == folder,
                onClick = { onSelectFolder(folder) },
            )
        }
    }
}

/** Drag-reorder and remove shelf queue entries; the currently playing entry cannot be removed. */
@Composable
internal fun AudioQueueEditSheet(
    queue: PlaybackQueueSession?,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    // v4.0 Medium detent: half-screen provides the inset glass handle; expanding reveals the full reorder list.
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Medium,
        title = "书架队列",
        subtitle = "当前播放项不可移除",
    ) {
        if (queue == null || queue.items.isEmpty()) {
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = "当前没有书架播放队列",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalRavenColors.current.inkTertiary,
                )
            }
            return@RavenBottomSheet
        }
        AudioReorderList(
            items = queue.items,
            onMove = onMove,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { index, item, handle ->
            AudioQueueEditRow(
                position = index,
                title = item.title,
                siteLabel = item.siteId.value,
                current = index == queue.currentIndex,
                canRemove = index != queue.currentIndex,
                modifier = handle,
                onRemove = { onRemove(index) },
            )
        }
    }
}

@Composable
private fun AudioQueueEditRow(
    position: Int,
    title: String,
    siteLabel: String,
    current: Boolean,
    canRemove: Boolean,
    modifier: Modifier,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .ravenCardSurface(
                shape = RavenShapes.ControlShape,
                container = if (current) colors.surface2 else colors.surface1,
                borderColor = if (current) colors.crimson.copy(alpha = 0.35f) else colors.hairline,
            )
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = (position + 1).toString().padStart(2, '0'),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = if (current) colors.crimsonText else colors.inkTertiary,
            modifier = Modifier.width(24.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = if (current) colors.crimsonText else colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (current) "正在播放 · $siteLabel" else siteLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
                maxLines = 1,
            )
        }
        Icon(
            imageVector = RavenIcons.Outlined.SwapVert,
            contentDescription = "拖动排序",
            tint = colors.inkTertiary,
            modifier = modifier.size(28.dp),
        )
        RavenIconButton(
            onClick = onRemove,
            enabled = canRemove,
            contentDescription = if (canRemove) "移除队列项" else "当前播放项不可移除",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Delete,
                contentDescription = null,
                tint = if (canRemove) colors.inkTertiary else colors.inkTertiary.copy(alpha = 0.35f),
            )
        }
    }
}

/**
 * Long-press drag reorder list used by the queue sheets. Drag the provided [handle] modifier; the
 * approximate row height drives the target index and the caller applies the move to its own model.
 */
@Composable
private fun <T> AudioReorderList(
    items: List<T>,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    itemContent: @Composable (index: Int, item: T, handle: Modifier) -> Unit,
) {
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableIntStateOf(1) }
    Column(modifier.verticalScroll(rememberScrollState())) {
        items.forEachIndexed { index, item ->
            val active = dragging == index
            val handle = Modifier.pointerInput(items.size, index) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragging = index
                        dragOffset = 0f
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        dragOffset += amount.y
                    },
                    onDragEnd = {
                        val target = resolveAudioReorderTarget(index, dragOffset, rowHeightPx, items.size)
                        dragging = null
                        dragOffset = 0f
                        if (target != index) onMove(index, target)
                    },
                    onDragCancel = {
                        dragging = null
                        dragOffset = 0f
                    },
                )
            }
            Box(
                modifier = Modifier
                    .zIndex(if (active) 1f else 0f)
                    .graphicsLayer { translationY = if (active) dragOffset else 0f }
                    .onSizeChanged { rowHeightPx = it.height },
            ) {
                itemContent(index, item, handle)
            }
        }
    }
}
