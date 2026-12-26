package com.raven.app.v2

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.raven.app.core.database.datastore.SettingsKeys as V1Keys
import com.raven.app.shared.settings.model.SettingsKeys as V2Keys
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyDataStoreImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeSettingsSink : LegacySettingsSink {
        var migrated: Boolean = false
        val strings = linkedMapOf<String, String>()
        val bools = linkedMapOf<String, Boolean>()
        var globalIncognito: Boolean? = null
        val incognitoSites = mutableMapOf<String, Boolean>()
        var savedHiddenSites: List<String> = emptyList()

        override fun isDatastoreV1Migrated(): Boolean = migrated
        override fun markDatastoreV1Migrated() {
            migrated = true
        }
        override fun putString(key: String, value: String) {
            strings[key] = value
        }
        override fun putBool(key: String, value: Boolean) {
            bools[key] = value
        }
        override fun setGlobalIncognito(enabled: Boolean) {
            globalIncognito = enabled
        }
        override fun setSiteIncognito(siteId: String, enabled: Boolean) {
            incognitoSites[siteId] = enabled
        }
        override fun setHiddenSites(siteIds: List<String>) {
            savedHiddenSites = siteIds
        }
    }

    @Test
    fun importsAll72FixedKeysAndDynamicSiteKeysWithSemanticMirrors() = runTest {
        val pbFile = File(tempFolder.newFolder("datastore"), "raven_settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { pbFile },
        )

        val boolKeys = setOf(
            V1Keys.KEY_DYNAMIC_SITE_SORTING, V1Keys.KEY_TRANSLATE_TAGS, V1Keys.KEY_AUTO_FULLSCREEN,
            V1Keys.KEY_STREAM_CACHE_ENABLED, V1Keys.KEY_SEEK_CACHE_ENABLED, V1Keys.KEY_DOWNLOAD_UNMETERED_ONLY,
            V1Keys.KEY_DYNAMIC_COLOR_ENABLED, V1Keys.KEY_REDUCE_TRANSPARENCY, V1Keys.KEY_UI_SOUND_EFFECTS_ENABLED,
            V1Keys.KEY_REDUCE_MOTION, V1Keys.KEY_HAPTIC_FEEDBACK, V1Keys.KEY_RAIL_EXTENDED,
            V1Keys.KEY_AUTO_UPDATE_CHECK, V1Keys.KEY_SITE_SWITCH_TUTORIAL_SEEN, V1Keys.KEY_TAG_DICT_AUTO_SYNC,
            V1Keys.KEY_BLOCK_TAGS_GLOBALLY, V1Keys.KEY_BLOCKED_TERMS_ENABLED, V1Keys.KEY_AUTOPLAY_VIDEO,
            V1Keys.KEY_AUTO_CONTINUE_QUEUE, V1Keys.KEY_BACKGROUND_AUDIO_PLAYBACK, V1Keys.KEY_AUTO_PIP_ENABLED,
            V1Keys.KEY_READER_TAP_ZONES_ENABLED, V1Keys.KEY_READER_SHOW_STATUS_BAR,
            V1Keys.KEY_READER_AUTO_SPLIT_WIDE_PAGES, V1Keys.KEY_BACKGROUND_SUBSCRIPTION_SYNC,
            V1Keys.KEY_PRIVACY_SCREEN_SECURE, V1Keys.KEY_APP_LOCK_ENABLED, V1Keys.KEY_INCOGNITO_MODE,
            V1Keys.KEY_UPDATE_NOTIFICATIONS_ENABLED, V1Keys.KEY_AUTO_DELETE_READ_CHAPTERS,
            V1Keys.KEY_AUDIO_EQUALIZER_ENABLED,
        )
        val intKeys = setOf(
            V1Keys.KEY_OFFLINE_CLEANUP_DAYS, V1Keys.KEY_SERIES_AUTO_CACHE_COUNT, V1Keys.KEY_READER_PREFETCH_PAGES,
            V1Keys.KEY_READER_MEMORY_BUDGET_MB, V1Keys.KEY_READER_IMAGE_UPSCALE_SCALE, V1Keys.KEY_IMAGE_LOAD_CONCURRENCY,
            V1Keys.KEY_APP_LOCK_TIMEOUT_SECONDS, V1Keys.KEY_VOLUME_BOOST_PERCENT,
            V1Keys.KEY_SERIES_RETENTION_MAX_CHAPTERS, V1Keys.KEY_AUDIO_SEEK_STEP_SECONDS,
        )
        val longKeys = setOf(V1Keys.KEY_TAG_DICT_UPDATED_AT, V1Keys.KEY_WEBDAV_LAST_SYNC_AT)
        val floatKeys = setOf(
            V1Keys.KEY_DEFAULT_PLAYBACK_SPEED, V1Keys.KEY_SUBTITLE_FONT_SCALE,
            V1Keys.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION, V1Keys.KEY_SUBTITLE_STROKE_ALPHA,
            V1Keys.KEY_AUDIO_PLAYBACK_SPEED,
        )
        val stringSetKeys = setOf(V1Keys.KEY_HIDDEN_SITE_IDS, V1Keys.KEY_INCOGNITO_SITE_IDS)

        assertEquals(72, LegacyDataStoreImporter.KNOWN_V1_FIXED_KEYS.size)

        dataStore.edit { prefs ->
            LegacyDataStoreImporter.KNOWN_V1_FIXED_KEYS.forEachIndexed { idx, key ->
                when (key) {
                    V1Keys.KEY_THEME_MODE -> prefs[stringPreferencesKey(key)] = "LIGHT"
                    V1Keys.KEY_STORAGE_LOCATION -> prefs[stringPreferencesKey(key)] = "SHARED"
                    V1Keys.KEY_STARTUP_DEFAULT_SITE_ID -> prefs[stringPreferencesKey(key)] = "jmcomic"
                    V1Keys.KEY_ACTIVE_SITE_ID -> prefs[stringPreferencesKey(key)] = "ehentai"
                    V1Keys.KEY_INCOGNITO_SITE_IDS -> prefs[stringSetPreferencesKey(key)] = setOf("exhentai", "hanime1")
                    V1Keys.KEY_HIDDEN_SITE_IDS -> prefs[stringSetPreferencesKey(key)] = setOf("hitomi", "nhentai")
                    V1Keys.KEY_REDUCE_MOTION -> prefs[booleanPreferencesKey(key)] = true
                    V1Keys.KEY_REDUCE_TRANSPARENCY -> prefs[booleanPreferencesKey(key)] = true
                    V1Keys.KEY_INCOGNITO_MODE -> prefs[booleanPreferencesKey(key)] = true
                    in boolKeys -> prefs[booleanPreferencesKey(key)] = idx % 2 == 0
                    in intKeys -> prefs[intPreferencesKey(key)] = idx + 10
                    in longKeys -> prefs[longPreferencesKey(key)] = 1_700_000_000_000L + idx
                    in floatKeys -> prefs[floatPreferencesKey(key)] = 1.25f
                    in stringSetKeys -> prefs[stringSetPreferencesKey(key)] = setOf("a", "b")
                    else -> prefs[stringPreferencesKey(key)] = "val_$idx"
                }
            }
            prefs[stringPreferencesKey("${LegacyDataStoreImporter.SITE_LANGUAGE_PREFIX}jmcomic")] = "zh-TW"
            prefs[stringPreferencesKey("${LegacyDataStoreImporter.SITE_LANGUAGE_PREFIX}ehentai")] = "en"
            prefs[stringPreferencesKey("${LegacyDataStoreImporter.SITE_EXPLORE_FILTER_PREFIX}hanime1")] = "{\"sort\":\"new\"}"
            prefs[stringPreferencesKey("${LegacyDataStoreImporter.SITE_EXPLORE_FILTER_PREFIX}linovelib")] = "{\"tag\":\"fantasy\"}"
        }

        val sink = FakeSettingsSink()
        val report = LegacyDataStoreImporter.importIfNeeded(pbFile, dataStore, sink)

        assertFalse(report.skippedAlreadyMigrated)
        assertTrue(report.sourceFound)
        assertEquals(76, report.importedKeyCount)
        assertEquals(4, report.importedDynamicSiteKeys)
        assertEquals(2, report.syncedIncognitoSites)
        assertEquals(2, report.syncedHiddenSites)
        assertTrue(sink.isDatastoreV1Migrated())
        assertTrue(pbFile.isFile)

        // Check raw type preservation
        assertEquals("zh-TW", sink.strings["site_language_jmcomic"])
        assertEquals("{\"sort\":\"new\"}", sink.strings["site_explore_filter_hanime1"])
        assertEquals("1.25", sink.strings[V1Keys.KEY_DEFAULT_PLAYBACK_SPEED])
        assertEquals(Json.encodeToString(listOf("exhentai", "hanime1")), sink.strings[V1Keys.KEY_INCOGNITO_SITE_IDS])

        // Check v2 semantic mirrors & Rust incognito/hidden sync
        assertEquals("LIGHT", sink.strings[V2Keys.THEME_MODE])
        assertEquals(true, sink.bools[V2Keys.REDUCE_MOTION])
        assertEquals(true, sink.bools[V2Keys.REDUCE_TRANSPARENCY])
        assertEquals("jmcomic", sink.strings[V2Keys.DEFAULT_SITE_ID])
        assertEquals("SHARED", sink.strings[V2Keys.STORAGE_ROOT_MODE])
        assertEquals(true, sink.globalIncognito)
        assertEquals(true, sink.bools[V2Keys.GLOBAL_INCOGNITO])
        assertEquals(mapOf("exhentai" to true, "hanime1" to true), sink.incognitoSites)
        assertEquals(listOf("hitomi", "nhentai"), sink.savedHiddenSites)
    }

    @Test
    fun idempotentSecondRunSkipsAndPreservesNewerV2Values() = runTest {
        val pbFile = File(tempFolder.newFolder("idem"), "raven_settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { pbFile },
        )
        dataStore.edit { it[stringPreferencesKey(V1Keys.KEY_THEME_MODE)] = "LIGHT" }

        val sink = FakeSettingsSink()
        val first = LegacyDataStoreImporter.importIfNeeded(pbFile, dataStore, sink)
        assertEquals(1, first.importedKeyCount)
        assertEquals("LIGHT", sink.strings[V2Keys.THEME_MODE])

        // User changes theme in v2 after migration.
        sink.putString(V2Keys.THEME_MODE, "DARK")
        val second = LegacyDataStoreImporter.importIfNeeded(pbFile, dataStore, sink)

        assertTrue(second.skippedAlreadyMigrated)
        assertEquals(0, second.importedKeyCount)
        assertEquals("DARK", sink.strings[V2Keys.THEME_MODE])
    }

    @Test
    fun freshInstallWithoutPbFileMarksMigratedWithZeroImports() = runTest {
        val missingFile = File(tempFolder.newFolder("fresh"), "raven_settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { missingFile },
        )
        val sink = FakeSettingsSink()

        val report = LegacyDataStoreImporter.importIfNeeded(missingFile, dataStore, sink)

        assertFalse(report.skippedAlreadyMigrated)
        assertFalse(report.sourceFound)
        assertEquals(0, report.importedKeyCount)
        assertTrue(sink.isDatastoreV1Migrated())
    }
}
