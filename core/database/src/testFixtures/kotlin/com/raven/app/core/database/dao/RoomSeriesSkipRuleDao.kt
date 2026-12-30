package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.RoomSeriesSkipRuleEntity
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomSeriesSkipRuleDao : SeriesSkipRuleDao {
    @Query("SELECT * FROM series_skip_rules WHERE site_id = :siteId AND series_key = :seriesKey")
    fun roomObserveOne(siteId: String, seriesKey: String): Flow<RoomSeriesSkipRuleEntity?>

    override fun observeOne(siteId: String, seriesKey: String): Flow<SeriesSkipRuleEntity?> =
        roomObserveOne(siteId, seriesKey).map { it?.toRecord() }

    @Query("SELECT * FROM series_skip_rules WHERE site_id = :siteId ORDER BY updated_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomSeriesSkipRuleEntity>>

    override fun observeBySite(siteId: String): Flow<List<SeriesSkipRuleEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomSeriesSkipRuleEntity::toRecord) }

    @Query("SELECT * FROM series_skip_rules ORDER BY updated_at DESC")
    fun roomObserveAll(): Flow<List<RoomSeriesSkipRuleEntity>>

    override fun observeAll(): Flow<List<SeriesSkipRuleEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomSeriesSkipRuleEntity::toRecord) }

    @Query("SELECT * FROM series_skip_rules WHERE site_id = :siteId AND series_key = :seriesKey")
    suspend fun roomGetOne(siteId: String, seriesKey: String): RoomSeriesSkipRuleEntity?

    override suspend fun getOne(siteId: String, seriesKey: String): SeriesSkipRuleEntity? =
        roomGetOne(siteId, seriesKey)?.toRecord()

    @Query("SELECT * FROM series_skip_rules ORDER BY updated_at DESC")
    suspend fun roomGetAll(): List<RoomSeriesSkipRuleEntity>

    override suspend fun getAll(): List<SeriesSkipRuleEntity> =
        roomGetAll().map(RoomSeriesSkipRuleEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomSeriesSkipRuleEntity)

    override suspend fun upsert(entity: SeriesSkipRuleEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomSeriesSkipRuleEntity>)

    override suspend fun upsertAll(entities: List<SeriesSkipRuleEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM series_skip_rules WHERE site_id = :siteId AND series_key = :seriesKey")
    override suspend fun delete(siteId: String, seriesKey: String)

    @Query("DELETE FROM series_skip_rules WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM series_skip_rules")
    override suspend fun deleteAll()
}
