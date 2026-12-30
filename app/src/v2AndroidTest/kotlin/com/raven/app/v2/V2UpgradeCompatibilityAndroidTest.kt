package com.raven.app.v2

import android.os.Bundle
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.datastore.SettingsKeys as V1Keys
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.playback.ProxyLoopbackDataSourceFactory
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.AndroidKeyStoreVaultCipher
import com.raven.app.shared.bridge.FavoriteRecordModel
import com.raven.app.shared.bridge.PluginSummaryModel
import com.raven.app.shared.bridge.ProxyStreamRequest
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.verifyBundledPlugins
import com.raven.app.shared.bridge.verifyReaderProgress
import com.raven.app.shared.bridge.verifyLibraryCollections
import com.raven.app.shared.bridge.verifyLibraryRoundTrip
import com.raven.app.startupSitePlan
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device cover-upgrade compatibility suite running strictly inside isolated `com.raven.app.debug`
 * temp storage under `context.cacheDir` — never touches the user's personal `com.raven.app` data.
 */
@RunWith(AndroidJUnit4::class)
class V2UpgradeCompatibilityAndroidTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var tempRoot: File
    private val preferenceScope = CoroutineScope(Dispatchers.IO)

    @Before
    fun setUp() {
        tempRoot = File(context.cacheDir, "v2-upgrade-test-${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        preferenceScope.cancel()
        tempRoot.deleteRecursively()
    }

    private fun openIsolatedBridge(name: String): RavenCoreBridge {
        val dbFile = File(tempRoot, "$name.db")
        val vaultPort = VaultCipherOsVaultPort(AndroidKeyStoreVaultCipher())
        return RavenCoreBridge.open(dbFile.absolutePath, vaultPort)
    }

    @Test
    fun coldStartMatchesDefaultAndroidForAllLiveAndFrozenPreferences() {
        val available = AndroidRavenV2Runtime.discoverAvailableSites(context).values.map {
            PluginSummaryModel(it.id, it.id, it.group, "pending")
        }
        val all = SiteId.ALL_LIVE
        val last = SiteId.HITOMI
        openIsolatedBridge("navigation").use { bridge ->
            bridge.settingPutString(V1Keys.KEY_ACTIVE_SITE_ID, last.value)
            for (preferred in all + SiteId.FROZEN) {
                bridge.settingPutString(ImportedSettingsKeys.DEFAULT_SITE_ID, preferred.value)
                for (hidden in listOf(emptySet(), setOf(preferred), setOf(preferred, last))) {
                    val settings = AppSettings(
                        activeSiteId = last,
                        startupDefaultSiteId = preferred,
                        hiddenSiteIds = hidden,
                    )
                    val jni = startupSitePlan(settings, all)
                    bridge.settingPutString(ImportedSettingsKeys.HIDDEN_SITE_IDS, hidden.joinToString(",") { it.value })
                    val shared = bridge.browseNavigation(available.reversed())
                    val visible = all.filterNot { it in hidden }
                    val expected = listOf(preferred, last).firstOrNull { it in visible }
                    assertEquals(expected, jni.preconnect)
                    assertEquals(expected ?: visible.firstOrNull(), jni.selected)
                    assertEquals(jni.selected != last, jni.changeActive)
                    assertEquals(jni.selected?.value, shared.selected)
                    assertEquals(visible.map { it.value }, shared.sites.map { it.plugin.id })
                }
            }
            bridge.settingPutString(ImportedSettingsKeys.HIDDEN_SITE_IDS, all.joinToString(",") { it.value })
            assertTrue(bridge.browseNavigation(available).sites.isEmpty())
            assertTrue(bridge.listPlugins().isEmpty())
        }
    }

    @Test
    fun bundledPluginsMatchLiveSiteIdsKindsAndDigests() = runBlocking {
        val catalog = AndroidRavenV2Runtime.discoverAvailableSites(context)
        val ids = SiteId.ALL_LIVE.map { it.value }
        val files = context.assets.list("v2-plugins").orEmpty().filter { it.endsWith(".wasm", ignoreCase = true) }
        assertEquals(ids.map { "$it.wasm" }.sorted(), files.sorted())
        assertEquals(ids, catalog.keys.toList())
        assertTrue(SiteId.FROZEN.none { it.value in catalog })
        assertEquals(SiteId.VIDEO_SITES, catalog.values.filter { it.group == "VIDEO" }.map { SiteId(it.id) })
        assertEquals(SiteId.COMIC_SITES, catalog.values.filter { it.group == "COMIC" }.map { SiteId(it.id) })
        assertEquals(SiteId.SERIAL_COMIC_SITES, catalog.values.filter { it.group == "SERIAL_COMIC" }.map { SiteId(it.id) })
        assertEquals(SiteId.PHOTO_SITES, catalog.values.filter { it.group == "PHOTO" }.map { SiteId(it.id) })
        assertEquals(SiteId.AUDIO_SITES, catalog.values.filter { it.group == "AUDIO" }.map { SiteId(it.id) })
        assertEquals(SiteId.NOVEL_SITES, catalog.values.filter { it.group == "NOVEL" }.map { SiteId(it.id) })
        openIsolatedBridge("plugins").use { bridge ->
            verifyBundledPlugins(bridge, catalog, { context.assets.open("v2-plugins/$it") }) { row ->
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                    putString("ravenPlugin", row)
                })
            }
        }
    }

    @Test
    fun androidKeyStoreVaultInteropAndNineSiteSessionAadIsolation() {
        openIsolatedBridge("vault-nine-sites").use { bridge ->
            val health = bridge.healthCheck()
            assertEquals(21, health.dbUserVersion)
            assertTrue(health.sqliteVersion.isNotBlank())
            assertTrue(bridge.hasVaultPort())

            val nineSites = listOf(
                "ehentai", "exhentai", "hanime1", "jmcomic", "nhentai",
                "r34v", "iwara", "mangacopy", "copynovel",
            )
            nineSites.forEachIndexed { idx, siteId ->
                val payload = "session_${siteId}_token=$idx"
                val aad = "session:$siteId"
                val sealed = bridge.vaultSealUtf8(payload, aad)
                assertEquals(payload, bridge.vaultOpenUtf8(sealed, aad))

                val wrongAadResult = runCatching {
                    bridge.vaultOpenUtf8(sealed, "session:other-site")
                }
                assertTrue("Expected AAD rejection for $siteId", wrongAadResult.isFailure)
            }
        }
    }

    @Test
    fun readerProgressSurvivesReopen() = runBlocking {
        verifyReaderProgress(tempRoot)
    }

    @Test
    fun collectionsRemainConsistentAfterReopen() {
        verifyLibraryCollections { openIsolatedBridge("collections") }
    }

    @Test
    fun libraryRoundTripMatchesDesktop() = runBlocking {
        verifyLibraryRoundTrip { openIsolatedBridge("library-contract") }
    }

    @Test
    fun cutoverHoldsOffBothDefaultStoresUntilTheV21LeaseCloses() = runBlocking {
        verifyV20WriterGate(tempRoot)
    }

    @Test
    fun copiesCurrentV20LibraryAndPreferencesWithoutChangingTheSource() = runBlocking {
        verifyV20Copy(tempRoot, preferenceScope)
    }

    @Test
    fun upgradesDbAndIdempotentlyImportsLegacyDataStoreWithFts4() = runBlocking {
        val pbFile = File(tempRoot, "datastore/raven_settings.preferences_pb").apply { parentFile?.mkdirs() }
        val dataStore = PreferenceDataStoreFactory.create(scope = preferenceScope, produceFile = { pbFile })
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey(V1Keys.KEY_THEME_MODE)] = "LIGHT"
            prefs[booleanPreferencesKey(V1Keys.KEY_REDUCE_MOTION)] = true
            prefs[stringPreferencesKey(V1Keys.KEY_STORAGE_LOCATION)] = "SHARED"
            prefs[stringPreferencesKey(V1Keys.KEY_ACTIVE_SITE_ID)] = "jmcomic"
            prefs[booleanPreferencesKey(V1Keys.KEY_INCOGNITO_MODE)] = false
            prefs[stringSetPreferencesKey(V1Keys.KEY_INCOGNITO_SITE_IDS)] = setOf("exhentai")
            prefs[stringSetPreferencesKey(V1Keys.KEY_HIDDEN_SITE_IDS)] = setOf("hitomi")
            prefs[stringPreferencesKey("${LegacyDataStoreImporter.SITE_LANGUAGE_PREFIX}jmcomic")] = "zh-TW"
            prefs[stringPreferencesKey("${LegacyDataStoreImporter.SITE_EXPLORE_FILTER_PREFIX}hanime1")] = "{\"sort\":\"new\"}"
        }

        openIsolatedBridge("datastore-fts").use { bridge ->
            val first = LegacyDataStoreImporter.importIfNeeded(pbFile, dataStore, bridge.asLegacySettingsSink())
            assertFalse(first.skippedAlreadyMigrated)
            assertTrue(first.sourceFound)
            assertEquals(9, first.importedKeyCount)
            assertEquals(2, first.importedDynamicSiteKeys)
            assertTrue(bridge.isDatastoreV1Migrated())
            assertTrue(pbFile.isFile)
            assertEquals("LIGHT", bridge.settingGetString(ImportedSettingsKeys.THEME_MODE))
            assertEquals(true, bridge.settingGetBool(ImportedSettingsKeys.REDUCE_MOTION))
            assertEquals("SHARED", bridge.settingGetString(ImportedSettingsKeys.STORAGE_ROOT_MODE))
            assertEquals("jmcomic", bridge.settingGetString(V1Keys.KEY_ACTIVE_SITE_ID))
            assertEquals(null, bridge.settingGetString(ImportedSettingsKeys.DEFAULT_SITE_ID))
            assertTrue(bridge.isIncognito("exhentai"))

            val second = LegacyDataStoreImporter.importIfNeeded(pbFile, dataStore, bridge.asLegacySettingsSink())
            assertTrue(second.skippedAlreadyMigrated)
            assertEquals(0, second.importedKeyCount)

            bridge.upsertFavorite(
                FavoriteRecordModel(
                    siteId = "jmcomic",
                    kind = "COMIC",
                    targetId = "123456",
                    title = "渡鸦升级回归测试画册",
                    url = "https://18comic.ink/album/123456",
                    addedAt = 1_700_000_000_000L,
                ),
            )
            val hits = bridge.searchLibrary("渡鸦升级", 10)
            assertTrue("Expected FTS4 hit for CJK favorite", hits.any { it.targetId == "123456" })
        }
        openIsolatedBridge("datastore-fts").use { reopened ->
            assertTrue(reopened.isIncognito("exhentai"))
            assertFalse(reopened.isIncognito("jmcomic"))
            assertEquals(setOf("hitomi"), reopened.privacySettings().hiddenSiteIds)
            assertEquals(listOf("123456"), reopened.listFavorites().map { it.targetId })
            assertTrue(LegacyDataStoreImporter.importIfNeeded(pbFile, dataStore, reopened.asLegacySettingsSink()).skippedAlreadyMigrated)
        }
    }

    @Test
    fun verifiesPinV2Rvnbk02DualRootStorageMigrationAndLoopbackProxy() = runBlocking {
        openIsolatedBridge("pin-backup-migration-proxy").use { bridge ->
            val mainPinRecord = bridge.hashPinV2("246810")
            val decoyPinRecord = bridge.hashPinV2("135790")
            assertTrue(bridge.verifyPin("246810", mainPinRecord))
            assertTrue(bridge.verifyPin("135790", decoyPinRecord))
            assertFalse(bridge.verifyPin("135790", mainPinRecord))
            assertFalse(bridge.verifyPin("000000", mainPinRecord))

            val payloadJson = "{\"schema\":2,\"note\":\"raven-upgrade-check\"}"
            val encrypted = bridge.encryptBackupV2(payloadJson, "StrongPass#42")
            assertTrue(encrypted.size > 7)
            assertEquals("RVNBK02", String(encrypted, 0, 7, Charsets.US_ASCII))
            assertEquals(payloadJson, bridge.decryptBackupAny(encrypted, "StrongPass#42"))

            val privateRoot = File(tempRoot, "private-root")
            val sharedRoot = File(tempRoot, "shared-root")
            val galleryDir = File(privateRoot, "gallery-downloads/jmcomic/999").apply { mkdirs() }
            val pageBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            File(galleryDir, "0001.jpg").writeBytes(pageBytes)
            File(galleryDir, "complete").writeText("ok")

            val migration = bridge.migrateStoragePrivateToShared(privateRoot.absolutePath, sharedRoot.absolutePath)
            assertTrue(migration.verifiedSha256)
            assertTrue(migration.copiedFiles >= 1L)
            assertTrue(File(sharedRoot, ".nomedia").isFile)
            assertArrayEquals(pageBytes, File(galleryDir, "0001.jpg").readBytes())

            val status = bridge.startMediaProxy()
            assertTrue(status.running)
            assertTrue(status.port in 1..65535)
            val streamUrl = bridge.registerProxyStream(
                ProxyStreamRequest(
                    streamId = "upgrade-smoke",
                    targetUrl = "https://example.invalid/video.mp4",
                    allowUpstream = false,
                ),
            )
            assertNotNull(streamUrl)
            assertTrue(ProxyLoopbackDataSourceFactory.isLoopbackProxyUrl(streamUrl))
            bridge.unregisterProxyStream("upgrade-smoke")
            bridge.stopMediaProxy()
        }
    }
}
