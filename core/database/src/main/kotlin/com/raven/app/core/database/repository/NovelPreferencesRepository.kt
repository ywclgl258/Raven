package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.NovelPreferencesDao
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.mapper.toNovelEntity
import com.raven.app.core.database.mapper.toNovelTypography
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Novel typography overrides with per-book -> per-site -> global fallback,
 * mirroring the comic [ReaderPreferences] cascade.
 */
class NovelPreferencesRepository(
    private val dao: NovelPreferencesDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    private fun observe(siteId: String, mediaId: String) =
        transactionRunner.read(Select.NovelSetting, siteId, mediaId, native = { observeNovel(it) }) {
            checkNotNull(dao).observe(siteId, mediaId)
        }

    fun observeGlobal(): Flow<NovelTypographySettings> =
        observe(
            NovelPreferencesEntity.GLOBAL_SITE_ID,
            NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        ).map { it?.toNovelTypography() ?: NovelTypographySettings() }

    fun observeSite(siteId: SiteId): Flow<NovelTypographySettings?> =
        observe(siteId.value, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)
            .map { it?.toNovelTypography() }

    fun observeBook(siteId: SiteId, mediaId: String): Flow<NovelTypographySettings?> =
        observe(siteId.value, mediaId).map { it?.toNovelTypography() }

    fun observeEffective(siteId: SiteId, mediaId: String): Flow<NovelTypographySettings> =
        transactionRunner.read(
            Select.EffectiveNovel, siteId.value, mediaId, siteId.value,
            native = { query -> observeNovel(query).map { it?.toNovelTypography() ?: NovelTypographySettings() } },
        ) {
            combine(
                observeBook(siteId, mediaId),
                observeSite(siteId),
                observeGlobal(),
            ) { book, site, global -> book ?: site ?: global }
        }

    suspend fun getEffective(siteId: SiteId, mediaId: String): NovelTypographySettings =
        transactionRunner.read(
            Select.EffectiveNovel, siteId.value, mediaId, siteId.value, native = { novel(it) },
        ) { checkNotNull(dao).getEffective(siteId.value, mediaId) }?.toNovelTypography() ?: NovelTypographySettings()

    private suspend fun save(row: NovelPreferencesEntity) {
        transactionRunner.write(Change.SaveNovel, *row.arguments()) ?: checkNotNull(dao).upsert(row)
    }

    suspend fun saveSite(siteId: SiteId, settings: NovelTypographySettings) =
        save(settings.toNovelEntity(siteId.value, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID))

    suspend fun saveBook(siteId: SiteId, mediaId: String, settings: NovelTypographySettings) =
        save(settings.toNovelEntity(siteId.value, mediaId))

    suspend fun saveGlobal(settings: NovelTypographySettings) =
        save(settings.toNovelEntity())

    /** Seeds the global row from the legacy DataStore value once, so existing users keep their typography. */
    suspend fun seedGlobalOnce(settings: NovelTypographySettings) {
        val row = settings.toNovelEntity()
        if (transactionRunner.write(Change.SeedNovel, *row.arguments()) != null) return
        val existing = checkNotNull(dao).get(
            NovelPreferencesEntity.GLOBAL_SITE_ID,
            NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
        )
        if (existing == null) checkNotNull(dao).upsert(row)
    }

    suspend fun resetBook(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteNovel, siteId.value, mediaId) ?: checkNotNull(dao).delete(siteId.value, mediaId)
    }

    suspend fun resetSite(siteId: SiteId) =
        resetBook(siteId, NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID)

    /** Export/import passthrough for encrypted backup. */
    suspend fun getAllRows(): List<NovelPreferencesEntity> =
        transactionRunner.read(Select.NovelSettings, native = { novels(it) }) { checkNotNull(dao).getAll() }

    suspend fun replaceAllRows(rows: List<NovelPreferencesEntity>) {
        transactionRunner.nativeRoom?.writeBatch(Change.SaveNovel, rows.map { it.arguments() }) ?: checkNotNull(dao).upsertAll(rows)
    }

    private fun NovelPreferencesEntity.arguments(): Array<Any?> = arrayOf(
        siteId, mediaId, fontSizeSp, lineHeight, paragraphSpacingDp, paragraphIndentChars, horizontalMarginDp,
        readingDirection, themeId, keepScreenOn, brightnessPercent, autoScrollSpeedDp,
    )
}
