package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SeriesSkipRuleDao {
    @Query("SELECT * FROM series_skip_rules WHERE site_id = :siteId AND series_key = :seriesKey")
    fun observeOne(siteId: String, seriesKey: String): Flow<SeriesSkipRuleEntity?>

    @Query("SELECT * FROM series_skip_rules WHERE site_id = :siteId ORDER BY updated_at DESC")
    fun observeBySite(siteId: String): Flow<List<SeriesSkipRuleEntity>>

    @Query("SELECT * FROM series_skip_rules ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<SeriesSkipRuleEntity>>

    @Query("SELECT * FROM series_skip_rules WHERE site_id = :siteId AND series_key = :seriesKey")
    suspend fun getOne(siteId: String, seriesKey: String): SeriesSkipRuleEntity?

    @Query("SELECT * FROM series_skip_rules ORDER BY updated_at DESC")
    suspend fun getAll(): List<SeriesSkipRuleEntity>

    @Upsert
    suspend fun upsert(entity: SeriesSkipRuleEntity)

    @Upsert
    suspend fun upsertAll(entities: List<SeriesSkipRuleEntity>)

    @Query("DELETE FROM series_skip_rules WHERE site_id = :siteId AND series_key = :seriesKey")
    suspend fun delete(siteId: String, seriesKey: String)

    @Query("DELETE FROM series_skip_rules WHERE site_id = :siteId")
    suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM series_skip_rules")
    suspend fun deleteAll()
}
