package com.raven.app.core.database.model

import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.TagRef
import kotlinx.serialization.Serializable

/**
 * Cross-process browse scroll restoration anchor persisted in `browse_positions` (32 per site).
 */
@Serializable
data class BrowsePosition(
    val positionKey: String,
    val siteId: SiteId? = null,
    val workId: String,
    val throughPage: Int,
    val shelfId: String = "",
    val updatedAt: Long,
)

/**
 * Shelf paired with lightweight aggregate counts and preview covers for Library cards.
 */
data class ShelfWithSummary(
    val shelf: Shelf,
    val itemCount: Int,
    val completedCount: Int,
    val previewCoverUrls: List<String> = emptyList(),
)

/**
 * Evaluated dynamic entry produced by `SmartShelfEvaluator`.
 */
data class SmartShelfEntry(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val kind: MediaKind,
    val lastActivityAt: Long = 0L,
    val addedAt: Long = 0L,
    val progressFraction: Float? = null,
    val started: Boolean = false,
    val completed: Boolean = false,
    val isOffline: Boolean = false,
    val downloadStatus: DownloadStatus? = null,
    val tags: List<TagRef> = emptyList(),
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
}

data class SmartShelfOverview(
    val shelf: SmartShelf,
    val matchCount: Int,
    val previewCoverUrls: List<String>,
)

/**
 * Structured preview counts shown before applying an encrypted backup restore.
 */
data class BackupSummary(
    val schemaVersion: Int,
    val exportedAt: Long,
    val appVersion: String,
    val watchHistoryCount: Int,
    val readingHistoryCount: Int,
    val favoritesCount: Int,
    val shelvesCount: Int,
    val shelfItemsCount: Int,
    val smartShelvesCount: Int,
    val pageBookmarksCount: Int,
    val timeBookmarksCount: Int,
    val imageFavoritesCount: Int,
    val tagSubscriptionsCount: Int,
    val seriesFollowsCount: Int = 0,
    val savedSearchesCount: Int,
    val updateInboxCount: Int,
    val blockedTermsCount: Int,
    val searchHistoryCount: Int,
    val customTagTranslationsCount: Int = 0,
) {
    val totalHistoryCount: Int get() = watchHistoryCount + readingHistoryCount
    val totalBookmarksCount: Int get() = pageBookmarksCount + timeBookmarksCount
}

/**
 * Live entry counts across all three persisted/bundled tag dictionary tiers.
 */
data class TagDictionaryStats(
    val builtInCount: Int,
    val communityCount: Int,
    val customCount: Int,
) {
    val totalCount: Int get() = builtInCount + communityCount + customCount
}
