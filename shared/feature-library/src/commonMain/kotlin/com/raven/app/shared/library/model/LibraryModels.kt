package com.raven.app.shared.library.model

import androidx.compose.runtime.Immutable
import com.raven.app.shared.bridge.FavoriteRecordModel

/** Protected built-in shelf ID that cannot be deleted by users or cleanup routines. */
const val WATCH_LATER_SHELF_ID: String = "watch-later"

/** Top-level navigation tabs for the Raven v2 Library workspace. */
enum class LibraryTab(val label: String) {
    FAVORITES("收藏"),
    SHELVES("书架"),
    SMART_SHELVES("智能书架"),
    DOWNLOADS("下载"),
    SUBSCRIPTIONS("订阅"),
    STATS("统计"),
}

/** UI-facing favorite record mirrored to Rust SQLite `favorites` and FTS4 index. */
@Immutable
data class LibraryFavoriteItem(
    val siteId: String,
    val kind: String,
    val targetId: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val addedAt: Long,
    val extra: String = "{}",
) {
    val key: String get() = "$siteId|$kind|$targetId"

    fun toRecordModel(): FavoriteRecordModel = FavoriteRecordModel(
        siteId = siteId,
        kind = kind,
        targetId = targetId,
        title = title,
        url = url,
        coverUrl = coverUrl,
        addedAt = addedAt,
        extra = extra,
    )

    companion object {
        fun fromRecordModel(record: FavoriteRecordModel): LibraryFavoriteItem = LibraryFavoriteItem(
            siteId = record.siteId,
            kind = record.kind,
            targetId = record.targetId,
            title = record.title,
            url = record.url,
            coverUrl = record.coverUrl,
            addedAt = record.addedAt,
            extra = record.extra,
        )
    }
}

/** Manual shelf summary; [WATCH_LATER_SHELF_ID] is permanently protected against deletion. */
@Immutable
data class ShelfSummary(
    val id: String,
    val name: String,
    val itemKeys: Set<String> = emptySet(),
    val createdAtMs: Long = 0L,
) {
    val isProtected: Boolean get() = id == WATCH_LATER_SHELF_ID
    val itemCount: Int get() = itemKeys.size
}

/** Dynamic smart-shelf filter rule evaluated purely against [LibraryFavoriteItem]. */
@Immutable
data class SmartShelfRule(
    val id: String,
    val name: String,
    val siteId: String? = null,
    val kind: String? = null,
    val titleKeyword: String = "",
) {
    /** Returns true when [item] satisfies every non-blank filter criterion in this rule. */
    fun matches(item: LibraryFavoriteItem): Boolean {
        val requiredSite = siteId?.trim()?.takeIf { it.isNotEmpty() }
        if (requiredSite != null && !item.siteId.equals(requiredSite, ignoreCase = true)) {
            return false
        }
        val requiredKind = kind?.trim()?.takeIf { it.isNotEmpty() }
        if (requiredKind != null && !item.kind.equals(requiredKind, ignoreCase = true)) {
            return false
        }
        val keyword = titleKeyword.trim()
        if (keyword.isNotEmpty() && !item.title.contains(keyword, ignoreCase = true)) {
            return false
        }
        return true
    }
}

/** Media categories tracked by the offline download queue. */
enum class DownloadMediaKind(val label: String) {
    VIDEO("视频"),
    COMIC("漫画"),
    AUDIO("音频"),
    NOVEL("小说"),
}

/** Lifecycle status for an offline download item. */
enum class DownloadStatus(val label: String) {
    QUEUED("排队中"),
    RUNNING("下载中"),
    PAUSED("已暂停"),
    COMPLETED("已完成"),
    FAILED("失败"),
}

/** Single offline download task with [pinnedKeep] immunity from auto-cleanup. */
@Immutable
data class DownloadItemState(
    val id: String,
    val title: String,
    val siteId: String,
    val kind: DownloadMediaKind,
    val status: DownloadStatus,
    val progress: Float,
    val pinnedKeep: Boolean = false,
    val sourceRoot: String = "PRIVATE",
    val sizeBytes: Long = 0L,
    val localPath: String? = null,
)

/** Summary of a followed creator, series, or feed subscription. */
@Immutable
data class SubscriptionSummary(
    val id: String,
    val siteId: String,
    val title: String,
    val unreadCount: Int,
    val lastUpdatedMs: Long,
)

/** Aggregated telemetry displayed in the Library stats tab. */
@Immutable
data class LibraryStatsSnapshot(
    val favoriteCount: Int,
    val shelfCount: Int,
    val smartShelfCount: Int,
    val downloadTotalCount: Int,
    val downloadCompletedCount: Int,
    val downloadPinnedCount: Int,
    val downloadTotalBytes: Long,
    val unreadSubscriptionCount: Int,
    val favoritesByKind: Map<String, Int>,
    val favoritesBySite: Map<String, Int>,
) {
    companion object {
        val EMPTY: LibraryStatsSnapshot = LibraryStatsSnapshot(
            favoriteCount = 0,
            shelfCount = 0,
            smartShelfCount = 0,
            downloadTotalCount = 0,
            downloadCompletedCount = 0,
            downloadPinnedCount = 0,
            downloadTotalBytes = 0L,
            unreadSubscriptionCount = 0,
            favoritesByKind = emptyMap(),
            favoritesBySite = emptyMap(),
        )
    }
}

/** Computes a deterministic [LibraryStatsSnapshot] from current library collections. */
fun computeLibraryStats(
    favorites: List<LibraryFavoriteItem>,
    shelves: List<ShelfSummary>,
    smartShelves: List<SmartShelfRule>,
    downloads: List<DownloadItemState>,
    subscriptions: List<SubscriptionSummary>,
): LibraryStatsSnapshot = LibraryStatsSnapshot(
    favoriteCount = favorites.size,
    shelfCount = shelves.size,
    smartShelfCount = smartShelves.size,
    downloadTotalCount = downloads.size,
    downloadCompletedCount = downloads.count { it.status == DownloadStatus.COMPLETED },
    downloadPinnedCount = downloads.count { it.pinnedKeep },
    downloadTotalBytes = downloads.sumOf { it.sizeBytes },
    unreadSubscriptionCount = subscriptions.sumOf { it.unreadCount.coerceAtLeast(0) },
    favoritesByKind = favorites.groupingBy { it.kind }.eachCount(),
    favoritesBySite = favorites.groupingBy { it.siteId }.eachCount(),
)
