package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import kotlinx.coroutines.flow.Flow

/** Novel bookmarks / highlights / notes. */
interface NovelAnnotationDao {
    fun observeForBook(siteId: String, mediaId: String): Flow<List<NovelAnnotationEntity>>

    suspend fun getForBook(siteId: String, mediaId: String): List<NovelAnnotationEntity>

    fun observeRecentForBook(siteId: String, mediaId: String): Flow<List<NovelAnnotationEntity>>

    suspend fun getAll(): List<NovelAnnotationEntity>

    /** A new annotation returns its assigned ID. Reusing an ID updates the existing annotation. */
    suspend fun upsert(entity: NovelAnnotationEntity): Long

    suspend fun upsertAll(entities: List<NovelAnnotationEntity>)

    suspend fun deleteById(id: Long)

    suspend fun deleteAll()
}

/** Raw per-work reading-time aggregate before the repository resolves titles. */
data class ReadingSessionAggregateRow(
    val siteId: String,
    val mediaId: String,
    val totalDurationMs: Long,
    val mediaTitle: String,
)

data class ReadingSessionDailyRow(
    val siteId: String,
    val mediaId: String,
    val mediaKind: String,
    val dayStartMs: Long,
    val durationMs: Long,
    val pagesRead: Int,
)

/** Reading-time sessions. */
interface ReadingSessionDao {
    suspend fun insert(entity: ReadingSessionEntity): Long

    fun observeTotalDurationMs(kind: String?): Flow<Long>

    fun observeTopBooks(kind: String?, limit: Int, since: Long = 0L): Flow<List<ReadingSessionAggregateRow>>

    fun observeDailyReading(since: Long, dayMillis: Long): Flow<List<ReadingSessionDailyRow>>

    suspend fun getAll(): List<ReadingSessionEntity>

    suspend fun upsertAll(entities: List<ReadingSessionEntity>)

    suspend fun deleteAll()
}
