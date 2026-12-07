package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Unified preferences facade combining [SettingsDataStore] with Room per-site
 * [PlaybackPreferences] and per-site/per-book [ReaderPreferences].
 */
class PreferencesRepository(
    private val settingsDataStore: SettingsDataStore,
    private val playbackPreferencesDao: PlaybackPreferencesDao,
    private val readerPreferencesDao: ReaderPreferencesDao,
) {
    // ---- DataStore AppSettings ----

    val settings: Flow<AppSettings> = settingsDataStore.settings

    suspend fun currentSettings(): AppSettings = settingsDataStore.currentSettings()

    val discovery get() = settingsDataStore.discovery

    suspend fun selectDiscoveryScope(scope: DiscoveryScope) = settingsDataStore.selectDiscoveryScope(scope)

    suspend fun setActiveSiteId(siteId: SiteId) = settingsDataStore.setActiveSiteId(siteId)

    suspend fun recordSiteOpen(siteId: SiteId) = settingsDataStore.recordSiteOpen(siteId)

    suspend fun selectActiveSiteAndRecordOpen(siteId: SiteId) =
        settingsDataStore.selectActiveSiteAndRecordOpen(siteId)

    suspend fun recordSectionOpen(siteId: SiteId, sectionId: String) =
        settingsDataStore.recordSectionOpen(siteId, sectionId)

    suspend fun setSiteExploreFilterAndRecordSection(
        siteId: SiteId,
        filter: ExploreFilterState?,
        recordedSectionId: String?,
    ) = settingsDataStore.setSiteExploreFilterAndRecordSection(siteId, filter, recordedSectionId)

    suspend fun setStartupDefaultSiteId(siteId: SiteId?) =
        settingsDataStore.setStartupDefaultSiteId(siteId)

    suspend fun setPinnedSiteIds(siteIds: List<SiteId>) = settingsDataStore.setPinnedSiteIds(siteIds)

    suspend fun togglePinnedSite(siteId: SiteId): List<SiteId> =
        settingsDataStore.togglePinnedSite(siteId)

    suspend fun setDynamicSiteSorting(enabled: Boolean) =
        settingsDataStore.setDynamicSiteSorting(enabled)

    suspend fun setCrossSearchSiteIds(siteIds: List<SiteId>) =
        settingsDataStore.setCrossSearchSiteIds(siteIds)

    suspend fun setSiteLanguage(siteId: SiteId, language: ComicLanguage) =
        settingsDataStore.setSiteLanguage(siteId, language)

    suspend fun setSiteExploreFilter(siteId: SiteId, filter: ExploreFilterState?) =
        settingsDataStore.setSiteExploreFilter(siteId, filter)

    suspend fun setTranslateTags(enabled: Boolean) = settingsDataStore.setTranslateTags(enabled)

    suspend fun setAutoFullscreen(enabled: Boolean) = settingsDataStore.setAutoFullscreen(enabled)

    suspend fun setPreferredQuality(quality: String) =
        settingsDataStore.setPreferredQuality(quality)

    suspend fun setDefaultPlaybackSpeed(speed: Float) =
        settingsDataStore.setDefaultPlaybackSpeed(speed)

    suspend fun setStreamCacheEnabled(enabled: Boolean) =
        settingsDataStore.setStreamCacheEnabled(enabled)

    suspend fun setSeekCacheEnabled(enabled: Boolean) =
        settingsDataStore.setSeekCacheEnabled(enabled)

    suspend fun setOfflineCleanup(policy: com.raven.app.core.database.model.OfflineAutoCleanupPolicy) =
        settingsDataStore.setOfflineCleanup(policy)

    suspend fun setSeriesAutoCacheCount(count: Int) = settingsDataStore.setSeriesAutoCacheCount(count)

    suspend fun setDownloadUnmeteredOnly(enabled: Boolean) =
        settingsDataStore.setDownloadUnmeteredOnly(enabled)

    suspend fun setDownloadSort(sort: String) = settingsDataStore.setDownloadSort(sort)

    suspend fun setDownloadGroupMode(groupMode: String) = settingsDataStore.setDownloadGroupMode(groupMode)
    suspend fun setFavoritesGroupMode(groupMode: String) = settingsDataStore.setFavoritesGroupMode(groupMode)

    suspend fun setDownloadTagMatchAll(matchAll: Boolean) = settingsDataStore.setDownloadTagMatchAll(matchAll)

    suspend fun setStorageLocation(location: StorageLocation) =
        settingsDataStore.setStorageLocation(location)

    suspend fun setPendingStorageLocation(location: StorageLocation?) =
        settingsDataStore.setPendingStorageLocation(location)

    suspend fun applyPendingStorageLocation(): StorageLocation? =
        settingsDataStore.applyPendingStorageLocation()

    suspend fun setThemeMode(mode: ThemeMode) = settingsDataStore.setThemeMode(mode)
    suspend fun setDynamicColorEnabled(enabled: Boolean) = settingsDataStore.setDynamicColorEnabled(enabled)
    suspend fun setReduceTransparency(enabled: Boolean) = settingsDataStore.setReduceTransparency(enabled)
    suspend fun setUiSoundEffectsEnabled(enabled: Boolean) = settingsDataStore.setUiSoundEffectsEnabled(enabled)
    suspend fun setReduceMotion(enabled: Boolean) = settingsDataStore.setReduceMotion(enabled)
    suspend fun setHapticFeedbackEnabled(enabled: Boolean) = settingsDataStore.setHapticFeedbackEnabled(enabled)
    suspend fun setRailExtended(enabled: Boolean) = settingsDataStore.setRailExtended(enabled)
    suspend fun setAutoUpdateCheck(enabled: Boolean) = settingsDataStore.setAutoUpdateCheck(enabled)

    suspend fun consumeSiteSwitchTutorial(): Boolean = settingsDataStore.consumeSiteSwitchTutorial()

    suspend fun markTutorialSeen(tutorialId: String) = settingsDataStore.markTutorialSeen(tutorialId)

    suspend fun markTutorialsSeen(tutorialIds: Collection<String>) =
        settingsDataStore.markTutorialsSeen(tutorialIds)

    suspend fun resetAllTutorials() = settingsDataStore.resetAllTutorials()

    suspend fun setTagDictAutoSync(enabled: Boolean) = settingsDataStore.setTagDictAutoSync(enabled)

    suspend fun setTagDictEtag(etag: String) = settingsDataStore.setTagDictEtag(etag)

    suspend fun setTagDictReleaseTag(releaseTag: String) = settingsDataStore.setTagDictReleaseTag(releaseTag)

    suspend fun setTagDictUpdatedAt(updatedAt: Long) = settingsDataStore.setTagDictUpdatedAt(updatedAt)

    suspend fun setTagDictSyncState(etag: String, releaseTag: String, updatedAt: Long) =
        settingsDataStore.setTagDictSyncState(etag, releaseTag, updatedAt)

    suspend fun setSubtitleFontScale(scale: Float) = settingsDataStore.setSubtitleFontScale(scale)

    suspend fun setSubtitleBottomMarginFraction(fraction: Float) =
        settingsDataStore.setSubtitleBottomMarginFraction(fraction)

    suspend fun setSubtitleStrokeAlpha(alpha: Float) = settingsDataStore.setSubtitleStrokeAlpha(alpha)

    suspend fun setDefaultResizeMode(mode: String) = settingsDataStore.setDefaultResizeMode(mode)

    suspend fun setVolumeBoostPercent(percent: Int) = settingsDataStore.setVolumeBoostPercent(percent)

    suspend fun setSeriesRetentionMaxChapters(maxChapters: Int) =
        settingsDataStore.setSeriesRetentionMaxChapters(maxChapters)

    suspend fun setAutoDeleteReadChapters(enabled: Boolean) =
        settingsDataStore.setAutoDeleteReadChapters(enabled)

    suspend fun setAutoplayVideo(enabled: Boolean) = settingsDataStore.setAutoplayVideo(enabled)

    suspend fun setAutoContinueQueue(enabled: Boolean) = settingsDataStore.setAutoContinueQueue(enabled)

    suspend fun setBackgroundAudioPlayback(enabled: Boolean) =
        settingsDataStore.setBackgroundAudioPlayback(enabled)

    suspend fun setAutoPipEnabled(enabled: Boolean) = settingsDataStore.setAutoPipEnabled(enabled)

    suspend fun setReaderTapZonesEnabled(enabled: Boolean) = settingsDataStore.setReaderTapZonesEnabled(enabled)
    suspend fun setReaderShowStatusBar(enabled: Boolean) = settingsDataStore.setReaderShowStatusBar(enabled)
    suspend fun setReaderPrefetchPages(pages: Int) = settingsDataStore.setReaderPrefetchPages(pages)
    suspend fun setReaderMemoryBudgetMb(budgetMb: Int) = settingsDataStore.setReaderMemoryBudgetMb(budgetMb)

    suspend fun setReaderAutoSplitWidePages(enabled: Boolean) = settingsDataStore.setReaderAutoSplitWidePages(enabled)
    suspend fun setReaderImageUpscaleScale(factor: Int) = settingsDataStore.setReaderImageUpscaleScale(factor)
    suspend fun setNovelTypography(settings: NovelTypographySettings) =
        settingsDataStore.setNovelTypography(settings)

    suspend fun setImageLoadConcurrency(threads: Int) =
        settingsDataStore.setImageLoadConcurrency(threads)

    suspend fun setBackgroundSubscriptionSync(enabled: Boolean) =
        settingsDataStore.setBackgroundSubscriptionSync(enabled)

    suspend fun setPrivacyScreenSecure(enabled: Boolean) =
        settingsDataStore.setPrivacyScreenSecure(enabled)

    suspend fun setAppLockEnabled(enabled: Boolean) =
        settingsDataStore.setAppLockEnabled(enabled)

    suspend fun setAppLockTimeoutSeconds(seconds: Int) =
        settingsDataStore.setAppLockTimeoutSeconds(seconds)

    suspend fun setSiteHidden(siteId: SiteId, hidden: Boolean) = settingsDataStore.setSiteHidden(siteId, hidden)

    suspend fun setIncognitoMode(enabled: Boolean) =
        settingsDataStore.setIncognitoMode(enabled)

    suspend fun setIncognitoSiteIds(siteIds: Set<String>) =
        settingsDataStore.setIncognitoSiteIds(siteIds)

    suspend fun setSiteIncognito(siteId: SiteId, enabled: Boolean) =
        settingsDataStore.setSiteIncognito(siteId, enabled)

    fun isIncognitoForSite(siteId: String? = null): Boolean =
        settingsDataStore.isIncognitoForSite(siteId)

    fun isIncognitoForSite(siteId: SiteId?): Boolean =
        settingsDataStore.isIncognitoForSite(siteId)

    suspend fun setWebDavSyncCompleted(epochMs: Long, state: WebDavAutoSyncState) =
        settingsDataStore.setWebDavSyncCompleted(epochMs, state)

    suspend fun setUpdateNotificationsEnabled(enabled: Boolean) =
        settingsDataStore.setUpdateNotificationsEnabled(enabled)

    suspend fun setWebDavAutoSyncState(state: WebDavAutoSyncState) =
        settingsDataStore.setWebDavAutoSyncState(state)

    suspend fun clearWebDavSyncState() = settingsDataStore.clearWebDavSyncState()

    // ---- Room PlaybackPreferences (global "*" + per-site override) ----

    fun observeGlobalPlaybackPreferences(): Flow<PlaybackPreferences> =
        combine(
            playbackPreferencesDao.observeBySite(PlaybackPreferencesEntity.GLOBAL_SITE_ID),
            settings,
            ::resolveGlobalPlaybackPreferences,
        )

    fun observeSitePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences?> =
        playbackPreferencesDao.observeBySite(siteId.value).map { it?.toDomain() }

    /**
     * Resolves effective playback preferences for [siteId]:
     * per-site Room override -> global `"*"` Room row -> [AppSettings] defaults.
     */
    fun observeEffectivePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences> =
        combine(
            observeSitePlaybackPreferences(siteId),
            observeGlobalPlaybackPreferences(),
        ) { siteOverride, global ->
            siteOverride ?: global.copy(siteId = siteId)
        }

    suspend fun savePlaybackPreferences(preferences: PlaybackPreferences) {
        playbackPreferencesDao.upsert(preferences.toEntity())
    }

    suspend fun resetSitePlaybackPreferences(siteId: SiteId) {
        playbackPreferencesDao.deleteBySite(siteId.value)
    }

    // ---- Room ReaderPreferences (global "*" -> per-site "" -> per-book mediaId) ----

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
