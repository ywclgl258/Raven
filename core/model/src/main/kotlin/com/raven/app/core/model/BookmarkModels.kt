package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class PageBookmark(
    val id: String,
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val page: Int,
    val totalPages: Int = 0,
    val scrollOffsetPx: Int = 0,
    val note: String = "",
    val createdAt: Long = 0L,
)

@Serializable
data class TimeBookmark(
    val id: String,
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val positionMs: Long,
    val durationMs: Long = 0L,
    val label: String = "",
    val groupName: String = "",
    val createdAt: Long = 0L,
    val endPositionMs: Long? = null,
)

@Serializable
data class ImageFavorite(
    val id: String,
    val siteId: SiteId,
    val mediaId: String,
    val mediaTitle: String,
    val pageUrl: String,
    val imageUrl: String,
    val pageIndex: Int,
    val addedAt: Long = 0L,
)
