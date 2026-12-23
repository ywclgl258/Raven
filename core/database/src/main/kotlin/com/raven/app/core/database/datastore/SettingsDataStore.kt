package com.raven.app.core.database.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteId
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen

/**
 * Reactive app settings and suspend writes backed by `raven_settings.preferences_pb`.
 *
 * Writes are grouped by capability so callers depend only on the surface they need:
 * [sites], [playback], [reader], [privacy], [appearance], [downloads], [sync] and [tutorials].
 */
class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
    private val installState: RavenInstallState = RavenInstallState.UPGRADE,
) {
    private val incognito = IncognitoSettings(dataStore)

    val discovery = DiscoverySettings(dataStore)

    val sites = SiteSettingsStore(dataStore, incognito, discovery)

    val playback = PlaybackSettingsStore(dataStore)

    val reader = ReaderSettingsStore(dataStore)

    val privacy = PrivacySettingsStore(dataStore, incognito)

    val appearance = AppearanceSettingsStore(dataStore)

    val downloads = DownloadSettingsStore(dataStore)

    val sync = SyncSettingsStore(dataStore)

    val tutorials = TutorialSettingsStore(dataStore)

    private val persistedSettings = dataStore.data.map { prefs ->
        incognito.seedFromEmission(prefs)
        mapSettingsSnapshot(prefs, installState)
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

    /** Exports portable user settings for encrypted backups. */
    suspend fun exportPortableSettings(): Map<String, String> = readPortableSettingsSnapshot().second

    internal suspend fun readPortableSettingsSnapshot(): Pair<AppSettings, Map<String, String>> =
        SettingsPortableBackup.readSnapshot(dataStore.data.first(), installState)

    internal suspend fun applyBackupHiddenSites(hiddenSites: Set<SiteId>) = sites.applyBackupHiddenSites(hiddenSites)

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

        /** `raven_settings.preferences_pb` location (the same file [createDataStore] uses). */
        fun preferencesFile(context: Context): File =
            context.applicationContext.preferencesDataStoreFile(FILE_NAME)

        fun createDataStore(context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { preferencesFile(context) },
            )

        internal fun encodeSiteIdList(siteIds: List<SiteId>): String = SettingsSerialization.encodeSiteIdList(siteIds)
        internal fun decodeSiteIdList(raw: String?): List<SiteId> = SettingsSerialization.decodeSiteIdList(raw)
    }
}
