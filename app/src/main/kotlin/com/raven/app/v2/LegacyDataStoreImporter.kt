package com.raven.app.v2

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as V1SettingsKeys
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.designsystem.theme.RavenThemeMode
import com.raven.app.shared.settings.model.SettingsKeys as V2SettingsKeys
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Narrow write surface decoupling [LegacyDataStoreImporter] from native [RavenCoreBridge] in JVM tests. */
internal interface LegacySettingsSink {
    fun isDatastoreV1Migrated(): Boolean
    fun markDatastoreV1Migrated()
    fun putString(key: String, value: String)
    fun putBool(key: String, value: Boolean)
    fun setGlobalIncognito(enabled: Boolean)
    fun setSiteIncognito(siteId: String, enabled: Boolean)
    fun setHiddenSites(siteIds: List<String>)
}

internal fun RavenCoreBridge.asLegacySettingsSink(): LegacySettingsSink = object : LegacySettingsSink {
    override fun isDatastoreV1Migrated(): Boolean = this@asLegacySettingsSink.isDatastoreV1Migrated()
    override fun markDatastoreV1Migrated() = this@asLegacySettingsSink.markDatastoreV1Migrated()
    override fun putString(key: String, value: String) = this@asLegacySettingsSink.settingPutString(key, value)
    override fun putBool(key: String, value: Boolean) = this@asLegacySettingsSink.settingPutBool(key, value)
    override fun setGlobalIncognito(enabled: Boolean) = this@asLegacySettingsSink.setGlobalIncognito(enabled)
    override fun setSiteIncognito(siteId: String, enabled: Boolean) =
        this@asLegacySettingsSink.setSiteIncognito(siteId, enabled)
    override fun setHiddenSites(siteIds: List<String>) = this@asLegacySettingsSink.setHiddenSites(siteIds)
}

/** Diagnostic outcome emitted by [LegacyDataStoreImporter.importIfNeeded]. */
data class LegacyDataStoreMigrationReport(
    val skippedAlreadyMigrated: Boolean = false,
    val sourceFound: Boolean = false,
    val importedKeyCount: Int = 0,
    val importedDynamicSiteKeys: Int = 0,
    val syncedIncognitoSites: Int = 0,
    val syncedHiddenSites: Int = 0,
)

/**
 * Idempotent single-run importer copying v1 `raven_settings.preferences_pb` into Rust SQLite
 * `app_settings` (v21). Preserves the original `.preferences_pb` file untouched on disk so v1
 * flows remain intact during phased cutover.
 */
object LegacyDataStoreImporter {
    const val SITE_LANGUAGE_PREFIX: String = V1SettingsKeys.SITE_LANGUAGE_PREFIX
    const val SITE_EXPLORE_FILTER_PREFIX: String = V1SettingsKeys.SITE_EXPLORE_FILTER_PREFIX
    private const val KEY_FAVORITES_GROUP_MODE: String = "favorites_group_mode"
    private const val KEY_WEBDAV_AUTO_SYNC_STATE: String = "webdav_auto_sync_state"

