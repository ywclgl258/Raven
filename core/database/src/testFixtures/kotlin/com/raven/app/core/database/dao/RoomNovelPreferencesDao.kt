package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.entity.RoomNovelPreferencesEntity
import com.raven.app.core.database.entity.toRoomRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomNovelPreferencesDao : NovelPreferencesDao {
    @Query("SELECT * FROM novel_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    fun roomObserve(siteId: String, mediaId: String): Flow<RoomNovelPreferencesEntity?>

    override fun observe(siteId: String, mediaId: String): Flow<NovelPreferencesEntity?> =
        roomObserve(siteId, mediaId).map { it?.toRecord() }

    @Query("SELECT * FROM novel_preferences")
    fun roomObserveAll(): Flow<List<RoomNovelPreferencesEntity>>

    override fun observeAll(): Flow<List<NovelPreferencesEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomNovelPreferencesEntity::toRecord) }

    @Query("SELECT * FROM novel_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGet(siteId: String, mediaId: String): RoomNovelPreferencesEntity?

    override suspend fun get(siteId: String, mediaId: String): NovelPreferencesEntity? =
        roomGet(siteId, mediaId)?.toRecord()

    @Transaction
    override suspend fun getEffective(siteId: String, mediaId: String): NovelPreferencesEntity? =
        super<NovelPreferencesDao>.getEffective(siteId, mediaId)

    @Query("SELECT * FROM novel_preferences")
    suspend fun roomGetAll(): List<RoomNovelPreferencesEntity>

    override suspend fun getAll(): List<NovelPreferencesEntity> =
        roomGetAll().map(RoomNovelPreferencesEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomNovelPreferencesEntity)

    override suspend fun upsert(entity: NovelPreferencesEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomNovelPreferencesEntity>)

    override suspend fun upsertAll(entities: List<NovelPreferencesEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM novel_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM novel_preferences")
    override suspend fun deleteAll()
}
