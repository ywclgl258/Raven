package com.raven.app.core.database.domain

import com.raven.app.core.model.SiteId

data class LibrarySearchHit(
    val source: LibrarySearchSource,
    val siteId: SiteId?,
    val targetId: String,
    val mediaId: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val url: String = "",
    val pageNumber: Int = 0,
    val positionMs: Long = -1,
)

enum class LibrarySearchSource {
    FAVORITE,
    LIKED_MEDIA,
    SMART_SHELF,
    SHELF,
    SHELF_ITEM,
    WATCH_PROGRESS,
    READING_PROGRESS,
    TIME_BOOKMARK,
    PAGE_BOOKMARK,
    IMAGE_FAVORITE,
    DOWNLOAD,
    SERIES_FOLLOW,
    LOCAL_METADATA,
    TAG_TRANSLATION,
    OTHER,
}
