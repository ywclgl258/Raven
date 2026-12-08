package com.raven.app.core.database.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen

/** Reactive app settings and suspend writes backed by `raven_settings.preferences_pb`. */
class SettingsDataStore(private val dataStore: DataStore<Preferences>) :
    AudioNovelSettings by AudioNovelSettingsStore(dataStore) {
    private val writes = SettingsWrites(dataStore)
    private val incognito = IncognitoSettings(dataStore)
    val discovery = DiscoverySettings(dataStore)

    private val persistedSettings = dataStore.data.map { prefs ->
        incognito.seedFromEmission(prefs)
        mapSettingsSnapshot(prefs)
    }

    // Long-lived subscribers retry transient I/O. One-shot persisted snapshots surface failures.
    val settings: Flow<AppSettings> = incognito.withSessionOverlay(
        persistedSettings.retryWhen { error, attempt ->
            if (error !is IOException) throw error
            delay((attempt + 1).coerceAtMost(30L) * 1_000L)
            true
        },
    )

    suspend fun currentSettings(): AppSettings = settings.first()
    suspend fun readPersistedSettings(): AppSettings = persistedSettings.first()

    suspend fun selectDiscoveryScope(scope: DiscoveryScope) = discovery.selectScope(scope)

    suspend fun setActiveSiteId(siteId: SiteId) = incognito.selectActiveSite(siteId, recordOpen = false)
    suspend fun selectActiveSiteAndRecordOpen(siteId: SiteId) = incognito.selectActiveSite(siteId, recordOpen = true)
    suspend fun recordSiteOpen(siteId: SiteId) = incognito.recordSiteOpen(siteId)
    suspend fun recordSectionOpen(siteId: SiteId, sectionId: String) = incognito.recordSectionOpen(siteId, sectionId)

    suspend fun setSiteExploreFilter(siteId: SiteId, filter: ExploreFilterState?) = incognito.setExploreFilter(siteId, filter)

    suspend fun setSiteExploreFilterAndRecordSection(
        siteId: SiteId,
        filter: ExploreFilterState?,
        recordedSectionId: String?,
    ) = incognito.setExploreFilter(siteId, filter, recordedSectionId, skipHiddenSites = true)

    suspend fun setStartupDefaultSiteId(siteId: SiteId?) = writes.setStartupDefaultSiteId(siteId)
    suspend fun setPinnedSiteIds(siteIds: List<SiteId>) = writes.setSiteIds(Keys.PINNED_SITE_IDS, siteIds)
    suspend fun togglePinnedSite(siteId: SiteId): List<SiteId> = writes.togglePinnedSite(siteId)
    suspend fun setDynamicSiteSorting(enabled: Boolean) = writes.set(Keys.DYNAMIC_SITE_SORTING, enabled)
    suspend fun setCrossSearchSiteIds(siteIds: List<SiteId>) = writes.setSiteIds(Keys.CROSS_SEARCH_SITE_IDS, siteIds)
    suspend fun setSiteLanguage(siteId: SiteId, language: ComicLanguage) = writes.setSiteLanguage(siteId, language)

    suspend fun setTranslateTags(enabled: Boolean) = writes.set(Keys.TRANSLATE_TAGS, enabled)
    suspend fun setTagDictAutoSync(enabled: Boolean) = writes.set(Keys.TAG_DICT_AUTO_SYNC, enabled)
    suspend fun setTagDictEtag(etag: String) = writes.set(Keys.TAG_DICT_ETAG, etag.trim())
    suspend fun setTagDictReleaseTag(releaseTag: String) = writes.set(Keys.TAG_DICT_RELEASE_TAG, releaseTag.trim())
    suspend fun setTagDictUpdatedAt(updatedAt: Long) = writes.set(Keys.TAG_DICT_UPDATED_AT, updatedAt.coerceAtLeast(0L))
    suspend fun setTagDictSyncState(etag: String, releaseTag: String, updatedAt: Long) = writes.setTagDictSyncState(etag, releaseTag, updatedAt)

    suspend fun setAutoFullscreen(enabled: Boolean) = writes.set(Keys.AUTO_FULLSCREEN, enabled)
    suspend fun setPreferredQuality(quality: String) = writes.setPreferredQuality(quality)
    suspend fun setDefaultPlaybackSpeed(speed: Float) = writes.setDefaultPlaybackSpeed(speed)
    suspend fun setStreamCacheEnabled(enabled: Boolean) = writes.set(Keys.STREAM_CACHE_ENABLED, enabled)
    suspend fun setSeekCacheEnabled(enabled: Boolean) = writes.set(Keys.SEEK_CACHE_ENABLED, enabled)
    suspend fun setAutoplayVideo(enabled: Boolean) = writes.set(Keys.AUTOPLAY_VIDEO, enabled)
    suspend fun setAutoContinueQueue(enabled: Boolean) = writes.set(Keys.AUTO_CONTINUE_QUEUE, enabled)
    suspend fun setBackgroundAudioPlayback(enabled: Boolean) = writes.set(Keys.BACKGROUND_AUDIO_PLAYBACK, enabled)
    suspend fun setAutoPipEnabled(enabled: Boolean) = writes.set(Keys.AUTO_PIP_ENABLED, enabled)
    suspend fun setDefaultResizeMode(mode: String) = writes.setDefaultResizeMode(mode)
    suspend fun setVolumeBoostPercent(percent: Int) = writes.setVolumeBoostPercent(percent)
    suspend fun setSubtitleFontScale(scale: Float) = writes.setSubtitleFontScale(scale)
    suspend fun setSubtitleBottomMarginFraction(fraction: Float) = writes.setSubtitleBottomMarginFraction(fraction)
    suspend fun setSubtitleStrokeAlpha(alpha: Float) = writes.setSubtitleStrokeAlpha(alpha)

    suspend fun setReaderTapZonesEnabled(enabled: Boolean) = writes.set(Keys.READER_TAP_ZONES_ENABLED, enabled)
    suspend fun setReaderShowStatusBar(enabled: Boolean) = writes.set(Keys.READER_SHOW_STATUS_BAR, enabled)
    suspend fun setReaderPrefetchPages(pages: Int) = writes.setReaderPrefetchPages(pages)
    suspend fun setReaderMemoryBudgetMb(budgetMb: Int) = writes.setReaderMemoryBudgetMb(budgetMb)
    suspend fun setReaderAutoSplitWidePages(enabled: Boolean) = writes.set(Keys.READER_AUTO_SPLIT_WIDE_PAGES, enabled)
    suspend fun setReaderImageUpscaleScale(factor: Int) = writes.setReaderImageUpscaleScale(factor)
    suspend fun setNovelTypography(settings: com.raven.app.core.database.model.NovelTypographySettings) =
        writes.setNovelTypography(settings)
    suspend fun setImageLoadConcurrency(threads: Int) = writes.setImageLoadConcurrency(threads)
    suspend fun setBackgroundSubscriptionSync(enabled: Boolean) = writes.set(Keys.BACKGROUND_SUBSCRIPTION_SYNC, enabled)
    suspend fun setSeriesRetentionMaxChapters(maxChapters: Int) = writes.set(Keys.SERIES_RETENTION_MAX_CHAPTERS, maxChapters.coerceAtLeast(0))
    suspend fun setAutoDeleteReadChapters(enabled: Boolean) = writes.set(Keys.AUTO_DELETE_READ_CHAPTERS, enabled)

    suspend fun setOfflineCleanup(policy: OfflineAutoCleanupPolicy) = writes.set(Keys.OFFLINE_CLEANUP_DAYS, policy.days)
    suspend fun setSeriesAutoCacheCount(count: Int) = writes.set(Keys.SERIES_AUTO_CACHE_COUNT, count.coerceIn(1, 5))
    suspend fun setDownloadUnmeteredOnly(enabled: Boolean) = writes.set(Keys.DOWNLOAD_UNMETERED_ONLY, enabled)
    suspend fun setDownloadSort(sort: String) = writes.updateDownloadView { it.copy(sort = sort) }
    suspend fun setDownloadGroupMode(groupMode: String) = writes.updateDownloadView { it.copy(groupMode = groupMode) }
    suspend fun setDownloadTagMatchAll(matchAll: Boolean) = writes.updateDownloadView { it.copy(tagMatchAll = matchAll) }
    suspend fun setFavoritesGroupMode(groupMode: String) = writes.set(Keys.FAVORITES_GROUP_MODE, groupMode)

    suspend fun setStorageLocation(location: StorageLocation) = writes.set(Keys.STORAGE_LOCATION, location.name)
    suspend fun setPendingStorageLocation(location: StorageLocation?) = writes.set(Keys.PENDING_STORAGE_LOCATION, location?.name.orEmpty())
    suspend fun applyPendingStorageLocation(): StorageLocation? = writes.applyPendingStorageLocation()

    suspend fun setThemeMode(mode: ThemeMode) = writes.set(Keys.THEME_MODE, mode.name)
    suspend fun setDynamicColorEnabled(enabled: Boolean) = writes.set(Keys.DYNAMIC_COLOR_ENABLED, enabled)
    suspend fun setReduceTransparency(enabled: Boolean) = writes.set(Keys.REDUCE_TRANSPARENCY, enabled)
    suspend fun setUiSoundEffectsEnabled(enabled: Boolean) = writes.set(Keys.UI_SOUND_EFFECTS_ENABLED, enabled)
    suspend fun setReduceMotion(enabled: Boolean) = writes.set(Keys.REDUCE_MOTION, enabled)
    suspend fun setHapticFeedbackEnabled(enabled: Boolean) = writes.set(Keys.HAPTIC_FEEDBACK, enabled)
    suspend fun setRailExtended(enabled: Boolean) = writes.set(Keys.RAIL_EXTENDED, enabled)
    suspend fun setAutoUpdateCheck(enabled: Boolean) = writes.set(Keys.AUTO_UPDATE_CHECK, enabled)
    suspend fun setUpdateNotificationsEnabled(enabled: Boolean) = writes.set(Keys.UPDATE_NOTIFICATIONS_ENABLED, enabled)

    suspend fun setSiteSwitchTutorialSeen(seen: Boolean) = writes.set(Keys.SITE_SWITCH_TUTORIAL_SEEN, seen)
    suspend fun consumeSiteSwitchTutorial(): Boolean = writes.consumeSiteSwitchTutorial()
    suspend fun markTutorialSeen(tutorialId: String) = writes.markTutorialSeen(tutorialId)
    suspend fun markTutorialsSeen(tutorialIds: Collection<String>) = writes.markTutorialsSeen(tutorialIds)
    suspend fun resetAllTutorials() = writes.resetAllTutorials()

    suspend fun setPrivacyScreenSecure(enabled: Boolean) = writes.set(Keys.PRIVACY_SCREEN_SECURE, enabled)
    suspend fun setAppLockEnabled(enabled: Boolean) = writes.set(Keys.APP_LOCK_ENABLED, enabled)
    suspend fun setAppLockTimeoutSeconds(seconds: Int) = writes.set(Keys.APP_LOCK_TIMEOUT_SECONDS, seconds.coerceIn(0, 3600))
    suspend fun setSiteHidden(siteId: SiteId, hidden: Boolean) = writes.setSiteHidden(siteId, hidden)

    fun isIncognitoForSite(siteId: String? = null): Boolean = incognito.isIncognitoForSite(siteId)
    fun isIncognitoForSite(siteId: SiteId?): Boolean = isIncognitoForSite(siteId?.value)
    suspend fun isIncognitoForSiteAsync(siteId: String? = null): Boolean = incognito.isIncognitoForSiteAsync(siteId)
    suspend fun setIncognitoMode(enabled: Boolean) = incognito.setIncognitoMode(enabled)
    suspend fun setIncognitoSiteIds(siteIds: Set<String>) = incognito.setIncognitoSiteIds(siteIds)
    suspend fun setSiteIncognito(siteId: SiteId, enabled: Boolean) = setSiteIncognito(siteId.value, enabled)
    suspend fun setSiteIncognito(siteId: String, enabled: Boolean) = incognito.setSiteIncognito(siteId, enabled)

    suspend fun setWebDavSyncCompleted(epochMs: Long, state: WebDavAutoSyncState) = writes.setWebDavSyncCompleted(epochMs, state)
    suspend fun setWebDavAutoSyncState(state: WebDavAutoSyncState) = writes.set(Keys.WEBDAV_AUTO_SYNC_STATE, SettingsSerialization.encodeWebDavAutoSyncState(state))
    suspend fun clearWebDavSyncState() = writes.clearWebDavSyncState()

    /** Exports portable user settings for encrypted backups. */
    suspend fun exportPortableSettings(): Map<String, String> = readPortableSettingsSnapshot().second

    internal suspend fun readPortableSettingsSnapshot(): Pair<AppSettings, Map<String, String>> = SettingsPortableBackup.readSnapshot(dataStore.data.first())

    internal suspend fun applyBackupHiddenSites(hiddenSites: Set<SiteId>) = writes.applyBackupHiddenSites(hiddenSites)

    suspend fun applyBackupSettings(settingsMap: Map<String, String>, siteLanguages: Map<SiteId, ComicLanguage>) =
        commitBackupSettings(restoreId = null) { settingsMap to siteLanguages }
    internal suspend fun commitBackupSettings(
        restoreId: String?,
        snapshot: () -> Pair<Map<String, String>, Map<SiteId, ComicLanguage>>,
    ) = incognito.updatePolicy { prefs -> SettingsPortableBackup.applyRestore(prefs, restoreId, snapshot) }
    companion object {
        /** Produces `raven_settings.preferences_pb` via [Context.preferencesDataStoreFile]. */
        const val FILE_NAME: String = "raven_settings"

        /** Typed preference keys exposed through the settings entry point. */
        val Keys: SettingsKeys get() = SettingsKeys

        const val KEY_ACTIVE_SITE_ID: String = SettingsKeys.KEY_ACTIVE_SITE_ID
        const val KEY_STARTUP_DEFAULT_SITE_ID: String = SettingsKeys.KEY_STARTUP_DEFAULT_SITE_ID
        const val KEY_PINNED_SITE_IDS: String = SettingsKeys.KEY_PINNED_SITE_IDS
        const val KEY_DYNAMIC_SITE_SORTING: String = SettingsKeys.KEY_DYNAMIC_SITE_SORTING
        const val KEY_CROSS_SEARCH_SITE_IDS: String = SettingsKeys.KEY_CROSS_SEARCH_SITE_IDS
        const val KEY_SITE_OPEN_COUNTS: String = SettingsKeys.KEY_SITE_OPEN_COUNTS
        const val KEY_SECTION_OPEN_COUNTS: String = SettingsKeys.KEY_SECTION_OPEN_COUNTS
        const val SITE_LANGUAGE_PREFIX: String = SettingsKeys.SITE_LANGUAGE_PREFIX
        const val SITE_EXPLORE_FILTER_PREFIX: String = SettingsKeys.SITE_EXPLORE_FILTER_PREFIX
        const val KEY_TRANSLATE_TAGS: String = SettingsKeys.KEY_TRANSLATE_TAGS
        const val KEY_AUTO_FULLSCREEN: String = SettingsKeys.KEY_AUTO_FULLSCREEN
        const val KEY_PREFERRED_QUALITY: String = SettingsKeys.KEY_PREFERRED_QUALITY
        const val KEY_DEFAULT_PLAYBACK_SPEED: String = SettingsKeys.KEY_DEFAULT_PLAYBACK_SPEED
        const val KEY_STREAM_CACHE_ENABLED: String = SettingsKeys.KEY_STREAM_CACHE_ENABLED
        const val KEY_SEEK_CACHE_ENABLED: String = SettingsKeys.KEY_SEEK_CACHE_ENABLED
        const val KEY_DOWNLOAD_UNMETERED_ONLY: String = SettingsKeys.KEY_DOWNLOAD_UNMETERED_ONLY
        const val KEY_OFFLINE_CLEANUP_DAYS: String = SettingsKeys.KEY_OFFLINE_CLEANUP_DAYS
        const val KEY_SERIES_AUTO_CACHE_COUNT: String = SettingsKeys.KEY_SERIES_AUTO_CACHE_COUNT
        const val KEY_DOWNLOAD_VIEW: String = SettingsKeys.KEY_DOWNLOAD_VIEW
        const val KEY_STORAGE_LOCATION: String = SettingsKeys.KEY_STORAGE_LOCATION
        const val KEY_PENDING_STORAGE_LOCATION: String = SettingsKeys.KEY_PENDING_STORAGE_LOCATION
        const val KEY_THEME_MODE: String = SettingsKeys.KEY_THEME_MODE
        const val KEY_DYNAMIC_COLOR_ENABLED: String = SettingsKeys.KEY_DYNAMIC_COLOR_ENABLED
        const val KEY_REDUCE_TRANSPARENCY: String = SettingsKeys.KEY_REDUCE_TRANSPARENCY
        const val KEY_UI_SOUND_EFFECTS_ENABLED: String = SettingsKeys.KEY_UI_SOUND_EFFECTS_ENABLED
        const val KEY_REDUCE_MOTION: String = SettingsKeys.KEY_REDUCE_MOTION
        const val KEY_HAPTIC_FEEDBACK: String = SettingsKeys.KEY_HAPTIC_FEEDBACK
        const val KEY_RAIL_EXTENDED: String = SettingsKeys.KEY_RAIL_EXTENDED
        const val KEY_AUTO_UPDATE_CHECK: String = SettingsKeys.KEY_AUTO_UPDATE_CHECK
        const val KEY_SITE_SWITCH_TUTORIAL_SEEN: String = SettingsKeys.KEY_SITE_SWITCH_TUTORIAL_SEEN
        const val KEY_SEEN_TUTORIALS: String = SettingsKeys.KEY_SEEN_TUTORIALS
        const val KEY_TAG_DICT_AUTO_SYNC: String = SettingsKeys.KEY_TAG_DICT_AUTO_SYNC
        const val KEY_TAG_DICT_ETAG: String = SettingsKeys.KEY_TAG_DICT_ETAG
        const val KEY_TAG_DICT_RELEASE_TAG: String = SettingsKeys.KEY_TAG_DICT_RELEASE_TAG
        const val KEY_TAG_DICT_UPDATED_AT: String = SettingsKeys.KEY_TAG_DICT_UPDATED_AT
        const val KEY_BLOCK_TAGS_GLOBALLY: String = SettingsKeys.KEY_BLOCK_TAGS_GLOBALLY
        const val KEY_BLOCKED_TERMS_ENABLED: String = SettingsKeys.KEY_BLOCKED_TERMS_ENABLED
        const val KEY_AUTOPLAY_VIDEO: String = SettingsKeys.KEY_AUTOPLAY_VIDEO
        const val KEY_AUTO_CONTINUE_QUEUE: String = SettingsKeys.KEY_AUTO_CONTINUE_QUEUE
        const val KEY_BACKGROUND_AUDIO_PLAYBACK: String = SettingsKeys.KEY_BACKGROUND_AUDIO_PLAYBACK
        const val KEY_AUTO_PIP_ENABLED: String = SettingsKeys.KEY_AUTO_PIP_ENABLED
        const val KEY_READER_TAP_ZONES_ENABLED: String = SettingsKeys.KEY_READER_TAP_ZONES_ENABLED
        const val KEY_READER_SHOW_STATUS_BAR: String = SettingsKeys.KEY_READER_SHOW_STATUS_BAR
        const val KEY_READER_PREFETCH_PAGES: String = SettingsKeys.KEY_READER_PREFETCH_PAGES
        const val KEY_READER_MEMORY_BUDGET_MB: String = SettingsKeys.KEY_READER_MEMORY_BUDGET_MB
        const val KEY_READER_AUTO_SPLIT_WIDE_PAGES: String = SettingsKeys.KEY_READER_AUTO_SPLIT_WIDE_PAGES
        const val KEY_IMAGE_LOAD_CONCURRENCY: String = SettingsKeys.KEY_IMAGE_LOAD_CONCURRENCY
        const val KEY_BACKGROUND_SUBSCRIPTION_SYNC: String = SettingsKeys.KEY_BACKGROUND_SUBSCRIPTION_SYNC
        const val KEY_PRIVACY_SCREEN_SECURE: String = SettingsKeys.KEY_PRIVACY_SCREEN_SECURE
        const val KEY_APP_LOCK_ENABLED: String = SettingsKeys.KEY_APP_LOCK_ENABLED
        const val KEY_APP_LOCK_TIMEOUT_SECONDS: String = SettingsKeys.KEY_APP_LOCK_TIMEOUT_SECONDS
        const val KEY_HIDDEN_SITE_IDS: String = SettingsKeys.KEY_HIDDEN_SITE_IDS
        const val KEY_INCOGNITO_MODE: String = SettingsKeys.KEY_INCOGNITO_MODE
        const val KEY_INCOGNITO_SITE_IDS: String = SettingsKeys.KEY_INCOGNITO_SITE_IDS
        const val KEY_WEBDAV_LAST_SYNC_AT: String = SettingsKeys.KEY_WEBDAV_LAST_SYNC_AT
        const val KEY_UPDATE_NOTIFICATIONS_ENABLED: String = SettingsKeys.KEY_UPDATE_NOTIFICATIONS_ENABLED
        const val KEY_LEGACY_PORTABLE_SETTINGS: String = SettingsKeys.KEY_LEGACY_PORTABLE_SETTINGS
        const val KEY_SUBTITLE_FONT_SCALE: String = SettingsKeys.KEY_SUBTITLE_FONT_SCALE
        const val KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION: String = SettingsKeys.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION
        const val KEY_SUBTITLE_STROKE_ALPHA: String = SettingsKeys.KEY_SUBTITLE_STROKE_ALPHA
        const val KEY_DEFAULT_RESIZE_MODE: String = SettingsKeys.KEY_DEFAULT_RESIZE_MODE
        const val KEY_VOLUME_BOOST_PERCENT: String = SettingsKeys.KEY_VOLUME_BOOST_PERCENT
        const val KEY_SERIES_RETENTION_MAX_CHAPTERS: String = SettingsKeys.KEY_SERIES_RETENTION_MAX_CHAPTERS
        const val KEY_AUTO_DELETE_READ_CHAPTERS: String = SettingsKeys.KEY_AUTO_DELETE_READ_CHAPTERS

        val PORTABLE_BACKUP_KEYS: Set<String> = SettingsPortableBackup.keys

        fun createDataStore(context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.applicationContext.preferencesDataStoreFile(FILE_NAME) },
            )

        internal fun encodeSiteIdList(siteIds: List<SiteId>): String = SettingsSerialization.encodeSiteIdList(siteIds)
        internal fun decodeSiteIdList(raw: String?): List<SiteId> = SettingsSerialization.decodeSiteIdList(raw)
    }
}
