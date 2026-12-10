package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One locally recorded feed interaction (currently the recommendation exposure) for a work.
 *
 * The table is append-only and deliberately device-local: it is excluded from the encrypted
 * backup payload and pruned by the rolling retention cleanup in the feed-event repository.
 */
@Entity(
    tableName = "feed_events",
    indices = [
        Index(value = ["site_id", "media_id"]),
        Index(value = ["occurred_at"]),
    ],
)
data class FeedEventEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "event_type") val eventType: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
)
