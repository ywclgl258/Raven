package com.raven.app.feature.browse

import androidx.compose.runtime.Immutable
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.MediaItem

/**
 * 卡片状态与操作的公开承载类型：收藏键、下载态、片库选择与卡片动作。
 * Home / SiteFeed 等公开屏幕入口用它收口参数，内部再映射为共享的 [BrowseCardActions]。
 */
@Immutable
data class BrowseCardBundle(
    val favoriteKeys: Set<String> = emptySet(),
    val downloadStates: Map<String, MediaCardDownloadState> = emptyMap(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectedShelfIds: Set<String> = emptySet(),
    val onToggleWatchLater: (MediaItem) -> Unit = {},
    val onToggleFavorite: ((MediaItem) -> Unit)? = null,
    val onDownloadMedia: ((MediaItem) -> Unit)? = null,
    val onInspectShelfTarget: (MediaItem?) -> Unit = {},
    val onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit = { _, _, _ -> },
    val onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit = { _, _ -> },
)

/** 映射到模块内共享的卡片动作包，保持字段一一对应。 */
internal fun BrowseCardBundle.toCardActions(): BrowseCardActions = BrowseCardActions(
    onToggleWatchLater = onToggleWatchLater,
    favoriteKeys = favoriteKeys,
    downloadStates = downloadStates,
    onToggleFavorite = onToggleFavorite,
    onDownloadMedia = onDownloadMedia,
    shelves = shelves,
    selectedShelfIds = selectedShelfIds,
    onInspectShelfTarget = onInspectShelfTarget,
    onToggleShelfMembership = onToggleShelfMembership,
    onCreateShelfAndAdd = onCreateShelfAndAdd,
)
