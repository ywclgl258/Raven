package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.NovelPreferencesDao
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.mapper.toNovelEntity
import com.raven.app.core.database.mapper.toNovelTypography
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Novel typography overrides with per-book -> per-site -> global fallback,
 * mirroring the comic [ReaderPreferences] cascade.
 */
class NovelPreferencesRepository(
    private val dao: NovelPreferencesDao,
) {
    fun observeGlobal(): Flow<NovelTypographySettings> =
        dao.observe(
            NovelPreferencesEntity.GLOBAL_SITE_ID,
            NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        ).map { it?.toNovelTypography() ?: NovelTypographySettings() }

    fun observeSite(siteId: SiteId): Flow<NovelTypographySettings?> =
        dao.observe(siteId.value, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
            .map { it?.toNovelTypography() }

    fun observeBook(siteId: SiteId, mediaId: String): Flow<NovelTypographySettings?> =
        dao.observe(siteId.value, mediaId).map { it?.toNovelTypography() }

    fun observeEffective(siteId: SiteId, mediaId: String): Flow<NovelTypographySettings> =
        combine(
            observeBook(siteId, mediaId),
            observeSite(siteId),
            observeGlobal(),
        ) { book, site, global -> book ?: site ?: global }

    suspend fun getEffective(siteId: SiteId, mediaId: String): NovelTypographySettings =
        dao.getEffective(siteId.value, mediaId)?.toNovelTypography() ?: NovelTypographySettings()

    suspend fun saveSite(siteId: SiteId, settings: NovelTypographySettings) =
        dao.upsert(settings.toNovelEntity(siteId.value, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID))

    suspend fun saveBook(siteId: SiteId, mediaId: String, settings: NovelTypographySettings) =
        dao.upsert(settings.toNovelEntity(siteId.value, mediaId))

    suspend fun saveGlobal(settings: NovelTypographySettings) =
        dao.upsert(settings.toNovelEntity())

    /** Seeds the global row from the legacy DataStore value once, so existing users keep their typography. */
    suspend fun seedGlobalOnce(settings: NovelTypographySettings) {
        val existing = dao.get(
            NovelPreferencesEntity.GLOBAL_SITE_ID,
            NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        )
        if (existing == null) dao.upsert(settings.toNovelEntity())
    }

    suspend fun resetBook(siteId: SiteId, mediaId: String) = dao.delete(siteId.value, mediaId)

    suspend fun resetSite(siteId: SiteId) =
        dao.delete(siteId.value, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)

    /** Export/import passthrough for encrypted backup. */
    suspend fun getAllRows(): List<NovelPreferencesEntity> = dao.getAll()

    suspend fun replaceAllRows(rows: List<NovelPreferencesEntity>) = dao.upsertAll(rows)
}
