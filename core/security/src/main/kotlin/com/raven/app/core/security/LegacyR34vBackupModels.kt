package com.raven.app.core.security

import com.raven.app.core.model.Shelf
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Wire DTOs for the legacy R34V (`R34VBK01`) backup JSON. Field names/aliases mirror the old
 * serializer exactly; do not rename or reorder `@SerialName` mappings.
 */
@Serializable
internal data class LegacyLibraryBackup(
    val schema: Int = 1,
    val at: Long = 0L,
    val sites: List<LegacySiteBackup> = emptyList(),
    val personal: LegacyPersonalLibrary = LegacyPersonalLibrary(),
    val settings: Map<String, String> = emptyMap(),
)

@Serializable
internal data class LegacySiteBackup(
    val site: String = "",
    val favorites: List<LegacyFavorite> = emptyList(),
    val watches: List<LegacyWatch> = emptyList(),
    val readings: List<LegacyReadingProgress> = emptyList(),
    val subscriptions: List<LegacySubscription> = emptyList(),
    val blocked: List<String> = emptyList(),
    val searches: List<String> = emptyList(),
    val language: String = "ALL",
    val order: String = "SUBSCRIBED",
)

@Serializable
internal data class LegacyFavorite(
    @SerialName("k") val kind: String = "video",
    @SerialName("t") val target: String = "",
    val title: String = "",
    val path: String = "",
    val thumb: String = "",
    @SerialName("sub") val subtitle: String = "",
    @SerialName("at") val at: Long = 0L,
    @SerialName("site") val site: String? = null,
)

@Serializable
internal data class LegacyWatch(
    val id: String = "",
    val title: String = "",
    val thumb: String = "",
    val path: String = "",
    @SerialName("pos") val position: Long = 0L,
    @SerialName("dur") val duration: Long = 0L,
    @SerialName("at") val at: Long = 0L,
    @SerialName("q") val quality: String = "",
    @SerialName("site") val site: String? = null,
    @SerialName("ended") val ended: Boolean? = null,
)

@Serializable
internal data class LegacyVideo(
    val id: String = "",
    val title: String = "",
    val url: String = "",
    val thumb: String = "",
    val duration: String = "",
    val views: String = "",
    val rating: String = "",
    val type: String = "",
    val preview: String = "",
    @SerialName("site") val site: String? = null,
    val mediaKind: String = "VIDEO",
    val thumbWidth: Int = 0,
    val thumbHeight: Int = 0,
    val tagSlugs: List<String>? = null,
)

@Serializable
internal data class LegacyReadingProgress(
    val entry: LegacyVideo = LegacyVideo(),
    val page: Int = 1,
    val pages: Int = 1,
    val pageUrl: String = "",
    val at: Long = 0L,
    val offset: Int = 0,
)

@Serializable
internal data class LegacySubscription(
    val slug: String = "",
    val label: String = "",
    val url: String = "",
    val site: String? = null,
    val at: Long = 0L,
)

@Serializable
internal data class LegacyPersonalLibrary(
    val shelves: List<LegacyShelf> = listOf(LegacyShelf(id = Shelf.WATCH_LATER_ID, name = "稍后看")),
    val bookmarks: List<LegacyPageBookmark> = emptyList(),
    val readerModes: Map<String, String> = emptyMap(),
    val inboxes: Map<String, LegacySubscriptionInbox> = emptyMap(),
    val savedSearches: List<LegacySavedSearch> = emptyList(),
    val searchUpdates: Map<String, LegacySavedSearchInbox> = emptyMap(),
    val smartShelves: List<LegacySmartShelf> = emptyList(),
    val timeBookmarks: List<LegacyTimeBookmark> = emptyList(),
    val playbackPreferences: Map<String, LegacyPlaybackPreferences> = emptyMap(),
    val readerPreferences: Map<String, LegacyReaderPreferences> = emptyMap(),
    val readingBehaviors: Map<String, LegacyReadingBehavior> = emptyMap(),
    val imageFavorites: List<LegacyImageFavorite> = emptyList(),
)

@Serializable
internal data class LegacyShelfEntry(
    val video: LegacyVideo = LegacyVideo(),
    val completed: Boolean = false,
    val at: Long = 0L,
    val addedAt: Long = 0L,
)

@Serializable
internal data class LegacyShelf(
    val id: String = "",
    val name: String = "",
    val entries: List<LegacyShelfEntry> = emptyList(),
    val note: String = "",
    val pinned: Boolean = false,
    val coverKey: String = "",
    val modifiedAt: Long = 0L,
)

@Serializable
internal data class LegacyPageBookmark(
    val video: LegacyVideo = LegacyVideo(),
    val page: Int = 1,
    val offset: Int = 0,
    val at: Long = 0L,
)

@Serializable
internal data class LegacyInboxEntry(
    val video: LegacyVideo = LegacyVideo(),
    val read: Boolean = false,
    val at: Long = 0L,
)

@Serializable
internal data class LegacySubscriptionInbox(
    val known: Map<String, List<String>> = emptyMap(),
    val entries: List<LegacyInboxEntry> = emptyList(),
)

@Serializable
internal data class LegacyAdvancedFilter(
    val year: Int = 0,
    val month: Int = 0,
    val minDurationSec: Int = 0,
    val maxDurationSec: Int = 0,
    val brand: String = "",
    val category: String = "",
    val minRating: Int = 0,
    val minPages: Int = 0,
    val maxPages: Int = 0,
)

@Serializable
internal data class LegacySavedSearch(
    val id: String? = null,
    val name: String = "",
    val query: String = "",
    val sources: List<String> = emptyList(),
    val category: String = "",
    val languages: Map<String, String> = emptyMap(),
    val includeTags: List<String> = emptyList(),
    val excludeTags: List<String> = emptyList(),
    val filter: LegacyAdvancedFilter = LegacyAdvancedFilter(),
    val singleSiteScope: String? = null,
)

@Serializable
internal data class LegacySavedSearchInbox(
    val conditionKey: String = "",
    val known: Map<String, List<String>> = emptyMap(),
    val entries: List<LegacyInboxEntry> = emptyList(),
)

@Serializable
internal data class LegacySmartShelf(
    val id: String = "",
    val name: String = "",
    val rule: String = "UNFINISHED",
    val category: String = "",
    val source: String = "",
)

@Serializable
internal data class LegacyTimeBookmark(
    val id: String = "",
    val video: LegacyVideo = LegacyVideo(),
    val positionMs: Long = 0L,
    val note: String = "",
    val group: String = "",
    val at: Long = 0L,
)

@Serializable
internal data class LegacyPlaybackPreferences(
    val defaultRate: Float = 1.0f,
    val holdRate: Float = 2.0f,
    val seekStepMs: Long = 10_000L,
    val gestureRangeMs: Long = 120_000L,
)

@Serializable
internal data class LegacyReaderPreferences(
    val mode: String = "",
    val fit: String = "WIDTH",
    val start: String = "RESUME",
    val cropPercent: Int = 0,
    val doubleCover: Boolean = true,
)

@Serializable
internal data class LegacyReadingBehavior(
    val volumeKeys: Boolean = true,
    val reverseVolume: Boolean = false,
    val autoPageSeconds: Int = 0,
    val slideshowSeconds: Int = 0,
    val brightnessPercent: Int = -1,
    val keepAwake: Boolean = false,
    val originalImages: Boolean = false,
)

@Serializable
internal data class LegacyImageFavorite(
    val video: LegacyVideo = LegacyVideo(),
    val page: Int = 1,
    val pageUrl: String = "",
    val imageUrl: String = "",
    val at: Long = 0L,
)
