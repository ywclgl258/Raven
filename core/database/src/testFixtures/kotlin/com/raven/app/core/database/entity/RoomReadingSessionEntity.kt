package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "reading_sessions",
    indices = [
        Index(value = ["media_kind", "started_at"], orders = [Index.Order.ASC, Index.Order.DESC]),
        Index(value = ["site_id", "media_id", "started_at"], orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC]),
    ],
)
data class RoomReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "media_title", defaultValue = "''") val mediaTitle: String,
    @ColumnInfo(name = "media_kind") val mediaKind: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "pages_read", defaultValue = "0") val pagesRead: Int,
) {
    fun toRecord() = ReadingSessionEntity(
        id = id,
        siteId = siteId,
        mediaId = mediaId,
        mediaTitle = mediaTitle,
        mediaKind = mediaKind,
        startedAt = startedAt,
        durationMs = durationMs,
        pagesRead = pagesRead,
    )
}

internal fun ReadingSessionEntity.toRoomRow() = RoomReadingSessionEntity(
    id = id,
    siteId = siteId,
    mediaId = mediaId,
    mediaTitle = mediaTitle,
    mediaKind = mediaKind,
    startedAt = startedAt,
    durationMs = durationMs,
    pagesRead = pagesRead,
)
