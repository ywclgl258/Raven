package com.raven.app.core.database.entity

import com.raven.app.core.model.MediaKind

data class WatchProgressEntity(
    val siteId: String,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val completed: Boolean,
    val quality: String?,
)

data class ReadingProgressEntity(
    val siteId: String,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val kind: MediaKind,
    val currentPage: Int,
    val totalPages: Int,
    val scrollOffsetPx: Int,
    val updatedAt: Long,
    val completed: Boolean,
    val seriesId: String? = null,
    val seriesTitle: String? = null,
    val seriesUrl: String? = null,
)
