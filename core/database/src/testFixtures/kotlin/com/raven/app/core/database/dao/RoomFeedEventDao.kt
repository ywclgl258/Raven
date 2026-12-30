package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.raven.app.core.database.entity.FeedEventEntity
import com.raven.app.core.database.entity.RoomFeedEventEntity
import com.raven.app.core.database.entity.toRoomRow

@Dao
interface RoomFeedEventDao : FeedEventDao {
    @Insert
    suspend fun roomInsertAll(events: List<RoomFeedEventEntity>)

    override suspend fun insertAll(events: List<FeedEventEntity>) =
        roomInsertAll(events.map { it.toRoomRow() })

    @Query("SELECT COUNT(*) FROM feed_events")
    override suspend fun count(): Int

    @Query(
        "SELECT DISTINCT site_id || ':' || media_id FROM feed_events " +
            "WHERE event_type = :eventType AND occurred_at >= :since",
    )
    override suspend fun keysOfTypeSince(eventType: String, since: Long): List<String>

    @Query("SELECT DISTINCT site_id || ':' || media_id FROM feed_events WHERE event_type = :eventType")
    override suspend fun keysOfType(eventType: String): List<String>

    @Query("DELETE FROM feed_events WHERE event_type != :keepType AND occurred_at < :cutoff")
    override suspend fun deleteOlderThan(cutoff: Long, keepType: String): Int

    @Query(
        "DELETE FROM feed_events WHERE event_type != :keepType AND id NOT IN " +
            "(SELECT id FROM feed_events WHERE event_type != :keepType ORDER BY occurred_at DESC, id DESC LIMIT :keep)",
    )
    override suspend fun deleteBeyondKeep(keep: Int, keepType: String): Int

    @Query(
        "DELETE FROM feed_events WHERE event_type = :blockType AND id NOT IN " +
            "(SELECT id FROM feed_events WHERE event_type = :blockType ORDER BY occurred_at DESC, id DESC LIMIT :keep)",
    )
    override suspend fun deleteBlockedBeyondKeep(keep: Int, blockType: String): Int

    @Query("DELETE FROM feed_events WHERE event_type = :eventType")
    override suspend fun deleteAllOfType(eventType: String): Int

    @Query("DELETE FROM feed_events")
    override suspend fun deleteAll()
}
