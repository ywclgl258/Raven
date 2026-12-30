package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import kotlinx.coroutines.flow.Flow

interface SeriesSkipRuleDao {
    fun observeOne(siteId: String, seriesKey: String): Flow<SeriesSkipRuleEntity?>

    fun observeBySite(siteId: String): Flow<List<SeriesSkipRuleEntity>>

    fun observeAll(): Flow<List<SeriesSkipRuleEntity>>

    suspend fun getOne(siteId: String, seriesKey: String): SeriesSkipRuleEntity?

    suspend fun getAll(): List<SeriesSkipRuleEntity>

    suspend fun upsert(entity: SeriesSkipRuleEntity)

    suspend fun upsertAll(entities: List<SeriesSkipRuleEntity>)

    suspend fun delete(siteId: String, seriesKey: String)

    suspend fun deleteBySite(siteId: String)

    suspend fun deleteAll()
}
