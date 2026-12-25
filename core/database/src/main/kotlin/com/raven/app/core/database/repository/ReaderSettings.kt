package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow

/** Reader behaviour: tap zones, prefetch, memory budget, typography and per-site/per-book reader overrides. */
class ReaderSettings internal constructor(
    private val settingsDataStore: SettingsDataStore,
    readerPreferencesDao: ReaderPreferencesDao? = null,
    transactionRunner: DatabaseTransactionRunner? = null,
) {

    private val readerAccess = ReaderPreferencesAccess(readerPreferencesDao, transactionRunner)

    suspend fun setReaderTapZonesEnabled(enabled: Boolean) = settingsDataStore.reader.setReaderTapZonesEnabled(enabled)

    suspend fun setReaderShowStatusBar(enabled: Boolean) = settingsDataStore.reader.setReaderShowStatusBar(enabled)

    suspend fun setReaderPrefetchPages(pages: Int) = settingsDataStore.reader.setReaderPrefetchPages(pages)

    suspend fun setReaderMemoryBudgetMb(budgetMb: Int) = settingsDataStore.reader.setReaderMemoryBudgetMb(budgetMb)

    suspend fun setReaderAutoSplitWidePages(enabled: Boolean) = settingsDataStore.reader.setReaderAutoSplitWidePages(enabled)

    suspend fun setReaderImageUpscaleScale(factor: Int) = settingsDataStore.reader.setReaderImageUpscaleScale(factor)

    suspend fun setNovelTypography(settings: NovelTypographySettings) = settingsDataStore.reader.setNovelTypography(settings)

    suspend fun setImageLoadConcurrency(threads: Int) = settingsDataStore.reader.setImageLoadConcurrency(threads)

    suspend fun setNovelFontFamily(family: String) = settingsDataStore.reader.setNovelFontFamily(family)

    suspend fun setNovelPageAnimation(animation: String) = settingsDataStore.reader.setNovelPageAnimation(animation)

    fun observeGlobalReaderPreferences(): Flow<ReaderPreferences> = readerAccess.observeGlobalReaderPreferences()

    fun observeSiteReaderPreferences(siteId: SiteId): Flow<ReaderPreferences?> = readerAccess.observeSiteReaderPreferences(siteId)

    fun observeBookReaderPreferences(siteId: SiteId, mediaId: String): Flow<ReaderPreferences?> = readerAccess.observeBookReaderPreferences(siteId, mediaId)

    fun observeEffectiveReaderPreferences(siteId: SiteId, mediaId: String): Flow<ReaderPreferences> = readerAccess.observeEffectiveReaderPreferences(siteId, mediaId)

    suspend fun getEffectiveReaderPreferences(siteId: SiteId, mediaId: String): ReaderPreferences = readerAccess.getEffectiveReaderPreferences(siteId, mediaId)

    suspend fun saveReaderPreferences(preferences: ReaderPreferences) = readerAccess.saveReaderPreferences(preferences)

    suspend fun resetBookReaderPreferences(siteId: SiteId, mediaId: String) = readerAccess.resetBookReaderPreferences(siteId, mediaId)

    suspend fun resetSiteReaderPreferences(siteId: SiteId) = readerAccess.resetSiteReaderPreferences(siteId)
}
