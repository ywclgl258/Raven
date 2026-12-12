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

/**
 * 图集详情页主操作栏（DESIGN_SYSTEM v3.2 §8.3 操作分级）。
 *
 * 单行最多 5 个等权槽位：收藏 / 追更·稍后看 / 离线 / 点赞 / 更多。
 * 「导出 CBZ」与「片单」按 §8.3 收敛进「更多操作」BottomSheet，主栏不再铺设等权工具按钮。
 */
@Composable
internal fun buildGalleryPrimaryActionItems(
    uiState: GalleryDetailUiState,
    item: MediaItem,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onOpenMore: () -> Unit,
): List<RavenDetailActionItem> = buildList {
    add(favoriteActionItem(uiState.isFavorite, onToggleFavorite))
    secondaryCollectionActionItem(
        uiState = uiState,
        item = item,
        onToggleWatchLater = onToggleWatchLater,
        onToggleSeriesFollow = onToggleSeriesFollow,
    )?.let { add(it) }
    offlineActionItem(uiState, onOpenDownloadSheet)?.let { add(it) }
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

/** 追更 / 稍后看二选一；两者都不适用时返回 null，主栏不补位（片单已移入「更多操作」）。 */
private fun secondaryCollectionActionItem(
    uiState: GalleryDetailUiState,
    item: MediaItem,
    onToggleWatchLater: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
): RavenDetailActionItem? = when {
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
    else -> null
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

/** 本地作品没有「下载」入口（导出 CBZ 已移入「更多操作」），主栏不产出该项。 */
private fun offlineActionItem(
    uiState: GalleryDetailUiState,
    onOpenDownloadSheet: () -> Unit,
): RavenDetailActionItem? {
    if (uiState.isLocal) return null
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
