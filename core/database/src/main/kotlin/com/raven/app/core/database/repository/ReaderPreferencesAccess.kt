package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Room-backed global `"*"`, per-site, and per-book [ReaderPreferences] access. */
internal class ReaderPreferencesAccess(
    private val readerPreferencesDao: ReaderPreferencesDao,
) {
    fun observeGlobalReaderPreferences(): Flow<ReaderPreferences> =
        readerPreferencesDao.observe(
            ReaderPreferencesEntity.GLOBAL_SITE_ID,
            ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        ).map { it?.toDomain() ?: ReaderPreferences() }

    fun observeSiteReaderPreferences(siteId: SiteId): Flow<ReaderPreferences?> =
        readerPreferencesDao.observe(
            siteId.value,
            ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        ).map { it?.toDomain() }

    fun observeBookReaderPreferences(siteId: SiteId, mediaId: String): Flow<ReaderPreferences?> =
        readerPreferencesDao.observe(siteId.value, mediaId).map { it?.toDomain() }

    /**
     * Resolves effective reader preferences for `(siteId, mediaId)`:
     * per-book override -> per-site override -> global default -> [ReaderPreferences] defaults.
     */
    fun observeEffectiveReaderPreferences(
        siteId: SiteId,
        mediaId: String,
    ): Flow<ReaderPreferences> =
        combine(
            observeBookReaderPreferences(siteId, mediaId),
            observeSiteReaderPreferences(siteId),
            observeGlobalReaderPreferences(),
        ) { bookOverride, siteOverride, globalDefault ->
            bookOverride ?: siteOverride?.copy(mediaId = mediaId) ?: globalDefault.copy(siteId = siteId, mediaId = mediaId)
        }

    suspend fun getEffectiveReaderPreferences(siteId: SiteId, mediaId: String): ReaderPreferences {
        val row = readerPreferencesDao.getEffective(siteId.value, mediaId)
        val preferences = row?.toDomain() ?: ReaderPreferences()
        return if (row?.siteId == siteId.value && row.mediaId == mediaId) {
            preferences
        } else {
            preferences.copy(siteId = siteId, mediaId = mediaId)
        }
    }

    suspend fun saveReaderPreferences(preferences: ReaderPreferences) {
        readerPreferencesDao.upsert(preferences.toEntity())
    }

    suspend fun resetBookReaderPreferences(siteId: SiteId, mediaId: String) {
        readerPreferencesDao.delete(siteId.value, mediaId)
    }

    suspend fun resetSiteReaderPreferences(siteId: SiteId) {
        readerPreferencesDao.delete(
            siteId.value,
            ReaderPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        )
    }
}
