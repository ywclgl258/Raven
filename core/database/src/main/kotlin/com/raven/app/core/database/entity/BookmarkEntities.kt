package com.raven.app.core.database.entity

data class PageBookmarkEntity(
    val id: String,
    val siteId: String,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val page: Int,
    val totalPages: Int,
    val scrollOffsetPx: Int,
    val note: String,
    val createdAt: Long,
)

data class TimeBookmarkEntity(
    val id: String,
    val siteId: String,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val label: String,
    val groupName: String,
    val createdAt: Long,
    val endPositionMs: Long? = null,
)

data class ImageFavoriteEntity(
    val id: String,
    val siteId: String,
    val mediaId: String,
    val mediaTitle: String,
    val pageUrl: String,
    val imageUrl: String,
    val pageIndex: Int,
    val addedAt: Long,
)
