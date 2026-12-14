package com.raven.app.feature.browse

import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.model.MediaItem

/**
 * 双类型结果网格的逐卡分流（跨站结果与 PixiBB 等双媒体站的单站结果共用）：
 * 视频卡用观看进度，图集卡用阅读进度、比例缓存与真实类型角标，避免两处布局复制。
 */
internal fun LazyStaggeredGridScope.mixedKindCards(
    items: List<MediaItem>,
    keyPrefix: String,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    videoProgress: (MediaItem) -> Float?,
    galleryProgress: (MediaItem) -> Float?,
    badgeText: (MediaItem) -> String?,
    aspectRatioCache: MutableMap<String, Float>,
) {
    items(
        items = items,
        key = { "$keyPrefix${it.browseKey}" },
        contentType = { it.kind },
    ) { item ->
        val cardModifier = if (LocalMotionReduced.current) Modifier else Modifier.animateItem(fadeInSpec = null)
        val badge = badgeText(item)
        if (item.kind.isVideo) {
            RavenVideoCard(
                item = item,
                onClick = { onItemClick(item) },
                onLongClick = { onItemLongClick(item) },
                progressFraction = videoProgress(item),
                badgeText = badge,
                modifier = cardModifier,
            )
        } else {
            RavenGalleryCard(
                item = item,
                onClick = { onItemClick(item) },
                onLongClick = { onItemLongClick(item) },
                aspectRatioOverride = aspectRatioCache[item.browseKey],
                onAspectRatioResolved = { recordBoundedAspectRatio(aspectRatioCache, item.browseKey, it) },
                progressFraction = galleryProgress(item),
                badgeText = badge,
                modifier = cardModifier,
            )
        }
    }
}

/** 图集卡角标：语言标记优先，其次站点提供的 extra 角标。 */
internal fun MediaItem.mixedKindBadge(): String? =
    language?.takeIf { it.isNotBlank() } ?: extra["badge"]?.takeIf { it.isNotBlank() }