    /** All 72 public fixed v1 DataStore keys defined in `core/database/.../SettingsKeys.kt`. */
    val KNOWN_V1_FIXED_KEYS: Set<String> = setOf(
        V1SettingsKeys.KEY_ACTIVE_SITE_ID,
        V1SettingsKeys.KEY_STARTUP_DEFAULT_SITE_ID,
        V1SettingsKeys.KEY_PINNED_SITE_IDS,
        V1SettingsKeys.KEY_DYNAMIC_SITE_SORTING,
        V1SettingsKeys.KEY_CROSS_SEARCH_SITE_IDS,
        V1SettingsKeys.KEY_SITE_OPEN_COUNTS,
        V1SettingsKeys.KEY_SECTION_OPEN_COUNTS,
        V1SettingsKeys.KEY_TRANSLATE_TAGS,
        V1SettingsKeys.KEY_AUTO_FULLSCREEN,
        V1SettingsKeys.KEY_PREFERRED_QUALITY,
        V1SettingsKeys.KEY_DEFAULT_PLAYBACK_SPEED,
        V1SettingsKeys.KEY_STREAM_CACHE_ENABLED,
        V1SettingsKeys.KEY_SEEK_CACHE_ENABLED,
        V1SettingsKeys.KEY_DOWNLOAD_UNMETERED_ONLY,
        V1SettingsKeys.KEY_OFFLINE_CLEANUP_DAYS,
        V1SettingsKeys.KEY_SERIES_AUTO_CACHE_COUNT,
        V1SettingsKeys.KEY_DOWNLOAD_VIEW,
        KEY_FAVORITES_GROUP_MODE,
        V1SettingsKeys.KEY_STORAGE_LOCATION,
        V1SettingsKeys.KEY_PENDING_STORAGE_LOCATION,
        V1SettingsKeys.KEY_THEME_MODE,
        V1SettingsKeys.KEY_DYNAMIC_COLOR_ENABLED,
        V1SettingsKeys.KEY_REDUCE_TRANSPARENCY,
        V1SettingsKeys.KEY_UI_SOUND_EFFECTS_ENABLED,
        V1SettingsKeys.KEY_REDUCE_MOTION,
        V1SettingsKeys.KEY_HAPTIC_FEEDBACK,
        V1SettingsKeys.KEY_RAIL_EXTENDED,
        V1SettingsKeys.KEY_AUTO_UPDATE_CHECK,
        V1SettingsKeys.KEY_SITE_SWITCH_TUTORIAL_SEEN,
        V1SettingsKeys.KEY_SEEN_TUTORIALS,
        V1SettingsKeys.KEY_TAG_DICT_AUTO_SYNC,
        V1SettingsKeys.KEY_TAG_DICT_ETAG,
        V1SettingsKeys.KEY_TAG_DICT_RELEASE_TAG,
        V1SettingsKeys.KEY_TAG_DICT_UPDATED_AT,
        V1SettingsKeys.KEY_BLOCK_TAGS_GLOBALLY,
        V1SettingsKeys.KEY_BLOCKED_TERMS_ENABLED,
        V1SettingsKeys.KEY_AUTOPLAY_VIDEO,
        V1SettingsKeys.KEY_AUTO_CONTINUE_QUEUE,
        V1SettingsKeys.KEY_BACKGROUND_AUDIO_PLAYBACK,
        V1SettingsKeys.KEY_AUTO_PIP_ENABLED,
        V1SettingsKeys.KEY_READER_TAP_ZONES_ENABLED,
        V1SettingsKeys.KEY_READER_SHOW_STATUS_BAR,
        V1SettingsKeys.KEY_READER_PREFETCH_PAGES,
        V1SettingsKeys.KEY_READER_MEMORY_BUDGET_MB,
        V1SettingsKeys.KEY_READER_AUTO_SPLIT_WIDE_PAGES,
        V1SettingsKeys.KEY_READER_IMAGE_UPSCALE_SCALE,
        V1SettingsKeys.KEY_NOVEL_TYPOGRAPHY,
        V1SettingsKeys.KEY_IMAGE_LOAD_CONCURRENCY,
        V1SettingsKeys.KEY_BACKGROUND_SUBSCRIPTION_SYNC,
        V1SettingsKeys.KEY_PRIVACY_SCREEN_SECURE,
        V1SettingsKeys.KEY_APP_LOCK_ENABLED,
        V1SettingsKeys.KEY_APP_LOCK_TIMEOUT_SECONDS,
        V1SettingsKeys.KEY_HIDDEN_SITE_IDS,
        V1SettingsKeys.KEY_INCOGNITO_MODE,
        V1SettingsKeys.KEY_INCOGNITO_SITE_IDS,
        V1SettingsKeys.KEY_WEBDAV_LAST_SYNC_AT,
        V1SettingsKeys.KEY_UPDATE_NOTIFICATIONS_ENABLED,
        KEY_WEBDAV_AUTO_SYNC_STATE,
        V1SettingsKeys.KEY_LEGACY_PORTABLE_SETTINGS,
        V1SettingsKeys.KEY_SUBTITLE_FONT_SCALE,
        V1SettingsKeys.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        V1SettingsKeys.KEY_SUBTITLE_STROKE_ALPHA,
        V1SettingsKeys.KEY_DEFAULT_RESIZE_MODE,
        V1SettingsKeys.KEY_VOLUME_BOOST_PERCENT,
        V1SettingsKeys.KEY_SERIES_RETENTION_MAX_CHAPTERS,
        V1SettingsKeys.KEY_AUTO_DELETE_READ_CHAPTERS,
        V1SettingsKeys.KEY_AUDIO_PLAYBACK_SPEED,
        V1SettingsKeys.KEY_AUDIO_SEEK_STEP_SECONDS,
        V1SettingsKeys.KEY_AUDIO_EQUALIZER_ENABLED,
        V1SettingsKeys.KEY_AUDIO_EQUALIZER_BANDS,
        V1SettingsKeys.KEY_NOVEL_FONT_FAMILY,
        V1SettingsKeys.KEY_NOVEL_PAGE_ANIMATION,
    )

    internal suspend fun importIfNeeded(
        preferencesFile: File,
        dataStore: DataStore<Preferences>,
        sink: LegacySettingsSink,
    ): LegacyDataStoreMigrationReport {
        if (sink.isDatastoreV1Migrated()) {
            return LegacyDataStoreMigrationReport(skippedAlreadyMigrated = true)
        }
        if (!preferencesFile.isFile) {
            sink.markDatastoreV1Migrated()
            return LegacyDataStoreMigrationReport(sourceFound = false)
        }
        val snapshot = dataStore.data.first()
        return importSnapshot(snapshot, sink)
    }

