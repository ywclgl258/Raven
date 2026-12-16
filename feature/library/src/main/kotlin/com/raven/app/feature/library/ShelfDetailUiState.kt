package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf

/** Target selector for [ShelfDetailViewModel]: either a custom/system [Shelf] or a dynamic [SmartShelf]. */
sealed interface ShelfDetailTarget {
    val id: String

    data class Custom(val shelfId: String) : ShelfDetailTarget {
        override val id: String get() = shelfId
    }

    data class Smart(val smartShelfId: String) : ShelfDetailTarget {
        override val id: String get() = smartShelfId
    }
}

enum class ShelfCompletionFilter(val label: String) {
    ALL("全部状态"),
    UNCOMPLETED("未完成"),
    COMPLETED("已完成"),
}

enum class ShelfAddedWindow(val label: String, val windowMs: Long?) {
    ALL("全部时间", null),
    DAYS_7("近 7 天", 7L * 24L * 60L * 60L * 1000L),
    DAYS_30("近 30 天", 30L * 24L * 60L * 60L * 1000L),
    DAYS_90("近 90 天", 90L * 24L * 60L * 60L * 1000L),
}

enum class ShelfViewSort(val label: String) {
    MANUAL("手动顺序"),
    NEWEST("最新加入"),
    OLDEST("最早加入"),
    TITLE_AZ("标题 A-Z"),
}

/** Unified row model rendered on both [ShelfDetailScreen] and [SmartShelfDetailScreen]. */
data class ShelfEntryUi(
    val siteId: SiteId,
    val siteLabel: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val position: Int,
    val addedAt: Long,
    val lastActivityAt: Long,
    val completed: Boolean,
    val progressFraction: Float?,
    val resumePage: Int,
    val isOfflineReady: Boolean,
    val downloadStatus: DownloadStatus?,
    val mediaItem: MediaItem,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
}

/** Offline preparation readiness breakdown displayed inside the Offline Preparation `RavenBottomSheet`. */
data class OfflinePreparationSummary(
    val readyItems: List<ShelfEntryUi> = emptyList(),
    val queuedItems: List<ShelfEntryUi> = emptyList(),
    val missingItems: List<ShelfEntryUi> = emptyList(),
    val fileOnlyAudioCount: Int = 0,
) {
    val totalCount: Int get() = readyItems.size + queuedItems.size + missingItems.size + fileOnlyAudioCount
}

/** One-shot navigation event emitted when a sequential playback/reading queue starts. */
data class ShelfQueueLaunchEvent(
    val firstItem: MediaItem,
    val queueToken: String,
    val offlineOnly: Boolean,
    val skippedCount: Int = 0,
    val attempt: Int = 0,
)

data class ShelfDetailFilterState(
    val searchQuery: String = "",
    val completionFilter: ShelfCompletionFilter = ShelfCompletionFilter.ALL,
    val mediaKindFilter: MediaKind? = null,
    val siteIdFilter: SiteId? = null,
    val addedWindow: ShelfAddedWindow = ShelfAddedWindow.ALL,
    val viewSort: ShelfViewSort = ShelfViewSort.MANUAL,
) {
    val hasActiveFilters: Boolean
        get() = searchQuery.isNotBlank() ||
            completionFilter != ShelfCompletionFilter.ALL ||
            mediaKindFilter != null ||
            siteIdFilter != null ||
            addedWindow != ShelfAddedWindow.ALL
}

data class ShelfDetailUiState(
    val isSmartShelf: Boolean = false,
    val shelf: Shelf? = null,
    val smartShelf: SmartShelf? = null,
    val isNotFound: Boolean = false,
    val title: String = "",
    val note: String = "",
    val totalItemCount: Int = 0,
    val completedCount: Int = 0,
    val allEntries: List<ShelfEntryUi> = emptyList(),
    val visibleEntries: List<ShelfEntryUi> = emptyList(),
    val filterState: ShelfDetailFilterState = ShelfDetailFilterState(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val allSiteOptions: List<SiteFilterOption> = emptyList(),
    val offlinePrep: OfflinePreparationSummary = OfflinePreparationSummary(),
    val batchProgress: BatchEnqueueProgress = BatchEnqueueProgress(),
    val pendingLaunch: ShelfQueueLaunchEvent? = null,
    internal val visibility: PrivateLibraryVisibility? = null,
    val deleted: Boolean = false,
    val message: String? = null,
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
) {
    val canManualReorder: Boolean
        get() = !isSmartShelf &&
            filterState.viewSort == ShelfViewSort.MANUAL &&
            !filterState.hasActiveFilters
}

internal data class ShelfEphemeralState(
    val pendingLaunch: ShelfQueueLaunchEvent? = null,
    val launchFailed: Boolean = false,
    val deleted: Boolean = false,
    val message: String? = null,
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
)
