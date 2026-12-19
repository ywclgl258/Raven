package com.raven.app.feature.library

import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.OfflineUpscaleProgress
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId

enum class DownloadStatusTab(val label: String) {
    ALL("全部"),
    IN_PROGRESS("进行中"),
    COMPLETED("已完成"),
    ATTENTION("需处理");

    fun matches(status: DownloadStatus): Boolean = when (this) {
        ALL -> true
        IN_PROGRESS -> status.isInProgressBucket()
        COMPLETED -> status == DownloadStatus.COMPLETED
        ATTENTION -> status.needsAttention()
    }
}

enum class DownloadKindFilter(val label: String, val kind: DownloadKind?) {
    ALL("全部类型", null),
    VIDEO("视频", DownloadKind.VIDEO),
    COMIC("漫画", DownloadKind.COMIC),
    PHOTO("写真", DownloadKind.PHOTO),
    AUDIO("音声", DownloadKind.AUDIO),
    NOVEL("小说", DownloadKind.NOVEL),
}

enum class DownloadSort(val label: String) {
    RECENT("最近更新"),
    NEWEST("最近加入"),
    OLDEST("最早加入"),
    TITLE("标题 A–Z"),
    SIZE("大小 · 从大到小"),
    PROGRESS("进度 · 从高到低"),
    QUEUE("下载队列优先级");

    companion object {
        fun fromPreference(raw: String): DownloadSort = entries.firstOrNull { it.name == raw } ?: RECENT
    }
}

enum class DownloadGroupMode(val label: String) {
    NONE("不分组"),
    CUSTOM("自定义分组"),
    TAG("按标签分组"),
    SITE("按站点分组"),
    KIND("按类型分组");

    companion object {
        fun fromPreference(raw: String): DownloadGroupMode = entries.firstOrNull { it.name == raw } ?: NONE
    }
}

data class DownloadTagOption(val key: String, val slug: String, val label: String, val namespace: String, val count: Int)

data class DownloadTagNamespace(val key: String, val label: String, val tagCount: Int)

data class DownloadGroupSummary(val name: String, val itemCount: Int, val completedCount: Int, val totalBytes: Long)

data class DownloadSection(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val items: List<DownloadItem>,
    val isCollapsed: Boolean = false,
)

data class IntegrityAuditDialogState(
    val item: DownloadItem,
    val isChecking: Boolean = false,
    val isRepairing: Boolean = false,
    val audit: GalleryAudit? = null,
    val errorMessage: String? = null,
)

data class DownloadsUiState(
    /** True only until the first real snapshot arrives so the list can show a gated skeleton. */
    val isLoading: Boolean = false,
    val selectedTab: DownloadStatusTab = DownloadStatusTab.ALL,
    val searchQuery: String = "",
    val kindFilter: DownloadKindFilter = DownloadKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val groupFilter: String? = null,
    val filtersExpanded: Boolean = false,
    val sort: DownloadSort = DownloadSort.RECENT,
    val groupMode: DownloadGroupMode = DownloadGroupMode.NONE,
    val tagMatchAll: Boolean = false,
    val selectedTagKeys: Set<String> = emptySet(),
    val selectedTagNamespace: String? = null,
    val availableTags: List<DownloadTagOption> = emptyList(),
    val visibleTags: List<DownloadTagOption> = emptyList(),
    val tagNamespaces: List<DownloadTagNamespace> = emptyList(),
    val tagsByItemId: Map<String, List<DownloadTagOption>> = emptyMap(),
    val sections: List<DownloadSection> = emptyList(),
    val groupSummaries: List<DownloadGroupSummary> = emptyList(),
    val allItems: List<DownloadItem> = emptyList(),
    val allCount: Int = 0,
    val inProgressCount: Int = 0,
    val completedCount: Int = 0,
    val pinnedCompletedCount: Int = 0,
    val cleanableCompletedCount: Int = 0,
    val cleanableCompletedBytes: Long = 0L,
    val attentionCount: Int = 0,
    val activeTransferCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val totalCompletedBytes: Long = 0L,
    val isCleaningCompleted: Boolean = false,
    val items: List<DownloadItem> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val availableGroups: List<String> = emptyList(),
    val networkPolicy: DownloadNetworkPolicy = DownloadNetworkPolicy(),
    val batchProgress: BatchEnqueueProgress = BatchEnqueueProgress(),
    val showBatchBanner: Boolean = false,
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val integrityState: IntegrityAuditDialogState? = null,
    val isSyncingDisk: Boolean = false,
    val upscaleProgress: OfflineUpscaleProgress = OfflineUpscaleProgress(),
    val availableStorageBytes: Long? = null,
    val hasStorageError: Boolean = false,
) {
    val isLowStorage: Boolean
        get() = (availableStorageBytes != null && availableStorageBytes < LOW_STORAGE_THRESHOLD_BYTES) || hasStorageError

    val activeExtraFilterCount: Int
        get() {
            var count = 0
            if (kindFilter != DownloadKindFilter.ALL) count++
            if (siteFilter != null) count++
            if (!groupFilter.isNullOrBlank()) count++
            if (selectedTagKeys.isNotEmpty()) count++
            return count
        }

    fun countForTab(tab: DownloadStatusTab): Int = when (tab) {
        DownloadStatusTab.ALL -> allCount
        DownloadStatusTab.IN_PROGRESS -> inProgressCount
        DownloadStatusTab.COMPLETED -> completedCount
        DownloadStatusTab.ATTENTION -> attentionCount
    }

    companion object {
        const val LOW_STORAGE_THRESHOLD_BYTES: Long = 2L * 1024 * 1024 * 1024
    }
}

internal data class DownloadsControls(
    val selectedTab: DownloadStatusTab = DownloadStatusTab.ALL,
    val searchQuery: String = "",
    val kindFilter: DownloadKindFilter = DownloadKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val groupFilter: String? = null,
    val filtersExpanded: Boolean = false,
    val sort: DownloadSort? = null,
    val groupMode: DownloadGroupMode? = null,
    val tagMatchAll: Boolean? = null,
    val selectedTagKeys: Set<String> = emptySet(),
    val selectedTagNamespace: String? = null,
    val collapsedSectionKeys: Set<String> = emptySet(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val dismissedBatchSignature: String? = null,
    val integrityState: IntegrityAuditDialogState? = null,
    val isSyncingDisk: Boolean = false,
    val isCleaningCompleted: Boolean = false,
)

/** Wrapper passed through Koin `parametersOf(...)` to avoid `@JvmInline value class` boxing issues. */
data class DownloadsParams(val initialSiteId: SiteId? = null)
