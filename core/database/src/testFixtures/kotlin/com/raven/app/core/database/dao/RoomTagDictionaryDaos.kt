package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.RoomMediaTagCacheEntity
import com.raven.app.core.database.entity.RoomTagTranslationEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.entity.toRoomRow
import com.raven.app.core.model.TagTranslationSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomTagTranslationDao : TagTranslationDao {
    @Query("SELECT * FROM tag_translations WHERE source = :source ORDER BY updated_at DESC, raw_slug ASC")
    fun roomObserveBySource(source: TagTranslationSource): Flow<List<RoomTagTranslationEntity>>

    override fun observeBySource(source: TagTranslationSource): Flow<List<TagTranslationEntity>> =
        roomObserveBySource(source).map { rows -> rows.map(RoomTagTranslationEntity::toRecord) }

    @Query("SELECT COUNT(*) FROM tag_translations WHERE source = :source")
    override fun observeCountBySource(source: TagTranslationSource): Flow<Int>

    @Query("SELECT * FROM tag_translations ORDER BY source ASC, namespace ASC, raw_slug ASC")
    fun roomObserveAll(): Flow<List<RoomTagTranslationEntity>>

    override fun observeAll(): Flow<List<TagTranslationEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomTagTranslationEntity::toRecord) }

    @Query("SELECT * FROM tag_translations WHERE source = :source ORDER BY updated_at DESC, raw_slug ASC")
    suspend fun roomGetBySource(source: TagTranslationSource): List<RoomTagTranslationEntity>

    override suspend fun getBySource(source: TagTranslationSource): List<TagTranslationEntity> =
        roomGetBySource(source).map(RoomTagTranslationEntity::toRecord)

    @Query("SELECT * FROM tag_translations ORDER BY source ASC, namespace ASC, raw_slug ASC")
    suspend fun roomGetAll(): List<RoomTagTranslationEntity>

    override suspend fun getAll(): List<TagTranslationEntity> =
        roomGetAll().map(RoomTagTranslationEntity::toRecord)

    @Query(
        """
        SELECT * FROM tag_translations
        WHERE raw_slug LIKE '%' || :query || '%' ESCAPE '\'
           OR chinese_name LIKE '%' || :query || '%' ESCAPE '\'
        ORDER BY CASE WHEN source = 'USER_CUSTOM' THEN 0 ELSE 1 END,
                 LENGTH(raw_slug) ASC,
                 raw_slug ASC
        LIMIT :limit
        """,
    )
    suspend fun roomSearch(query: String, limit: Int): List<RoomTagTranslationEntity>

    override suspend fun search(query: String, limit: Int): List<TagTranslationEntity> =
        roomSearch(query, limit).map(RoomTagTranslationEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomTagTranslationEntity)

    override suspend fun upsert(entity: TagTranslationEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomTagTranslationEntity>)

    override suspend fun upsertAll(entities: List<TagTranslationEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM tag_translations WHERE source = :source AND namespace = :namespace AND raw_slug = :rawSlug")
    override suspend fun delete(source: TagTranslationSource, namespace: String, rawSlug: String)

    @Query("DELETE FROM tag_translations WHERE source = :source")
    override suspend fun deleteBySource(source: TagTranslationSource)

    @Query("DELETE FROM tag_translations")
    override suspend fun deleteAll()
}

@Dao
interface RoomMediaTagCacheDao : MediaTagCacheDao {
    @Query("SELECT * FROM media_tag_cache ORDER BY updated_at DESC")
    fun roomObserveAll(): Flow<List<RoomMediaTagCacheEntity>>

    override fun observeAll(): Flow<List<MediaTagCacheEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomMediaTagCacheEntity::toRecord) }

    @Query("SELECT * FROM media_tag_cache WHERE site_id = :siteId ORDER BY updated_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomMediaTagCacheEntity>>

    override fun observeBySite(siteId: String): Flow<List<MediaTagCacheEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomMediaTagCacheEntity::toRecord) }

    @Query("SELECT * FROM media_tag_cache WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun roomGetOne(siteId: String, mediaId: String): RoomMediaTagCacheEntity?

    override suspend fun getOne(siteId: String, mediaId: String): MediaTagCacheEntity? =
        roomGetOne(siteId, mediaId)?.toRecord()

    @Query("SELECT * FROM media_tag_cache WHERE site_id = :siteId ORDER BY updated_at DESC")
    suspend fun roomGetBySite(siteId: String): List<RoomMediaTagCacheEntity>

    override suspend fun getBySite(siteId: String): List<MediaTagCacheEntity> =
        roomGetBySite(siteId).map(RoomMediaTagCacheEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomMediaTagCacheEntity)

    override suspend fun upsert(entity: MediaTagCacheEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomMediaTagCacheEntity>)

    override suspend fun upsertAll(entities: List<MediaTagCacheEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Query("DELETE FROM media_tag_cache WHERE site_id = :siteId")
    override suspend fun deleteBySite(siteId: String)

    @Query("DELETE FROM media_tag_cache")
    override suspend fun deleteAll()

    @Query(
        """
        DELETE FROM media_tag_cache
        WHERE rowid NOT IN (
            SELECT rowid FROM media_tag_cache
            ORDER BY updated_at DESC
            LIMIT :limit
        )
        """,
    )
    override suspend fun prune(limit: Int)
}
