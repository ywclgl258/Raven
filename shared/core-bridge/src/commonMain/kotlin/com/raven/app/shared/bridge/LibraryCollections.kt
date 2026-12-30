package com.raven.app.shared.bridge

data class ShelfItemKey(val siteId: String, val kind: String, val targetId: String) {
    val stableKey: String get() = "${siteId.length}:$siteId${kind.length}:$kind$targetId"
}

data class LibraryShelfModel(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val isProtected: Boolean,
    val hidden: Boolean,
    val itemKeys: Set<ShelfItemKey>,
) {
    val itemCount: Int get() = itemKeys.size
}

data class SmartShelfModel(
    val id: String,
    val name: String,
    val siteId: String? = null,
    val kind: String? = null,
    val titleKeyword: String = "",
    val rule: String = "FAVORITES",
    val orderedMatches: List<ShelfItemKey> = emptyList(),
    val downloadIds: Map<ShelfItemKey, String> = emptyMap(),
    val recordTitles: Map<ShelfItemKey, String> = emptyMap(),
    val totalMatches: Int = orderedMatches.size,
) {
    val matches: Set<ShelfItemKey> get() = orderedMatches.toSet()
}

data class LibrarySubscriptionModel(
    val id: String,
    val siteId: String,
    val title: String,
    val unreadCount: Int,
    val lastUpdatedMs: Long,
    val sourceKind: String = "SUMMARY",
) {
    val stableKey: String get() = "${siteId.length}:$siteId${sourceKind.length}:$sourceKind$id"
}

data class LibrarySnapshotModel(
    val favorites: List<FavoriteRecordModel>,
    val downloads: List<LibraryDownloadModel>,
    val shelves: List<LibraryShelfModel>,
    val smartShelves: List<SmartShelfModel>,
    val subscriptions: List<LibrarySubscriptionModel>,
    val hiddenShelfIds: Set<String>,
    val stats: LibraryStatsModel,
)

data class LibraryStatsModel(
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
        val EMPTY: LibraryStatsModel = LibraryStatsModel(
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
