package com.raven.app.feature.library

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

/** Unfinished watch or reading activity displayed on the Profile hub. */
data class ProfileContinueItem(
    val siteId: SiteId,
    val siteLabel: String,
    val workId: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val progressFraction: Float,
    val resumeLabel: String,
    val updatedAt: Long,
    val resumePage: Int = 1,
    val mediaItem: MediaItem,
    val chapterTitle: String? = null,
) {
    val compositeKey: String get() = "${siteId.value}:$workId"
}

enum class ProfileHeroSource {
    CONTINUE_ACTIVITY,
    WATCH_LATER_FALLBACK,
}

/** The newest matching unfinished work, with Watch Later as a fallback. */
data class ProfileHeroItem(
    val source: ProfileHeroSource,
    val siteId: SiteId,
    val siteLabel: String,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String,
    val progressFraction: Float?,
    val statusBadge: String,
    val resumeCaption: String,
    val ctaLabel: String,
    val resumePage: Int = 1,
    val mediaItem: MediaItem,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
}

data class ProfileUiState(
    val isLoading: Boolean = false,
    val selectedFilter: LibraryMediaFilter = LibraryMediaFilter.ALL,
    val activeSite: SiteDescriptor? = null,
    val activeSiteSupportsAccount: Boolean = false,
    val isIncognito: Boolean = false,
    val webDavLastSyncAt: Long = 0L,
    val webDavHasConflict: Boolean = false,
    val heroItem: ProfileHeroItem? = null,
    val continueItems: List<ProfileContinueItem> = emptyList(),
    val shelfContinueItems: List<ProfileContinueItem> = emptyList(),
    val watchLaterItems: List<ShelfItem> = emptyList(),
    val unfinishedSmartShelfId: String? = null,
    val unreadInboxCount: Int = 0,
    val totalHistoryCount: Int = 0,
    val tagSubscriptionCount: Int = 0,
    val siteLabels: Map<SiteId, String> = emptyMap(),
) {
    val hasAnyContent: Boolean
        get() = heroItem != null || continueItems.isNotEmpty() || watchLaterItems.isNotEmpty()
}
