package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class FavoriteKind {
    VIDEO, COMIC, PHOTO, AUDIO, NOVEL, TAG, AUTHOR, CHARACTER;

    val isMediaWork: Boolean
        get() = this == VIDEO || this == COMIC || this == PHOTO || this == AUDIO || this == NOVEL
}

@Serializable
data class LikedMedia(
    val siteId: SiteId,
    val mediaId: String,
    val kind: MediaKind,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val authorName: String = "",
    val tags: List<TagRef> = emptyList(),
    val likedAt: Long = 0L,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
}

@Serializable
data class LikedTagWeight(
    val tag: TagRef,
    val weight: Double,
    val normalizedWeight: Float,
    val likeCount: Int,
    val lastLikedAt: Long,
)

/**
 * Stable identifiers for first-use interactive feature tutorials persisted in DataStore.
 */
object FeatureTutorialIds {
    const val HOME_BROWSE: String = "home_browse"
    const val DETAIL_ACTIONS: String = "detail_actions"
    const val READER_SERIAL: String = "reader_serial"
    const val LIBRARY_HUB: String = "library_hub"
    const val SEARCH_DISCOVER: String = "search_discover"
    const val SUBSCRIPTIONS_TAGS: String = "subscriptions_tags"

    val ALL: Set<String> = setOf(
        HOME_BROWSE,
        DETAIL_ACTIONS,
        READER_SERIAL,
        LIBRARY_HUB,
        SEARCH_DISCOVER,
        SUBSCRIPTIONS_TAGS,
    )
}

@Serializable
data class FavoriteItem(
    val siteId: SiteId,
    val targetId: String,
    val kind: FavoriteKind,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val addedAt: Long,
    val extra: Map<String, String> = emptyMap(),
) {
    val compositeKey: String get() = "${siteId.value}:${kind.name}:$targetId"
}

@Serializable
data class Shelf(
    val id: String,
    val name: String,
    val note: String = "",
    val isPinned: Boolean = false,
    val isSystem: Boolean = false,
    val coverCompositeKey: String? = null,
    val createdAt: Long = 0L,
    val modifiedAt: Long = createdAt,
    val isHidden: Boolean = false,
) {
    /** Only the built-in shelf has a contextual name; never rewrite user names. */
    fun pickerName(hasAccountWatchLater: Boolean): String =
        if (hasAccountWatchLater && isSystem && id == WATCH_LATER_ID) LOCAL_WATCH_LATER_LABEL else name

    companion object {
        const val WATCH_LATER_ID: String = "watch-later"
        const val LOCAL_WATCH_LATER_LABEL: String = "本地稍后看"
    }
}

@Serializable
data class ShelfItem(
    val shelfId: String,
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val kind: MediaKind,
    val title: String,
    val coverUrl: String = "",
    val position: Int = 0,
    val addedAt: Long = 0L,
    val completed: Boolean = false,
    val durationSeconds: Int? = null,
    val pageCount: Int? = null,
    val completionChangedAt: Long? = null,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
}

@Serializable
enum class SmartShelfRule {
    UNFINISHED,
    OFFLINE_UNSEEN,
    RECENT,
}

@Serializable
data class SmartShelf(
    val id: String,
    val name: String,
    val rule: SmartShelfRule,
    val mediaKindFilter: MediaKind? = null,
    val siteIdFilter: SiteId? = null,
    val isPinned: Boolean = false,
    val createdAt: Long = 0L,
    val filterSpec: SmartShelfFilterSpec = SmartShelfFilterSpec(),
)

@Serializable
data class BlockedTerm(
    val siteId: SiteId,
    val term: String,
    val createdAt: Long = 0L,
)
