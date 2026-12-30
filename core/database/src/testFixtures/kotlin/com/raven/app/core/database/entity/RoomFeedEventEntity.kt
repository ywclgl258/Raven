package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "feed_events",
    indices = [
        Index(value = ["site_id", "media_id"]),
        Index(value = ["occurred_at"]),
    ],
)
data class RoomFeedEventEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "event_type") val eventType: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
) {
    fun toRecord() = FeedEventEntity(
        id = id,
        siteId = siteId,
        mediaId = mediaId,
        eventType = eventType,
        occurredAt = occurredAt,
    )
}

internal fun FeedEventEntity.toRoomRow() = RoomFeedEventEntity(
    id = id,
    siteId = siteId,
    mediaId = mediaId,
    eventType = eventType,
    occurredAt = occurredAt,
)
