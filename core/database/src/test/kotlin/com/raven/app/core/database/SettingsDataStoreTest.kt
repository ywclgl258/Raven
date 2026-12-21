package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.cash.turbine.test
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.datastore.decodeSectionOpenCounts
import com.raven.app.core.database.datastore.decodeSiteOpenCounts
import com.raven.app.core.database.datastore.encodeSectionOpenCounts
import com.raven.app.core.database.datastore.encodeSiteOpenCounts
import com.raven.app.core.database.datastore.nativeIncrementOpenCount
import com.raven.app.core.database.datastore.nativeOpenCounts
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDataStoreTest {

    @Test
    fun openCountMapsPreserveInsertionOrderTrimCaseAndOverflowAcrossEngines() {
        val site = SiteId.of("site")
        val sites = """{" Z ":2," Site ":7,"site":2147483647,"empty":-1," ":8}"""
        val sections = """{" Site ":{"热门":6," X ":1," x ":3," ":4},"empty":{"x":0}}"""
        val originalSites = decodeSiteOpenCounts(sites)
        val originalSections = decodeSectionOpenCounts(sections)
        val native = nativeOpenCounts(sites, sections)
        assertEquals(originalSites.takeIf { RustParsers.available }, native?.sites)
        assertEquals(originalSections.takeIf { RustParsers.available }, native?.sections)
        val expectedSite = encodeSiteOpenCounts(originalSites + (site to 1))
        val changed = originalSections.getValue(site) + ("X" to 2)
        val expectedSection = encodeSectionOpenCounts(originalSections + (site to changed))
        assertEquals(expectedSite.takeIf { RustParsers.available }, nativeIncrementOpenCount(sites, site))
        assertEquals(expectedSection.takeIf { RustParsers.available }, nativeIncrementOpenCount(sections, site, "X"))
        assertEquals("""{"site":{"first":1}}""".takeIf { RustParsers.available }, nativeIncrementOpenCount(null, site, "first"))
    }

    @Test
    fun `incognito fails closed on unknown settings and rereads after an interrupted edit`() = runTest {
        val inner = InMemoryPreferencesDataStore()
        var readFailure: Exception? = IOException("preferences unavailable")
        var cancelAfterCommit = false
        val interruptedStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                readFailure?.let { throw it }
                emitAll(inner.data)
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                val committed = inner.updateData(transform)
                if (cancelAfterCommit) throw CancellationException("cancelled after commit")
                return committed
            }
        }
        val settings = SettingsDataStore(interruptedStore)
        assertTrue(settings.privacy.isIncognitoForSiteAsync(SiteId.NHENTAI.value))
        readFailure = CancellationException("cancelled initial read")
        assertTrue(runCatching { settings.privacy.isIncognitoForSiteAsync() }.exceptionOrNull() is CancellationException)
        readFailure = null
        settings.privacy.setIncognitoMode(true)
        cancelAfterCommit = true
        assertTrue(runCatching { settings.privacy.setIncognitoMode(false) }.exceptionOrNull() is CancellationException)
        assertTrue(settings.privacy.isIncognitoForSite())
        assertFalse(settings.privacy.isIncognitoForSiteAsync())
        assertFalse(settings.privacy.isIncognitoForSite())
    }

    @Test
    fun `exposes exact defaults and reacts to every setting setter`() = runTest {
        val settingsStore = SettingsDataStore(InMemoryPreferencesDataStore())

        settingsStore.settings.test {
            val initial = awaitItem()
            assertEquals(AppSettings(), initial)
            assertEquals(SiteId.HANIME1, initial.activeSiteId)
            assertNull(initial.startupDefaultSiteId)
            assertTrue(initial.translateTags)
            assertFalse(initial.autoFullscreen)
            assertEquals("auto", initial.preferredQuality)
            assertEquals(1.0f, initial.defaultPlaybackSpeed, 0.001f)
            assertFalse(initial.streamCacheEnabled)
            assertTrue(initial.seekCacheEnabled)
            assertFalse(initial.downloadUnmeteredOnly)
            assertEquals(StorageLocation.PRIVATE, initial.storageLocation)
            assertNull(initial.pendingStorageLocation)
            assertEquals(ThemeMode.DARK, initial.themeMode)
            assertFalse(initial.dynamicColorEnabled)
            assertFalse(initial.reduceTransparency)
            assertTrue(initial.uiSoundEffectsEnabled)
            assertFalse(initial.reduceMotion)
            assertTrue(initial.hapticFeedbackEnabled)
            assertFalse(initial.railExtended)
            assertTrue(initial.autoUpdateCheck)
            assertFalse(initial.siteSwitchTutorialSeen)
            assertTrue(initial.tagDictAutoSync)
            assertEquals("", initial.tagDictEtag)
            assertEquals("", initial.tagDictReleaseTag)
            assertEquals(0L, initial.tagDictUpdatedAt)
            assertTrue(initial.blockTagsGlobally)

            settingsStore.sites.setActiveSiteId(SiteId.EHENTAI)
            assertEquals(SiteId.EHENTAI, awaitItem().activeSiteId)

            settingsStore.sites.setStartupDefaultSiteId(SiteId.MANGACOPY)
            assertEquals(SiteId.MANGACOPY, awaitItem().startupDefaultSiteId)

            settingsStore.sites.setStartupDefaultSiteId(null)
            assertNull(awaitItem().startupDefaultSiteId)

            val pinnedAfterAdd = settingsStore.sites.togglePinnedSite(SiteId.NHENTAI)
            assertEquals(listOf(SiteId.NHENTAI), pinnedAfterAdd)
            assertEquals(listOf(SiteId.NHENTAI), awaitItem().pinnedSiteIds)

            settingsStore.sites.setPinnedSiteIds(listOf(SiteId.IWARA, SiteId.NHENTAI, SiteId.IWARA))
            assertEquals(listOf(SiteId.IWARA, SiteId.NHENTAI), awaitItem().pinnedSiteIds)

            // Dynamic site sorting defaults to true and toggles persist.
            assertTrue(initial.dynamicSiteSorting)
            settingsStore.sites.setDynamicSiteSorting(false)
            assertFalse(awaitItem().dynamicSiteSorting)
            settingsStore.sites.setDynamicSiteSorting(true)
            assertTrue(awaitItem().dynamicSiteSorting)

            settingsStore.sites.setCrossSearchSiteIds(listOf(SiteId.R34V, SiteId.IWARA, SiteId.R34V))
            assertEquals(listOf(SiteId.R34V, SiteId.IWARA), awaitItem().crossSearchSiteIds)

            settingsStore.sites.setSiteLanguage(SiteId.NHENTAI, ComicLanguage.CHINESE_AND_JAPANESE)
            val afterLang = awaitItem()
            assertEquals(ComicLanguage.CHINESE_AND_JAPANESE, afterLang.languageFor(SiteId.NHENTAI))
            assertEquals(ComicLanguage.ALL, afterLang.languageFor(SiteId.HITOMI))

            val filter = ExploreFilterState(
                section = "popular",
                category = "doujinshi",
                sort = FeedSort.POPULAR,
                language = ComicLanguage.CHINESE,
                advancedFilters = AdvancedSearchFilters(includeTags = listOf("full_color"), minPages = 10),
            )
            settingsStore.sites.setSiteExploreFilter(SiteId.EHENTAI, filter)
            assertEquals(filter, awaitItem().exploreFilterFor(SiteId.EHENTAI))

            settingsStore.playback.setDefaultPlaybackSpeed(5.0f) // clamped to 3.0f
            assertEquals(3.0f, awaitItem().defaultPlaybackSpeed, 0.001f)

            settingsStore.sites.setTranslateTags(false)
            assertFalse(awaitItem().translateTags)

            settingsStore.playback.setAutoFullscreen(true)
            assertTrue(awaitItem().autoFullscreen)

            settingsStore.playback.setPreferredQuality("1080p")
            assertEquals("1080p", awaitItem().preferredQuality)

            settingsStore.playback.setStreamCacheEnabled(true)
            assertTrue(awaitItem().streamCacheEnabled)

            settingsStore.playback.setSeekCacheEnabled(false)
            assertFalse(awaitItem().seekCacheEnabled)

            settingsStore.downloads.setDownloadUnmeteredOnly(true)
            assertTrue(awaitItem().downloadUnmeteredOnly)

            settingsStore.downloads.setDownloadSort("TITLE")
            assertEquals("TITLE", awaitItem().downloadView.sort)

            settingsStore.downloads.setDownloadGroupMode("TAG")
            assertEquals("TAG", awaitItem().downloadView.groupMode)

            settingsStore.downloads.setDownloadTagMatchAll(true)
            assertTrue(awaitItem().downloadView.tagMatchAll)

            settingsStore.appearance.setReduceTransparency(true)
            assertTrue(awaitItem().reduceTransparency)

            settingsStore.appearance.setUiSoundEffectsEnabled(false)
            assertFalse(awaitItem().uiSoundEffectsEnabled)

            settingsStore.appearance.setReduceMotion(true)
            assertTrue(awaitItem().reduceMotion)

            settingsStore.appearance.setHapticFeedbackEnabled(false)
            assertFalse(awaitItem().hapticFeedbackEnabled)

            settingsStore.appearance.setRailExtended(true)
            assertTrue(awaitItem().railExtended)

            settingsStore.sync.setAutoUpdateCheck(false)
            assertFalse(awaitItem().autoUpdateCheck)

            settingsStore.sync.setTagDictAutoSync(false)
            assertFalse(awaitItem().tagDictAutoSync)

            settingsStore.sync.setTagDictSyncState(etag = "\"v2\"", releaseTag = "2026.11", updatedAt = 999_000L)
            val synced = awaitItem()
            assertEquals("\"v2\"", synced.tagDictEtag)
            assertEquals("2026.11", synced.tagDictReleaseTag)
            assertEquals(999_000L, synced.tagDictUpdatedAt)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deferred storage migration, one-shot tutorial consumption, and portable backup export work cleanly`() = runTest {
        val settingsStore = SettingsDataStore(InMemoryPreferencesDataStore())

        // One-shot tutorial flag
        assertTrue(settingsStore.tutorials.consumeSiteSwitchTutorial())
        assertFalse(settingsStore.tutorials.consumeSiteSwitchTutorial())
        assertTrue(settingsStore.currentSettings().siteSwitchTutorialSeen)

        // Pending storage migration applied cleanly on cold start
        settingsStore.downloads.setPendingStorageLocation(StorageLocation.SHARED)
        assertEquals(StorageLocation.PRIVATE, settingsStore.currentSettings().storageLocation)
        assertEquals(StorageLocation.SHARED, settingsStore.currentSettings().pendingStorageLocation)
        assertEquals(StorageLocation.SHARED, settingsStore.downloads.applyPendingStorageLocation())
        assertEquals(StorageLocation.SHARED, settingsStore.currentSettings().storageLocation)
        assertNull(settingsStore.currentSettings().pendingStorageLocation)
        assertNull(settingsStore.downloads.applyPendingStorageLocation())

        // Export excludes device-local storage, sync metadata & tutorial keys, includes portable tag/block flags
        settingsStore.playback.setPreferredQuality("720p")
        settingsStore.sites.setStartupDefaultSiteId(SiteId.MANGACOPY)
        settingsStore.appearance.setUiSoundEffectsEnabled(false)
        settingsStore.sync.setTagDictAutoSync(false)
        settingsStore.applyBackupSettings(mapOf(SettingsDataStore.KEY_BLOCK_TAGS_GLOBALLY to "false"), emptyMap())
        settingsStore.downloads.setDownloadSort("TITLE")
        settingsStore.downloads.setDownloadGroupMode("CUSTOM")
        settingsStore.sync.setTagDictSyncState(etag = "etag-1", releaseTag = "r1", updatedAt = 1234L)
        val exported = settingsStore.exportPortableSettings()
        assertEquals("720p", exported[SettingsDataStore.KEY_PREFERRED_QUALITY])
        assertEquals("mangacopy", exported[SettingsDataStore.KEY_STARTUP_DEFAULT_SITE_ID])
        assertEquals("false", exported[SettingsDataStore.KEY_UI_SOUND_EFFECTS_ENABLED])
        assertEquals("false", exported[SettingsDataStore.KEY_TAG_DICT_AUTO_SYNC])
        assertEquals("false", exported[SettingsDataStore.KEY_BLOCK_TAGS_GLOBALLY])
        assertTrue(exported[SettingsDataStore.KEY_DOWNLOAD_VIEW]?.contains("\"sort\":\"TITLE\"") == true)
        assertTrue(exported[SettingsDataStore.KEY_DOWNLOAD_VIEW]?.contains("\"groupMode\":\"CUSTOM\"") == true)
        assertFalse(SettingsDataStore.KEY_TAG_DICT_ETAG in exported)
        assertFalse(SettingsDataStore.KEY_TAG_DICT_RELEASE_TAG in exported)
        assertFalse(SettingsDataStore.KEY_TAG_DICT_UPDATED_AT in exported)
        assertFalse(SettingsDataStore.KEY_STORAGE_LOCATION in exported)
        assertFalse(SettingsDataStore.KEY_PENDING_STORAGE_LOCATION in exported)
        assertFalse(SettingsDataStore.KEY_SITE_SWITCH_TUTORIAL_SEEN in exported)

        // Apply ignores non-portable keys and applies portable keys + site languages
        settingsStore.applyBackupSettings(
            settingsMap = mapOf(
                SettingsDataStore.KEY_PREFERRED_QUALITY to "4k",
                SettingsDataStore.KEY_STARTUP_DEFAULT_SITE_ID to "",
                SettingsDataStore.KEY_UI_SOUND_EFFECTS_ENABLED to "true",
                SettingsDataStore.KEY_DOWNLOAD_VIEW to
                    "{\"sort\":\"SIZE\",\"groupMode\":\"TAG\",\"tagMatchAll\":true}",
                SettingsDataStore.KEY_STORAGE_LOCATION to "PRIVATE",
                SettingsDataStore.KEY_SITE_SWITCH_TUTORIAL_SEEN to "false",
            ),
            siteLanguages = mapOf(SiteId.WNACG to ComicLanguage.CHINESE),
        )
        val afterRestore = settingsStore.currentSettings()
        assertEquals("4k", afterRestore.preferredQuality)
        assertNull(afterRestore.startupDefaultSiteId)
        assertTrue(afterRestore.uiSoundEffectsEnabled)
        assertEquals("SIZE", afterRestore.downloadView.sort)
        assertEquals("TAG", afterRestore.downloadView.groupMode)
        assertTrue(afterRestore.downloadView.tagMatchAll)
        assertEquals(StorageLocation.SHARED, afterRestore.storageLocation)
        assertTrue(afterRestore.siteSwitchTutorialSeen)
        assertEquals(ComicLanguage.CHINESE, afterRestore.languageFor(SiteId.WNACG))
    }

    @Test
    fun `propagates transient DataStore IOException instead of substituting default settings`() = runTest {
        val failingStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("simulated transient read failure") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw IOException("read-only")
        }
        val settingsStore = SettingsDataStore(failingStore)

        val error = runCatching { settingsStore.readPersistedSettings() }.exceptionOrNull()

        assertTrue(error is IOException)
        assertEquals("simulated transient read failure", error?.message)
        assertTrue(runCatching { settingsStore.exportPortableSettings() }.exceptionOrNull() is IOException)
    }

    @Test
    fun `missing app lock preference differs from a persisted false and is device local`() = runTest {
        val backingStore = InMemoryPreferencesDataStore(preferencesOf(SettingsDataStore.Keys.APP_LOCK_ENABLED to false))
        val settingsStore = SettingsDataStore(backingStore)
        assertTrue(settingsStore.currentSettings().appLockExplicitlyDisabled)
        assertFalse(SettingsDataStore.KEY_APP_LOCK_ENABLED in settingsStore.exportPortableSettings())

        backingStore.updateData { emptyPreferences() }
        settingsStore.applyBackupSettings(mapOf(SettingsDataStore.KEY_APP_LOCK_ENABLED to "false"), emptyMap())
        assertFalse(settingsStore.currentSettings().appLockExplicitlyDisabled)
    }

    @Test
    fun `long-lived settings subscribers retry transient IOException without completing`() = runTest {
        var reads = 0
        val recoveringStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                reads += 1
                if (reads == 1) throw IOException("temporary provider failure")
                emit(emptyPreferences())
            }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw IOException("read-only")
        }
        val settingsStore = SettingsDataStore(recoveringStore)

        assertEquals(AppSettings(), settingsStore.settings.first())
        assertEquals(2, reads)
        assertEquals(AppSettings(), settingsStore.currentSettings())
        assertEquals(3, reads)
    }

    @Test
    fun `records local site and section open counts, respects incognito mode, and sorts by frequency`() = runTest {
        val settingsStore = SettingsDataStore(InMemoryPreferencesDataStore())

        settingsStore.sites.selectActiveSiteAndRecordOpen(SiteId.MANGACOPY)
        settingsStore.sites.selectActiveSiteAndRecordOpen(SiteId.NHENTAI)
        settingsStore.sites.selectActiveSiteAndRecordOpen(SiteId.NHENTAI)
        settingsStore.sites.recordSiteOpen(SiteId.MANWA2)
        settingsStore.sites.recordSiteOpen(SiteId.MANWA2)
        settingsStore.sites.recordSiteOpen(SiteId.MANWA2)

        settingsStore.sites.setSiteExploreFilterAndRecordSection(
            siteId = SiteId.MANGACOPY,
            filter = ExploreFilterState(section = "popular"),
            recordedSectionId = "popular",
        )
        settingsStore.sites.recordSectionOpen(SiteId.MANGACOPY, "popular")
        settingsStore.sites.recordSectionOpen(SiteId.MANGACOPY, "finish")
        // Virtual chapters section must not be counted
        settingsStore.sites.recordSectionOpen(SiteId.MANGACOPY, "chapters")

        // Incognito mode still updates activeSiteId / filter, but skips visit counter increments
        settingsStore.privacy.setIncognitoMode(true)
        settingsStore.sites.selectActiveSiteAndRecordOpen(SiteId.R34V)
        settingsStore.sites.recordSectionOpen(SiteId.MANGACOPY, "finish")

        val snap = settingsStore.currentSettings()
        assertEquals(SiteId.R34V, snap.activeSiteId)
        assertEquals(1, snap.siteOpenCount(SiteId.MANGACOPY))
        assertEquals(2, snap.siteOpenCount(SiteId.NHENTAI))
        assertEquals(3, snap.siteOpenCount(SiteId.MANWA2))
        assertEquals(0, snap.siteOpenCount(SiteId.R34V))
        assertEquals(2, snap.sectionOpenCount(SiteId.MANGACOPY, "popular"))
        assertEquals(1, snap.sectionOpenCount(SiteId.MANGACOPY, "finish"))
        assertEquals(0, snap.sectionOpenCount(SiteId.MANGACOPY, "chapters"))

        val orderedSites = snap.sortSitesByUsage(
            listOf(SiteId.HANIME1, SiteId.R34V, SiteId.MANGACOPY, SiteId.NHENTAI, SiteId.MANWA2),
        ) { it }
        assertEquals(
            listOf(SiteId.MANWA2, SiteId.NHENTAI, SiteId.MANGACOPY, SiteId.HANIME1, SiteId.R34V),
            orderedSites,
        )

        val orderedSections = snap.sortSectionsByUsage(
            SiteId.MANGACOPY,
            listOf("latest", "finish", "popular"),
        ) { it }
        assertEquals(listOf("popular", "finish", "latest"), orderedSections)

        val descriptors = listOf(
            com.raven.app.core.model.SiteDescriptor(
                id = SiteId.HANIME1,
                displayName = "Hanime",
                primaryKind = com.raven.app.core.model.MediaKind.VIDEO,
                defaultHost = "hanime1.me",
            ),
            com.raven.app.core.model.SiteDescriptor(
                id = SiteId.NHENTAI,
                displayName = "nhentai",
                primaryKind = com.raven.app.core.model.MediaKind.COMIC,
                defaultHost = "nhentai.net",
            ),
            com.raven.app.core.model.SiteDescriptor(
                id = SiteId.MANWA2,
                displayName = "Manwa2",
                primaryKind = com.raven.app.core.model.MediaKind.SERIAL_COMIC,
                defaultHost = "manwauu.cc",
            ),
            com.raven.app.core.model.SiteDescriptor(
                id = SiteId.MANGACOPY,
                displayName = "Copy",
                primaryKind = com.raven.app.core.model.MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.com",
            ),
        )
        // SERIAL_COMIC sum = 3 + 1 = 4, COMIC sum = 2, VIDEO = 0, PHOTO = 0；AUDIO 无站点，按默认序垫底
        assertEquals(
            listOf(
                com.raven.app.core.model.MediaKind.SERIAL_COMIC,
                com.raven.app.core.model.MediaKind.COMIC,
                com.raven.app.core.model.MediaKind.VIDEO,
                com.raven.app.core.model.MediaKind.PHOTO,
                com.raven.app.core.model.MediaKind.AUDIO,
                com.raven.app.core.model.MediaKind.NOVEL,
            ),
            snap.sortMediaKindsByUsage(descriptors),
        )
    }

    @Test
    fun `appearance preferences persist independently and survive portable backup`() = runTest {
        val store = SettingsDataStore(InMemoryPreferencesDataStore())
        store.appearance.setThemeMode(ThemeMode.LIGHT)
        store.appearance.setDynamicColorEnabled(true)
        store.appearance.setThemeMode(ThemeMode.SYSTEM)

        val restored = SettingsDataStore(InMemoryPreferencesDataStore())
        restored.applyBackupSettings(store.exportPortableSettings(), emptyMap())
        restored.applyBackupSettings(
            mapOf(
                SettingsDataStore.KEY_THEME_MODE to "UNKNOWN",
                SettingsDataStore.KEY_DYNAMIC_COLOR_ENABLED to "invalid",
            ),
            emptyMap(),
        )
        val settings = restored.readPersistedSettings()
        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertTrue(settings.dynamicColorEnabled)
    }

    @Test
    fun `reduceMotion, hapticFeedbackEnabled, and railExtended survive portable backup export and restore`() = runTest {
        val store = SettingsDataStore(InMemoryPreferencesDataStore())
        assertFalse(store.currentSettings().reduceMotion)
        assertTrue(store.currentSettings().hapticFeedbackEnabled)
        assertFalse(store.currentSettings().railExtended)

        store.appearance.setReduceMotion(true)
        store.appearance.setHapticFeedbackEnabled(false)
        store.appearance.setRailExtended(true)

        val exported = store.exportPortableSettings()
        assertEquals("true", exported[SettingsDataStore.KEY_REDUCE_MOTION])
        assertEquals("false", exported[SettingsDataStore.KEY_HAPTIC_FEEDBACK])
        assertEquals("true", exported[SettingsDataStore.KEY_RAIL_EXTENDED])

        val restored = SettingsDataStore(InMemoryPreferencesDataStore())
        restored.applyBackupSettings(exported, emptyMap())
        restored.applyBackupSettings(
            mapOf(
                SettingsDataStore.KEY_REDUCE_MOTION to "not-a-bool",
                SettingsDataStore.KEY_HAPTIC_FEEDBACK to "invalid",
                SettingsDataStore.KEY_RAIL_EXTENDED to "invalid",
            ),
            emptyMap(),
        )
        val settings = restored.readPersistedSettings()
        assertTrue(settings.reduceMotion)
        assertFalse(settings.hapticFeedbackEnabled)
        assertTrue(settings.railExtended)
    }

    @Test
    fun `applyBackupSettings preserves and reexports validated legacy keys`() = runTest {
        val settingsStore = SettingsDataStore(InMemoryPreferencesDataStore())
        settingsStore.applyBackupSettings(
            settingsMap = mapOf(
                "legacy_subscription_order_r34v" to "INTERLEAVED",
                "auto_download" to "true",
            ),
            siteLanguages = emptyMap(),
        )
        val exported = settingsStore.exportPortableSettings()
        assertEquals("INTERLEAVED", exported["legacy_subscription_order_r34v"])
        assertEquals("true", exported["auto_download"])

        // Invalid entries are dropped, not persisted.
        settingsStore.applyBackupSettings(
            settingsMap = mapOf(
                "legacy_subscription_order_r34v" to "NOT_A_MODE",
                "auto_download" to "not-a-bool",
                "legacy_subscription_order_bad site" to "TITLE",
            ),
            siteLanguages = emptyMap(),
        )
        val exported2 = settingsStore.exportPortableSettings()
        assertNull(exported2["legacy_subscription_order_r34v"])
        assertNull(exported2["auto_download"])
    }

    @Test
    fun `reads literal legacy keys and rewrites site lists as JSON under the same names`() = runTest {
        val pinnedKey = stringPreferencesKey("pinned_site_ids")
        val crossSearchKey = stringPreferencesKey("cross_search_site_ids")
        val backing = InMemoryPreferencesDataStore(
            preferencesOf(
                pinnedKey to " NHENTAI, iwara, nhentai, ,",
                crossSearchKey to """["Iwara","NHENTAI","iwara"," "]""",
                stringPreferencesKey("site_language_nhentai") to "CHINESE",
                stringPreferencesKey("site_explore_filter_iwara") to """{"section":"popular","sort":"POPULAR"}""",
                stringSetPreferencesKey("incognito_site_ids") to setOf(" NHENTAI "),
            ),
        )
        val settings = SettingsDataStore(backing)

        val persisted = settings.readPersistedSettings()
        assertEquals(listOf(SiteId.NHENTAI, SiteId.IWARA), persisted.pinnedSiteIds)
        assertEquals(listOf(SiteId.IWARA, SiteId.NHENTAI), persisted.crossSearchSiteIds)
        assertEquals(ComicLanguage.CHINESE, persisted.languageFor(SiteId.NHENTAI))
        assertEquals(ExploreFilterState(section = "popular", sort = FeedSort.POPULAR), persisted.exploreFilterFor(SiteId.IWARA))
        assertTrue(settings.privacy.isIncognitoForSite(SiteId.NHENTAI))

        settings.sites.setPinnedSiteIds(persisted.pinnedSiteIds)
        settings.sites.setCrossSearchSiteIds(persisted.crossSearchSiteIds)
        val rewritten = backing.data.first()
        assertEquals("""["nhentai","iwara"]""", rewritten[pinnedKey])
        assertEquals("""["iwara","nhentai"]""", rewritten[crossSearchKey])
    }

    @Test
    fun `restore commits all fields with its ID and skips the duplicate snapshot`() = runTest {
        val restoreKey = stringPreferencesKey("applied_backup_restore_id")
        val initial = preferencesOf(stringSetPreferencesKey("hidden_site_ids") to setOf("iwara"))
        val backing = InMemoryPreferencesDataStore(initial)
        var failCommit = true
        var editCount = 0
        val store = object : DataStore<Preferences> by backing {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                backing.updateData { current ->
                    editCount++
                    val updated = transform(current)
                    if (failCommit) throw IOException("commit failed after transform")
                    updated
                }
        }
        val settings = SettingsDataStore(store)
        val site = SiteId.NHENTAI
        fun snapshot() = mapOf(
            "preferred_quality" to "1080p",
            "hidden_site_ids" to "nhentai",
            "incognito_site_ids" to "nhentai",
        ) to mapOf(site to ComicLanguage.CHINESE)

        val failure = runCatching { settings.commitBackupSettings("restore-1", ::snapshot) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(1, editCount)
        assertEquals(initial, backing.data.first())
        assertTrue(settings.privacy.isIncognitoForSite(site))
        assertFalse(settings.privacy.isIncognitoForSiteAsync(site.value))

        failCommit = false
        settings.commitBackupSettings("restore-1", ::snapshot)
        assertEquals(2, editCount)
        assertEquals("restore-1", backing.data.first()[restoreKey])
        assertTrue(settings.privacy.isIncognitoForSite(site))
        val restored = settings.readPersistedSettings()
        assertEquals("1080p", restored.preferredQuality)
        assertEquals(setOf(SiteId.IWARA, site), restored.hiddenSiteIds)
        assertEquals(ComicLanguage.CHINESE, restored.languageFor(site))

        settings.playback.setPreferredQuality("720p")
        settings.commitBackupSettings("restore-1") { error("duplicate restore evaluated its snapshot") }
        assertEquals("720p", settings.readPersistedSettings().preferredQuality)
        assertEquals("restore-1", backing.data.first()[restoreKey])
    }

    @Test
    fun `site selection waits for an in-flight incognito change and stays in the browsing session`() = runTest {
        val backing = InMemoryPreferencesDataStore()
        val commitStarted = CompletableDeferred<Unit>()
        val allowCommit = CompletableDeferred<Unit>()
        val store = object : DataStore<Preferences> by backing {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                backing.updateData { current ->
                    val updated = transform(current)
                    commitStarted.complete(Unit)
                    allowCommit.await()
                    updated
                }
        }
        val settings = SettingsDataStore(store)
        val site = SiteId.NHENTAI
        assertFalse(settings.privacy.isIncognitoForSiteAsync(site.value))

        val toggle = async { settings.privacy.setSiteIncognito(site, true) }
        commitStarted.await()
        val selection = async(start = CoroutineStart.UNDISPATCHED) { settings.sites.selectActiveSiteAndRecordOpen(site) }
        assertTrue(settings.privacy.isIncognitoForSite(site))
        assertFalse(selection.isCompleted)

        allowCommit.complete(Unit)
        toggle.await()
        selection.await()

        assertEquals(site, settings.currentSettings().activeSiteId)
        val persisted = settings.readPersistedSettings()
        assertEquals(SiteId.HANIME1, persisted.activeSiteId)
        assertEquals(0, persisted.siteOpenCount(site))
    }

    @Test
    fun `site switch is visible before its write commits and reverts if the write fails`() = runTest {
        val backing = InMemoryPreferencesDataStore()
        val commitStarted = CompletableDeferred<Unit>()
        val allowCommit = CompletableDeferred<Unit>()
        var failCommit = true
        val store = object : DataStore<Preferences> by backing {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                backing.updateData { current ->
                    val updated = transform(current)
                    commitStarted.complete(Unit)
                    allowCommit.await()
                    if (failCommit) throw IOException("disk full")
                    updated
                }
        }
        val settings = SettingsDataStore(store)
        assertFalse(settings.privacy.isIncognitoForSiteAsync(SiteId.NHENTAI.value))

        val failing = async { runCatching { settings.sites.selectActiveSiteAndRecordOpen(SiteId.NHENTAI) } }
        commitStarted.await()
        assertEquals(SiteId.NHENTAI, settings.currentSettings().activeSiteId)
        assertEquals(SiteId.HANIME1, settings.readPersistedSettings().activeSiteId)
        allowCommit.complete(Unit)
        assertTrue(failing.await().exceptionOrNull() is IOException)
        assertEquals(SiteId.HANIME1, settings.currentSettings().activeSiteId)

        failCommit = false
        settings.sites.selectActiveSiteAndRecordOpen(SiteId.NHENTAI)
        assertEquals(SiteId.NHENTAI, settings.currentSettings().activeSiteId)
        assertEquals(SiteId.NHENTAI, settings.readPersistedSettings().activeSiteId)

        // A later write from elsewhere (e.g. backup restore) always wins over a settled switch.
        settings.sites.setActiveSiteId(SiteId.R34V)
        assertEquals(SiteId.R34V, settings.currentSettings().activeSiteId)
    }
}
