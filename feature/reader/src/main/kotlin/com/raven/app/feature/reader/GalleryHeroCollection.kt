package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem

@Composable
internal fun buildGalleryPrimaryActionItems(
    uiState: GalleryDetailUiState,
    item: MediaItem,
    inCustomShelf: Boolean,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,
    onOpenMore: () -> Unit,
): List<RavenDetailActionItem> = buildList {
    add(favoriteActionItem(uiState.isFavorite, onToggleFavorite))
    add(
        secondaryCollectionActionItem(
            uiState = uiState,
            item = item,
            inCustomShelf = inCustomShelf,
            onToggleWatchLater = onToggleWatchLater,
            onToggleSeriesFollow = onToggleSeriesFollow,
            onOpenShelfPicker = onOpenShelfPicker,
        ),
    )
    add(offlineActionItem(uiState, onOpenDownloadSheet, onExportCbz))
    add(likeActionItem(uiState.isLiked, onToggleLike))
    add(
        RavenDetailActionItem(
            id = "more",
            label = "更多",
            icon = RavenIcons.Outlined.MoreVert,
            testTag = "gallery_action_more",
            onClick = onOpenMore,
        ),
    )
}

private fun favoriteActionItem(
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
): RavenDetailActionItem = RavenDetailActionItem(
    id = "favorite",
    label = if (isFavorite) "已收藏" else "收藏",
    active = isFavorite,
    feedbackEffect = if (isFavorite) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.FAVORITE,
    celebrateActivation = true,
    onClick = onToggleFavorite,
) { tint, iconModifier ->
    RavenMorphIcon(
        glyph = if (isFavorite) RavenMorphIcons.HeartFilled else RavenMorphIcons.HeartOutline,
        contentDescription = if (isFavorite) "已收藏" else "收藏",
        tint = tint,
        size = 20.dp,
        springPreset = MorphSpringPreset.BOUNCY,
        modifier = iconModifier,
    )
}

private fun secondaryCollectionActionItem(
    uiState: GalleryDetailUiState,
    item: MediaItem,
    inCustomShelf: Boolean,
    onToggleWatchLater: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
    onOpenShelfPicker: () -> Unit,
): RavenDetailActionItem = when {
    uiState.seriesFollowSupported -> RavenDetailActionItem(
        id = "series_follow",
        label = when {
            uiState.seriesFollowInProgress -> "处理中"
            uiState.isSeriesFollowed -> "已追更"
            else -> "追更"
        },
        active = uiState.isSeriesFollowed,
        enabled = !uiState.seriesFollowInProgress,
        onClick = onToggleSeriesFollow,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (uiState.isSeriesFollowed) RavenMorphIcons.Check else RavenMorphIcons.Plus,
            contentDescription = if (uiState.isSeriesFollowed) "已追更" else "追更",
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            modifier = iconModifier,
        )
    }
    item.kind.isVideo -> RavenDetailActionItem(
        id = "watch_later",
        label = if (uiState.isInWatchLater) "已稍后看" else "稍后看",
        active = uiState.isInWatchLater,
        feedbackEffect = if (uiState.isInWatchLater) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.TOGGLE_ON,
        onClick = onToggleWatchLater,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (uiState.isInWatchLater) RavenMorphIcons.Check else RavenMorphIcons.Plus,
            contentDescription = if (uiState.isInWatchLater) "已稍后看" else "稍后看",
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            modifier = iconModifier,
        )
    }
    else -> RavenDetailActionItem(
        id = "shelf",
        label = if (inCustomShelf) "已入片单" else "片单",
        icon = if (inCustomShelf) RavenIcons.AutoMirrored.PlaylistAddCheck else RavenIcons.AutoMirrored.PlaylistAdd,
        active = inCustomShelf,
        testTag = ReaderTestTags.GALLERY_ACTION_SHELF_PICKER,
        onClick = onOpenShelfPicker,
    )
}

private fun likeActionItem(
    isLiked: Boolean,
    onToggleLike: () -> Unit,
): RavenDetailActionItem = RavenDetailActionItem(
    id = "like",
    label = if (isLiked) "已点赞" else "点赞",
    icon = if (isLiked) RavenIcons.Filled.ThumbUp else RavenIcons.Outlined.ThumbUp,
    active = isLiked,
    testTag = "gallery_action_like",
    onClick = onToggleLike,
)

private fun offlineActionItem(
    uiState: GalleryDetailUiState,
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,
): RavenDetailActionItem {
    if (uiState.isLocal) {
        return RavenDetailActionItem(
            id = "export_cbz",
            label = "导出 CBZ",
            icon = RavenIcons.Outlined.Archive,
            enabled = !uiState.isExporting,
            onClick = onExportCbz,
        )
    }
    val isDownloaded = uiState.isOfflineComplete ||
        uiState.activeDownload?.status == DownloadStatus.COMPLETED
    return RavenDetailActionItem(
        id = "download",
        label = if (isDownloaded) "已下载" else "下载",
        active = isDownloaded,
        onClick = onOpenDownloadSheet,
    ) { tint, iconModifier ->
        RavenMorphIcon(
            glyph = if (isDownloaded) RavenMorphIcons.DownloadDone else RavenMorphIcons.Download,
            contentDescription = if (isDownloaded) "已下载" else "下载",
            tint = tint,
            size = 20.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            modifier = iconModifier,
        )
    }
}
