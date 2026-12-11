package com.raven.app.feature.browse

import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.MediaItem

/** 媒体卡片长按后书架面板所需的货架状态与回调。 */
internal data class MediaCardShelfActions(
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectedShelfIds: Set<String> = emptySet(),
    val onInspectShelfTarget: (MediaItem?) -> Unit = {},
    val onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit = { _, _, _ -> },
    val onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit = { _, _ -> },
)
