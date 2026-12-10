package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.raven.app.core.database.entity.FeedEventEntity

/** Append-only log of local feed interactions used for exposure dedup and later ranking signals. */
@Dao
interface FeedEventDao {
    @Insert
    suspend fun insertAll(events: List<FeedEventEntity>)

    @Query("SELECT COUNT(*) FROM feed_events")
    suspend fun count(): Int

    @Query(
        "SELECT DISTINCT site_id || ':' || media_id FROM feed_events " +
            "WHERE event_type = :eventType AND occurred_at >= :since",
    )
    suspend fun keysOfTypeSince(eventType: String, since: Long): List<String>

    /** Blocked works stay suppressed until the user clears them, so they carry no time window. */
    @Query("SELECT DISTINCT site_id || ':' || media_id FROM feed_events WHERE event_type = :eventType")
    suspend fun keysOfType(eventType: String): List<String>

    @Query("DELETE FROM feed_events WHERE event_type != :keepType AND occurred_at < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long, keepType: String): Int

    @Query(
        "DELETE FROM feed_events WHERE event_type != :keepType AND id NOT IN " +
            "(SELECT id FROM feed_events WHERE event_type != :keepType ORDER BY occurred_at DESC, id DESC LIMIT :keep)",
    )
    suspend fun deleteBeyondKeep(keep: Int, keepType: String): Int

    @Query(
        "DELETE FROM feed_events WHERE event_type = :blockType AND id NOT IN " +
            "(SELECT id FROM feed_events WHERE event_type = :blockType ORDER BY occurred_at DESC, id DESC LIMIT :keep)",
    )
    suspend fun deleteBlockedBeyondKeep(keep: Int, blockType: String): Int


    @Query("DELETE FROM feed_events WHERE event_type = :eventType")
    suspend fun deleteAllOfType(eventType: String): Int

    @Query("DELETE FROM feed_events")
    suspend fun deleteAll()
}