    internal fun importSnapshot(
        snapshot: Preferences,
        sink: LegacySettingsSink,
    ): LegacyDataStoreMigrationReport {
        if (sink.isDatastoreV1Migrated()) {
            return LegacyDataStoreMigrationReport(skippedAlreadyMigrated = true)
        }
        val rawMap = linkedMapOf<String, Any>()
        var importedKeys = 0
        var dynamicSiteKeys = 0

        for ((prefKey, rawValue) in snapshot.asMap().entries.sortedBy { it.key.name }) {
            val name = prefKey.name
            if (writeRawPreference(name, rawValue, sink)) {
                rawMap[name] = rawValue
                importedKeys++
                if (name.startsWith(SITE_LANGUAGE_PREFIX) || name.startsWith(SITE_EXPLORE_FILTER_PREFIX)) {
                    dynamicSiteKeys++
                }
            }
        }

        val (incognitoCount, hiddenCount) = mirrorSemanticV2Settings(rawMap, sink)
        // Mark migrated strictly last so an interrupted process retries cleanly on next boot.
        sink.markDatastoreV1Migrated()

        return LegacyDataStoreMigrationReport(
            sourceFound = true,
            importedKeyCount = importedKeys,
            importedDynamicSiteKeys = dynamicSiteKeys,
            syncedIncognitoSites = incognitoCount,
            syncedHiddenSites = hiddenCount,
        )
    }

    private fun writeRawPreference(name: String, rawValue: Any, sink: LegacySettingsSink): Boolean =
        when (rawValue) {
            is Boolean -> {
                sink.putBool(name, rawValue)
                true
            }
            is String -> {
                sink.putString(name, rawValue)
                true
            }
            is Int, is Long, is Float, is Double -> {
                sink.putString(name, rawValue.toString())
                true
            }
            is Set<*> -> {
                sink.putString(name, encodeSortedStringSet(rawValue))
                true
            }
            else -> false
        }

    private fun mirrorSemanticV2Settings(
        rawMap: Map<String, Any>,
        sink: LegacySettingsSink,
    ): Pair<Int, Int> {
        (rawMap[V1SettingsKeys.KEY_THEME_MODE] as? String)?.let { raw ->
            val mapped = RavenThemeMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            if (mapped != null) sink.putString(V2SettingsKeys.THEME_MODE, mapped.name)
        }
        (rawMap[V1SettingsKeys.KEY_REDUCE_MOTION] as? Boolean)?.let {
            sink.putBool(V2SettingsKeys.REDUCE_MOTION, it)
        }
        (rawMap[V1SettingsKeys.KEY_REDUCE_TRANSPARENCY] as? Boolean)?.let {
            sink.putBool(V2SettingsKeys.REDUCE_TRANSPARENCY, it)
        }
        val defaultSite = (rawMap[V1SettingsKeys.KEY_STARTUP_DEFAULT_SITE_ID] as? String)
            ?.takeIf { it.isNotBlank() }
            ?: (rawMap[V1SettingsKeys.KEY_ACTIVE_SITE_ID] as? String)?.takeIf { it.isNotBlank() }
        if (defaultSite != null) {
            sink.putString(V2SettingsKeys.DEFAULT_SITE_ID, defaultSite.trim())
        }
        (rawMap[V1SettingsKeys.KEY_STORAGE_LOCATION] as? String)?.uppercase()?.let { mode ->
            if (mode == "PRIVATE" || mode == "SHARED") {
                sink.putString(V2SettingsKeys.STORAGE_ROOT_MODE, mode)
            }
        }
        (rawMap[V1SettingsKeys.KEY_INCOGNITO_MODE] as? Boolean)?.let { enabled ->
            sink.setGlobalIncognito(enabled)
            sink.putBool(V2SettingsKeys.GLOBAL_INCOGNITO, enabled)
        }
        val incognitoSites = sortedStrings(rawMap[V1SettingsKeys.KEY_INCOGNITO_SITE_IDS])
        if (incognitoSites != null) {
            incognitoSites.forEach { siteId -> sink.setSiteIncognito(siteId, true) }
            sink.putString(V2SettingsKeys.SITE_INCOGNITO_IDS, Json.encodeToString(incognitoSites))
        }
        val hiddenSites = sortedStrings(rawMap[V1SettingsKeys.KEY_HIDDEN_SITE_IDS])
        if (hiddenSites != null) {
            sink.setHiddenSites(hiddenSites)
            sink.putString(V2SettingsKeys.HIDDEN_SITE_IDS, Json.encodeToString(hiddenSites))
        }
        return (incognitoSites?.size ?: 0) to (hiddenSites?.size ?: 0)
    }

    private fun sortedStrings(rawValue: Any?): List<String>? {
        val set = rawValue as? Set<*> ?: return null
        return set.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }.sorted()
    }

    private fun encodeSortedStringSet(rawSet: Set<*>): String =
        Json.encodeToString(
            rawSet.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }.sorted(),
        )
}
