package com.raven.app.core.database.entity

/**
 * One reading-time interval per work (v18). `media_kind` is a `ReadingSessionKind` string;
 * `media_title` is a snapshot so statistics survive library cleanup.
 */
data class ReadingSessionEntity(
    val id: Long = 0L,
    val siteId: String,
    val mediaId: String,
    val mediaTitle: String = "",
    val mediaKind: String,
    val startedAt: Long,
    val durationMs: Long,
    val pagesRead: Int = 0,
)
