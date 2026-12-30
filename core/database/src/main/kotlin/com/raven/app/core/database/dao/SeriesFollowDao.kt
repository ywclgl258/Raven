package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.SeriesFollowEntity
import kotlinx.coroutines.flow.Flow

interface SeriesFollowDao {
    fun observeAll(): Flow<List<SeriesFollowEntity>>

    fun observeBySite(siteId: String): Flow<List<SeriesFollowEntity>>

    suspend fun getOne(siteId: String, seriesId: String): SeriesFollowEntity?

    suspend fun getAll(): List<SeriesFollowEntity>

    suspend fun upsert(entity: SeriesFollowEntity)

    suspend fun upsertAll(entities: List<SeriesFollowEntity>)

    suspend fun updateSeen(siteId: String, seriesId: String, seenChapterIds: List<String>)

    suspend fun updateLastChecked(siteId: String, seriesId: String, lastCheckedAt: Long)

    suspend fun setAutoDownload(siteId: String, seriesId: String, autoDownload: Boolean) {
        val current = getOne(siteId, seriesId) ?: return
        if (current.autoDownload != autoDownload) upsert(current.copy(autoDownload = autoDownload))
    }

    suspend fun delete(siteId: String, seriesId: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}
