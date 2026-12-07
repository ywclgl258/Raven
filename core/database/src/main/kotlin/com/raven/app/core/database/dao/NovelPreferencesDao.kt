package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.NovelPreferencesEntity
import kotlinx.coroutines.flow.Flow

/** Novel typography overrides resolved per-book -> per-site -> global. */
@Dao
interface NovelPreferencesDao {
    @Query("SELECT * FROM novel_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    fun observe(siteId: String, mediaId: String): Flow<NovelPreferencesEntity?>

    @Query("SELECT * FROM novel_preferences")
    fun observeAll(): Flow<List<NovelPreferencesEntity>>

    @Query("SELECT * FROM novel_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun get(siteId: String, mediaId: String): NovelPreferencesEntity?

    @Transaction
    suspend fun getEffective(siteId: String, mediaId: String): NovelPreferencesEntity? =
        get(siteId, mediaId)
            ?: get(siteId, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
            ?: get(NovelPreferencesEntity.GLOBAL_SITE_ID, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)

    @Query("SELECT * FROM novel_preferences")
    suspend fun getAll(): List<NovelPreferencesEntity>

    @Upsert
    suspend fun upsert(entity: NovelPreferencesEntity)

    @Upsert
    suspend fun upsertAll(entities: List<NovelPreferencesEntity>)

    @Query("DELETE FROM novel_preferences WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun delete(siteId: String, mediaId: String)

    @Query("DELETE FROM novel_preferences")
    suspend fun deleteAll()
}
