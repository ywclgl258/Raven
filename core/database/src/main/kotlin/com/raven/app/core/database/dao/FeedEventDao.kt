package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.FeedEventEntity

/** Append-only log of local feed interactions used for exposure dedup and later ranking signals. */
interface FeedEventDao {
    suspend fun insertAll(events: List<FeedEventEntity>)

    suspend fun count(): Int

    suspend fun keysOfTypeSince(eventType: String, since: Long): List<String>

    /** Blocked works stay suppressed until the user clears them, so they carry no time window. */
    suspend fun keysOfType(eventType: String): List<String>

    suspend fun deleteOlderThan(cutoff: Long, keepType: String): Int

    suspend fun deleteBeyondKeep(keep: Int, keepType: String): Int

    suspend fun deleteBlockedBeyondKeep(keep: Int, blockType: String): Int


    suspend fun deleteAllOfType(eventType: String): Int

    suspend fun deleteAll()
}
