package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.unit.Dp
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

/** 片单详情的筛选回调集合。 */
internal data class ShelfDetailFilterActions(
    val onSelectCompletion: (ShelfCompletionFilter) -> Unit,
    val onSelectMediaKind: (MediaKind?) -> Unit,
    val onSelectSite: (SiteId?) -> Unit,
    val onSelectAddedWindow: (ShelfAddedWindow) -> Unit,
    val onResetFilters: () -> Unit,
)

/** 条目级操作：手动排序、标记完成、多选与移出片单。 */
internal data class ShelfDetailEntryActions(
    val onMoveUp: (SiteId, String) -> Unit,
    val onMoveDown: (SiteId, String) -> Unit,
    val onToggleCompleted: (ShelfEntryUi) -> Unit,
    val onRemoveItem: (SiteId, String) -> Unit,
    val onToggleSelectionMode: () -> Unit = {},
    val onToggleSelectEntry: (ShelfEntryUi) -> Unit = {},
    val onSelectAllVisible: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onRemoveSelected: () -> Unit = {},
    val onMarkSelectedCompleted: (Boolean) -> Unit = {},
)

/** 队列播放与批量下载入口。 */
internal data class ShelfDetailQueueActions(
    val onStartOnlineQueue: () -> Unit,
    val onStartOfflineQueue: () -> Unit,
    val onEnqueueMissingDownloads: () -> Unit,
    val onCancelBatchDownload: () -> Unit,
)

/** 片单元数据编辑与删除。 */
internal data class ShelfDetailMetadataActions(
    val onSaveCustomMetadata: ((name: String, note: String, isPinned: Boolean, coverKey: String?, clearCover: Boolean) -> Unit)?,
    val onSaveSmartMetadata: ((name: String, rule: SmartShelfRule, kind: MediaKind?, siteId: SiteId?, isPinned: Boolean, filterSpec: SmartShelfFilterSpec) -> Unit)?,
    val onDeleteShelf: () -> Unit,
)

/** 列表滚动位置与顶栏磨砂进度。 */
internal data class ShelfDetailScrollState(
    val effectiveSearchExpanded: Boolean,
    val listState: LazyListState,
    val listTopPadding: Dp,
    val scrollFraction: Float,
    val topBarFrostedFraction: Float,
    val topBarHeightPx: MutableIntState,
)
