package com.raven.app.core.database

import com.raven.app.core.database.dao.FeedEventDao
import com.raven.app.core.database.entity.FeedEventEntity

/** In-memory [FeedEventDao] mirroring the real pruning queries closely enough for unit tests. */
internal class FakeFeedEventDao : FeedEventDao {
    val rows = mutableListOf<FeedEventEntity>()
    var insertCallCount: Int = 0

    override suspend fun insertAll(events: List<FeedEventEntity>) {
        insertCallCount++
        val nextId = (rows.maxOfOrNull { it.id } ?: 0L) + 1L
        rows += events.mapIndexed { index, event -> event.copy(id = nextId + index) }
    }

    override suspend fun count(): Int = rows.size

    override suspend fun keysOfTypeSince(eventType: String, since: Long): List<String> =
        rows.filter { it.eventType == eventType && it.occurredAt >= since }
            .map { it.siteId + ":" + it.mediaId }
            .distinct()

    override suspend fun keysOfType(eventType: String): List<String> =
        rows.filter { it.eventType == eventType }
            .map { it.siteId + ":" + it.mediaId }
            .distinct()

    override suspend fun deleteOlderThan(cutoff: Long, keepType: String): Int {
        val doomed = rows.filter { it.eventType != keepType && it.occurredAt < cutoff }
        rows.removeAll(doomed.toSet())
        return doomed.size
    }

    override suspend fun deleteBeyondKeep(keep: Int, keepType: String): Int =
        trimTo(keep) { it.eventType != keepType }

    override suspend fun deleteBlockedBeyondKeep(keep: Int, blockType: String): Int =
        trimTo(keep) { it.eventType == blockType }

    override suspend fun deleteAllOfType(eventType: String): Int {
        val doomed = rows.filter { it.eventType == eventType }
        rows.removeAll(doomed.toSet())
        return doomed.size
    }

    override suspend fun deleteAll() {
        rows.clear()
    }

    /** Keeps the newest [keep] matching rows and drops the rest, newest first. */
    private fun trimTo(keep: Int, matches: (FeedEventEntity) -> Boolean): Int {
        val doomed = rows.filter(matches)
            .sortedWith(compareByDescending<FeedEventEntity> { it.occurredAt }.thenByDescending { it.id })
            .drop(keep)
        rows.removeAll(doomed.toSet())
        return doomed.size
    }
}