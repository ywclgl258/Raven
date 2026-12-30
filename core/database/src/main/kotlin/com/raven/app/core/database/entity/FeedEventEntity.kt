package com.raven.app.core.database.entity

/**
 * One locally recorded feed interaction (currently the recommendation exposure) for a work.
 *
 * The table is append-only and deliberately device-local: it is excluded from the encrypted
 * backup payload and pruned by the rolling retention cleanup in the feed-event repository.
 */
data class FeedEventEntity(
    val id: Long = 0L,
    val siteId: String,
    val mediaId: String,
    val eventType: String,
    val occurredAt: Long,
)
