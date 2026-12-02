package com.raven.app.core.database

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.dao.SeriesSkipRuleDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LibrarySearchRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoreDataWave1FixesTest {

    @Test
    fun `restored hidden media stays hidden while the observed index lags and unlock still works`() = runTest {
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val observed = MutableStateFlow(emptyList<PrivateLibraryIdentity>())
        var stored = emptyList<PrivateLibraryIdentity>()
        val staleDao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = observed
            override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> = stored
        }
        val access = PrivateLibraryAccess(
            settings = settings,
            dao = staleDao,
            scope = backgroundScope,
            restoreSyncTimeoutMs = 50L,
        )
        access.unlock()
        assertTrue(access.session.value.unlocked)

        access.duringRestore {
            stored = listOf(PrivateLibraryIdentity(siteId = "nhentai", targetId = "g1"))
        }
        assertFalse(access.session.value.restoring)
        assertFalse(access.session.value.unlocked)
        assertFalse(access.current().allowsMedia(SiteId.NHENTAI, "g1"))
        assertFalse(access.observe().first().allowsMedia(SiteId.NHENTAI, "g1"))
        access.unlock()
        assertTrue(access.current().allowsMedia(SiteId.NHENTAI, "g1"))
        assertFalse(access.current(includeUnlocked = false).allowsMedia(SiteId.NHENTAI, "g1"))
        access.lock()
        observed.value = stored
        runCurrent()
        stored = emptyList()
        observed.value = stored
        runCurrent()
        assertTrue(access.current().allowsMedia(SiteId.NHENTAI, "g1"))
    }

    @Test
    fun `failed restored privacy read stays closed until an authoritative snapshot is available`() = runTest {
        var readable = false
        val hidden = listOf(PrivateLibraryIdentity("nhentai", "g1"))
        val dao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = MutableStateFlow(emptyList())
            override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> =
                if (readable) hidden else throw IOException("test read unavailable")
        }
        val access = PrivateLibraryAccess(SettingsDataStore(InMemoryPreferencesDataStore()), dao, backgroundScope, 50L)
        access.duringRestore {}
        access.unlock()
        assertTrue(access.session.value.restoring)
        assertFalse(access.session.value.unlocked)
        assertFalse(access.current().allowsMedia(SiteId.NHENTAI, "public"))
        readable = true
        advanceTimeBy(1_000)
        runCurrent()
        assertFalse(access.session.value.restoring)
        assertFalse(access.current().allowsMedia(SiteId.NHENTAI, "g1"))
        assertTrue(access.current().allowsMedia(SiteId.NHENTAI, "public"))
    }

    @Test
    fun `incognito mode and per-site incognito guard DataStore and all 4 repositories with bypass support`() = runTest {
        val rawDataStore = InMemoryPreferencesDataStore()
        val settings = SettingsDataStore(rawDataStore)
        val db = FakeRavenDb()

        val guard: suspend (SiteId?) -> Boolean = { siteId -> settings.isIncognitoForSiteAsync(siteId?.value) }
        val historyRepo = HistoryRepository(db.watchProgress, db.readingProgress, db.transactionRunner, isIncognito = guard)
        val searchRepo = SearchHistoryRepository(db.searchHistory, db.transactionRunner, isIncognito = guard)
        val browseRepo = BrowsePositionRepository(db.browsePositions, db.transactionRunner, isIncognito = guard)
        val tagCacheRepo = MediaTagCacheRepository(db.mediaTagCache, db.transactionRunner, isIncognito = guard)

        // 1. Per-site incognito on EHENTAI only
        settings.setSiteIncognito(SiteId.EHENTAI, true)
        assertTrue(settings.currentSettings().isIncognitoForSite(SiteId.EHENTAI))
        assertFalse(settings.currentSettings().isIncognitoForSite(SiteId.IWARA))

        // Active site & explore filter for EHENTAI stay in memory only, never touching persisted DataStore
        settings.selectActiveSiteAndRecordOpen(SiteId.EHENTAI)
        val ehFilter = ExploreFilterState(section = "popular", sort = FeedSort.POPULAR)
        settings.setSiteExploreFilterAndRecordSection(SiteId.EHENTAI, ehFilter, "popular")

        assertEquals(SiteId.EHENTAI, settings.currentSettings().activeSiteId)
        assertEquals(ehFilter, settings.currentSettings().exploreFilterFor(SiteId.EHENTAI))
        assertEquals(SiteId.HANIME1, settings.readPersistedSettings().activeSiteId)
        assertTrue(settings.readPersistedSettings().exploreFilterFor(SiteId.EHENTAI).isEmpty)
        assertEquals(0, settings.readPersistedSettings().siteOpenCount(SiteId.EHENTAI))

        // Writes to EHENTAI are blocked; writes to IWARA succeed
        historyRepo.saveWatchProgress(
            WatchProgress(SiteId.EHENTAI, "e1", "https://e-hentai.org/g/1", "Hidden", positionMs = 5_000, durationMs = 60_000, updatedAt = 100),
        )
        historyRepo.saveWatchProgress(
            WatchProgress(SiteId.IWARA, "i1", "https://www.iwara.tv/v/1", "Public", positionMs = 5_000, durationMs = 60_000, updatedAt = 100),
        )
        assertEquals(listOf("i1"), db.watchProgress.getAll().map { it.mediaId })

        historyRepo.saveReadingProgress(
            ReadingProgress(SiteId.EHENTAI, "e2", "https://e-hentai.org/g/2", "Hidden Comic", currentPage = 3, totalPages = 10, updatedAt = 100),
        )
        assertTrue(db.readingProgress.getAll().isEmpty())

        assertFalse(searchRepo.recordSearch(SiteId.EHENTAI, "secret query"))
        assertTrue(searchRepo.recordSearch(SiteId.IWARA, "public query"))
        assertEquals(listOf("public query"), db.searchHistory.getAll().map { it.query })

        browseRepo.save(BrowsePosition("eh-home", SiteId.EHENTAI, "e1", 2, updatedAt = 100))
        assertNull(browseRepo.get("eh-home"))

        tagCacheRepo.upsertTags(SiteId.EHENTAI, "e1", listOf(TagRef("elf", "精灵")))
        assertTrue(tagCacheRepo.getTags(SiteId.EHENTAI, "e1").isEmpty())

        tagCacheRepo.upsertBatch(
            mapOf(
                (SiteId.EHENTAI to "e2") to listOf(TagRef("elf", "精灵")),
                (SiteId.IWARA to "i1") to listOf(TagRef("maid", "女仆")),
            ),
        )
        assertTrue(tagCacheRepo.getTags(SiteId.EHENTAI, "e2").isEmpty())
        assertEquals(1, tagCacheRepo.getTags(SiteId.IWARA, "i1").size)

        // 2. Explicit bypassIncognito = true allows undo-delete restore paths even in global incognito
        settings.setIncognitoMode(true)
        historyRepo.saveWatchProgress(
            WatchProgress(SiteId.EHENTAI, "restored-v", "https://e-hentai.org/v/r", "Restored", positionMs = 1_000, durationMs = 60_000, updatedAt = 200),
            bypassIncognito = true,
        )
        assertTrue(db.watchProgress.getAll().any { it.mediaId == "restored-v" })
        assertTrue(searchRepo.recordSearch(SiteId.EHENTAI, "restored-q", bypassIncognito = true))
        browseRepo.save(BrowsePosition("restored-pos", SiteId.EHENTAI, "w1", 1, updatedAt = 200), bypassIncognito = true)
        assertNotNull(browseRepo.get("restored-pos"))
        tagCacheRepo.upsertTags(SiteId.EHENTAI, "restored-t", listOf(TagRef("elf", "精灵")), bypassIncognito = true)
        assertEquals(1, tagCacheRepo.getTags(SiteId.EHENTAI, "restored-t").size)
    }

    @Test
    fun `search history removeByQueryAndScope removes across all sites preventing resurrection`() = runTest {
        val db = FakeRavenDb()
        val repo = SearchHistoryRepository(db.searchHistory, db.transactionRunner)
        repo.recordSearch(SiteId.EHENTAI, "elf", SearchScope.ALL)
        repo.recordSearch(SiteId.NHENTAI, "elf", SearchScope.ALL)
        repo.recordSearch(SiteId.GLOBAL, "elf", SearchScope.ALL)
        repo.recordSearch(SiteId.EHENTAI, "elf", SearchScope.TAG)
        repo.recordSearch(SiteId.IWARA, "maid", SearchScope.ALL)

        repo.removeByQueryAndScope("elf", SearchScope.ALL)
        val remaining = db.searchHistory.getAll()
        assertEquals(2, remaining.size)
        assertTrue(remaining.none { it.query == "elf" && it.scope == SearchScope.ALL })
        assertTrue(remaining.any { it.query == "elf" && it.scope == SearchScope.TAG })
        assertTrue(remaining.any { it.query == "maid" && it.scope == SearchScope.ALL })

        repo.clearAll()
        assertTrue(db.searchHistory.getAll().isEmpty())
    }

    @Test
    fun `bookmark observeIsImageFavorite normalizes pageIndex 0 to 1`() = runTest {
        val db = FakeRavenDb()
        val repo = BookmarkRepository(db.pageBookmarks, db.timeBookmarks, db.imageFavorites, db.transactionRunner)
        repo.saveImageFavorite(
            ImageFavorite(
                id = "img-0",
                siteId = SiteId.NHENTAI,
                mediaId = "g1",
                mediaTitle = "Album",
                pageUrl = "https://nhentai.net/g/1/1/",
                imageUrl = "https://i.nhentai.net/1.jpg",
                pageIndex = 0,
            ),
        )
        assertTrue(repo.observeIsImageFavorite(SiteId.NHENTAI, "g1", 0).first())
        assertTrue(repo.observeIsImageFavorite(SiteId.NHENTAI, "g1", 1).first())
        assertFalse(repo.observeIsImageFavorite(SiteId.NHENTAI, "g1", 2).first())
    }

    @Test
    fun `backup restore transaction failure never pollutes SettingsDataStore hiddenSiteIds`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val failingRunner = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R {
                throw IOException("Simulated SQLite transaction abort")
            }
        }
        val backupRepo = BackupDataRepository(
            watchProgressDao = db.watchProgress,
            readingProgressDao = db.readingProgress,
            favoriteDao = db.favorites,
            shelfDao = db.shelves,
            shelfItemDao = db.shelfItems,
            smartShelfDao = db.smartShelves,
            pageBookmarkDao = db.pageBookmarks,
            timeBookmarkDao = db.timeBookmarks,
            imageFavoriteDao = db.imageFavorites,
            tagSubscriptionDao = db.tagSubscriptions,
            seriesFollowDao = db.seriesFollows,
            savedSearchDao = db.savedSearches,
            updateInboxDao = db.updateInbox,
            blockedTermDao = db.blockedTerms,
            searchHistoryDao = db.searchHistory,
            playbackPreferencesDao = db.playbackPreferences,
            readerPreferencesDao = db.readerPreferences,
            settingsDataStore = settings,
            transactionRunner = failingRunner,
        )

        val incoming = RavenBackupPayload(
            exportedAt = 10_000L,
            settings = mapOf(
                SettingsDataStore.KEY_HIDDEN_SITE_IDS to "[\"nhentai\"]",
                SettingsDataStore.KEY_OFFLINE_CLEANUP_DAYS to "14",
                SettingsDataStore.KEY_SERIES_AUTO_CACHE_COUNT to "4",
            ),
        )

        val failure = runCatching { backupRepo.applyBackup(incoming) }
        assertTrue(failure.isFailure)
        // P0-12: SettingsDataStore must remain completely untouched after Room rollback
        assertTrue(settings.readPersistedSettings().hiddenSiteIds.isEmpty())
        assertEquals(OfflineAutoCleanupPolicy.OFF, settings.readPersistedSettings().offlineCleanup)
        assertEquals(2, settings.readPersistedSettings().seriesAutoCacheCount)
    }

    @Test
    fun `portable settings export and restore includes offline cleanup, auto-cache, blockedTermsEnabled, and phase 3-4 fields`() = runTest {
        val source = SettingsDataStore(InMemoryPreferencesDataStore())
        source.setOfflineCleanup(OfflineAutoCleanupPolicy.TWO_WEEKS)
        source.setSeriesAutoCacheCount(4)
        source.setBlockedTermsEnabled(false)
        source.setSubtitleFontScale(1.4f)
        source.setSubtitleBottomMarginFraction(0.15f)
        source.setSubtitleStrokeAlpha(0.5f)
        source.setDefaultResizeMode("ZOOM")
        source.setVolumeBoostPercent(160)
        source.setSeriesRetentionMaxChapters(12)
        source.setAutoDeleteReadChapters(true)

        val exported = source.exportPortableSettings()
        assertEquals("14", exported[SettingsDataStore.KEY_OFFLINE_CLEANUP_DAYS])
        assertEquals("4", exported[SettingsDataStore.KEY_SERIES_AUTO_CACHE_COUNT])
        assertEquals("false", exported[SettingsDataStore.KEY_BLOCKED_TERMS_ENABLED])
        assertEquals("ZOOM", exported[SettingsDataStore.KEY_DEFAULT_RESIZE_MODE])
        assertEquals("160", exported[SettingsDataStore.KEY_VOLUME_BOOST_PERCENT])
        assertEquals("12", exported[SettingsDataStore.KEY_SERIES_RETENTION_MAX_CHAPTERS])
        assertEquals("true", exported[SettingsDataStore.KEY_AUTO_DELETE_READ_CHAPTERS])

        val dest = SettingsDataStore(InMemoryPreferencesDataStore())
        dest.applyBackupSettings(exported, emptyMap())
        val restored = dest.readPersistedSettings()
        assertEquals(OfflineAutoCleanupPolicy.TWO_WEEKS, restored.offlineCleanup)
        assertEquals(4, restored.seriesAutoCacheCount)
        assertFalse(restored.blockedTermsEnabled)
        assertEquals(1.4f, restored.subtitleFontScale, 0.001f)
        assertEquals(0.15f, restored.subtitleBottomMarginFraction, 0.001f)
        assertEquals(0.5f, restored.subtitleStrokeAlpha, 0.001f)
        assertEquals("ZOOM", restored.defaultResizeMode)
        assertEquals(160, restored.volumeBoostPercent)
        assertEquals(12, restored.seriesRetentionMaxChapters)
        assertTrue(restored.autoDeleteReadChapters)
    }

    @Test
    fun `SmartShelfEvaluator blocks cached entry tags using tagDictionary synonyms and respects blockedTermsEnabled`() {
        val dict = TagDictionary(mapOf("tentacles" to "触手", "futanari" to "扶她", "futa" to "扶她"))
        val fav = FavoriteItem(
            siteId = SiteId.EHENTAI,
            targetId = "g1",
            kind = FavoriteKind.COMIC,
            title = "Innocent Title",
            url = "https://e-hentai.org/g/1/abc/",
            addedAt = 1_000L,
        )
        val cachedTags = mapOf(
            "ehentai:g1" to listOf(TagRef(slug = "tentacle", label = "tentacle", namespace = "female")),
        )
        val blocked = listOf(BlockedTerm(SiteId.GLOBAL, "触手"))

        val filtered = SmartShelfEvaluator.buildCatalog(
            watchProgress = emptyList(),
            readingProgress = emptyList(),
            favorites = listOf(fav),
            shelfItems = emptyList(),
            downloads = emptyList(),
            blockedTerms = blocked,
            cachedTags = cachedTags,
            tagDictionary = dict,
            blockedTermsEnabled = true,
        )
        assertTrue(filtered.isEmpty())

        val unfiltered = SmartShelfEvaluator.buildCatalog(
            watchProgress = emptyList(),
            readingProgress = emptyList(),
            favorites = listOf(fav),
            shelfItems = emptyList(),
            downloads = emptyList(),
            blockedTerms = blocked,
            cachedTags = cachedTags,
            tagDictionary = dict,
            blockedTermsEnabled = false,
        )
        assertEquals(listOf("g1"), unfiltered.map { it.mediaId })
    }

    @Test
    fun `ShelfRepository observeCatalog debounces bursts and suppresses download progress ticks`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val db = FakeRavenDb()
        val repo = ShelfRepository(
            shelfDao = db.shelves,
            shelfItemDao = db.shelfItems,
            smartShelfDao = db.smartShelves,
            watchProgressDao = db.watchProgress,
            readingProgressDao = db.readingProgress,
            favoriteDao = db.favorites,
            downloadItemDao = db.downloadItems,
            blockedTermDao = db.blockedTerms,
            transactionRunner = db.transactionRunner,
            dispatchers = CustomAppDispatchers(dispatcher),
            catalogScope = backgroundScope,
            catalogDebounceMs = 150L,
        )
        val downloadRepo = DownloadStateRepository(db.downloadItems)

        val emissions = mutableListOf<Int>()
        val collectJob = launch(dispatcher) {
            repo.observeCatalog().collect { catalog -> emissions.add(catalog.size) }
        }
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, emissions.size)

        // Insert a downloading item, then send 5 rapid progress byte ticks
        downloadRepo.upsert(
            DownloadItem(
                id = "dl-1",
                siteId = SiteId.R34V,
                mediaId = "v1",
                url = "https://rule34video.com/v1",
                title = "Clip",
                kind = DownloadKind.VIDEO,
                status = DownloadStatus.DOWNLOADING,
                createdAt = 100L,
                updatedAt = 100L,
            ),
        )
        advanceTimeBy(200L)
        runCurrent()
        val countAfterInsert = emissions.size
        assertEquals(1, emissions.last())

        // High-frequency byte/progress ticks while DOWNLOADING MUST NOT cause catalog re-emissions
        repeat(5) { step ->
            downloadRepo.updateProgress(
                id = "dl-1",
                progressFraction = (step + 1) * 0.1f,
                completedUnits = step + 1,
                totalUnits = 10,
                downloadedBytes = (step + 1) * 1024L,
                totalBytes = 10_240L,
            )
            advanceTimeBy(200L)
            runCurrent()
        }
        assertEquals(countAfterInsert, emissions.size)
        collectJob.cancel()
    }

    @Test
    fun `smart shelf replay is filtered after private space locks without collectors`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        settings.setSiteHidden(SiteId.EHENTAI, true)
        val dao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = MutableStateFlow(emptyList<PrivateLibraryIdentity>())
            override suspend fun readHiddenLibrary() = emptyList<PrivateLibraryIdentity>()
        }
        val access = PrivateLibraryAccess(settings, dao, backgroundScope)
        val repo = ShelfRepository(
            shelfDao = db.shelves, shelfItemDao = db.shelfItems, smartShelfDao = db.smartShelves,
            watchProgressDao = db.watchProgress, readingProgressDao = db.readingProgress,
            favoriteDao = db.favorites, downloadItemDao = db.downloadItems, blockedTermDao = db.blockedTerms,
            transactionRunner = db.transactionRunner, privateLibrary = access,
            dispatchers = CustomAppDispatchers(dispatcher), catalogScope = backgroundScope, catalogDebounceMs = 150L,
        )
        db.favorites.upsert(FavoriteItem(
            SiteId.EHENTAI, "g1", FavoriteKind.COMIC, "Private", "https://e-hentai.org/g/1/abc/", addedAt = 1L,
        ).toEntity())
        access.unlock()
        val visible = async { repo.observeCatalog().first() }
        advanceTimeBy(151L)
        assertEquals(listOf("g1"), visible.await().map { it.mediaId })
        advanceTimeBy(5_001L)
        access.lock()

        val next = async { repo.observeCatalog().first() }
        runCurrent()
        assertTrue(next.isCompleted)
        assertTrue(next.await().isEmpty())
    }

    @Test
    fun `DownloadStateRepository filters hidden sites and hidden media while preserving batch pinnedKeep`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        settings.setSiteHidden(SiteId.NHENTAI, true)
        val hiddenDao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> =
                MutableStateFlow(listOf(PrivateLibraryIdentity(siteId = "mangacopy", targetId = "series1")))

            override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> =
                listOf(PrivateLibraryIdentity(siteId = "mangacopy", targetId = "series1"))
        }
        val access = PrivateLibraryAccess(settings, hiddenDao, backgroundScope)
        val repo = DownloadStateRepository(db.downloadItems, privateLibrary = access)

        repo.upsertAll(
            listOf(
                DownloadItem("d1", SiteId.NHENTAI, "g1", "https://nhentai.net/g/1", "Hidden Site", kind = DownloadKind.COMIC, status = DownloadStatus.COMPLETED),
                DownloadItem("d2", SiteId.MANGACOPY, "series1:ch2", "https://mangacopy.com/s/1/2", "Hidden Chapter", kind = DownloadKind.COMIC, status = DownloadStatus.COMPLETED),
                DownloadItem("d3", SiteId.IWARA, "v1", "https://www.iwara.tv/v/1", "Public Video", kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED),
            ),
        )
        repo.setPinnedKeep("d3", true)
        // Engine snapshot refresh without pinnedKeep=true must preserve persisted pin in batch upsertAll
        repo.upsertAll(
            listOf(
                DownloadItem("d3", SiteId.IWARA, "v1", "https://www.iwara.tv/v/1", "Public Video", kind = DownloadKind.VIDEO, status = DownloadStatus.COMPLETED, pinnedKeep = false),
            ),
        )
        assertTrue(repo.getById("d3")!!.pinnedKeep)

        // Locked: only public d3 visible
        assertEquals(listOf("d3"), repo.observeVisibleAll().first().map { it.id })
        assertEquals(1, repo.observeVisibleCompletedCount().first())
        assertNull(repo.getVisibleById("d1"))
        assertNull(repo.getVisibleById("d2"))

        // Unlocked: all 3 visible
        access.unlock()
        assertEquals(setOf("d1", "d2", "d3"), repo.observeVisibleAll().first().map { it.id }.toSet())
    }

    @Test
    fun `MediaTagCacheRepository batch lookup and SeriesSkipRuleRepository CRUD work cleanly`() = runTest {
        val db = FakeRavenDb()
        val tagCache = MediaTagCacheRepository(db.mediaTagCache, db.transactionRunner)
        tagCache.upsertBatch(
            mapOf(
                (SiteId.EHENTAI to "g1") to listOf(TagRef("elf", "精灵")),
                (SiteId.EHENTAI to "g2") to listOf(TagRef("maid", "女仆")),
                (SiteId.IWARA to "v1") to listOf(TagRef("3d", "三维")),
            ),
        )
        val batch = tagCache.getTagsForMediaKeys(listOf(SiteId.EHENTAI to "g1", SiteId.IWARA to "v1"))
        assertEquals(setOf("ehentai:g1", "iwara:v1"), batch.keys)
        assertEquals("elf", batch["ehentai:g1"]!!.single().slug)

        val skipDao = FakeSeriesSkipRuleDao()
        val skipRepo = SeriesSkipRuleRepository(skipDao, clock = { 5_000L })
        val saved = skipRepo.saveRule(
            SeriesSkipRule(SiteId.HANIME1, "series-a", introStartMs = 0L, introEndMs = 85_000L, outroStartMs = 1_200_000L),
        )
        assertEquals(5_000L, saved.updatedAt)
        assertEquals(saved, skipRepo.getRule(SiteId.HANIME1, "series-a"))
        assertEquals(saved, skipRepo.observeRule(SiteId.HANIME1, "series-a").first())
        skipRepo.deleteRule(SiteId.HANIME1, "series-a")
        assertNull(skipRepo.getRule(SiteId.HANIME1, "series-a"))
    }

    @Test
    fun `LibrarySearchRepository double-checks multi-site smart_shelves filter_json against PrivateLibraryAccess`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        settings.setSiteHidden(SiteId.NHENTAI, true)
        val access = PrivateLibraryAccess(
            settings = settings,
            dao = object : PrivateLibraryDao {
                override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = MutableStateFlow(emptyList())
                override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> = emptyList()
            },
            scope = backgroundScope,
        )

        db.smartShelves.upsertAll(
            listOf(
                SmartShelf(
                    id = "ss-secret",
                    name = "Mix Secret",
                    rule = SmartShelfRule.RECENT,
                    filterSpec = SmartShelfFilterSpec(siteIds = listOf("ehentai", "nhentai")),
                ).toEntity(),
                SmartShelf(
                    id = "ss-open",
                    name = "Mix Open",
                    rule = SmartShelfRule.RECENT,
                    filterSpec = SmartShelfFilterSpec(siteIds = listOf("ehentai")),
                ).toEntity(),
            ),
        )
        val fakeFts = object : LibraryFtsDao() {
            override suspend fun loadSmartShelvesByIds(ids: List<String>): List<SmartShelfEntity> = emptyList()
            override suspend fun searchPrefix(
                matchQuery: String,
                limit: Int,
                hiddenSites: List<String>,
                revealPrivate: Boolean,
            ): List<LibrarySearchHit> = emptyList()

            override suspend fun searchInfix(
                fragment: String,
                excluded: List<Long>,
                limit: Int,
                hiddenSites: List<String>,
                revealPrivate: Boolean,
            ): List<LibrarySearchHit> = emptyList()

            override suspend fun search(
                query: String,
                limit: Int,
                hiddenSites: List<String>,
                revealPrivate: Boolean,
            ): List<LibrarySearchHit> = listOf(
                LibrarySearchHit(1L, "smart_shelves", "", "ss-secret", "", "", "Mix Secret", ""),
                LibrarySearchHit(2L, "smart_shelves", "", "ss-open", "", "", "Mix Open", ""),
            )
        }
        val repo = LibrarySearchRepository(fakeFts, db.smartShelves, access)
        assertEquals(listOf("ss-open"), repo.search("Mix").map { it.targetId })

        access.unlock()
        assertEquals(listOf("ss-secret", "ss-open"), repo.search("Mix").map { it.targetId })
    }

    private class FakeSeriesSkipRuleDao : SeriesSkipRuleDao {
        private val rows = MutableStateFlow<Map<Pair<String, String>, SeriesSkipRuleEntity>>(emptyMap())

        override fun observeOne(siteId: String, seriesKey: String): Flow<SeriesSkipRuleEntity?> =
            rows.map { it[siteId to seriesKey] }

        override fun observeBySite(siteId: String): Flow<List<SeriesSkipRuleEntity>> =
            rows.map { map -> map.values.filter { it.siteId == siteId }.sortedByDescending { it.updatedAt } }

        override fun observeAll(): Flow<List<SeriesSkipRuleEntity>> =
            rows.map { map -> map.values.sortedByDescending { it.updatedAt } }

        override suspend fun getOne(siteId: String, seriesKey: String): SeriesSkipRuleEntity? =
            rows.value[siteId to seriesKey]

        override suspend fun getAll(): List<SeriesSkipRuleEntity> =
            rows.value.values.sortedByDescending { it.updatedAt }

        override suspend fun upsert(entity: SeriesSkipRuleEntity) {
            rows.value = rows.value + ((entity.siteId to entity.seriesKey) to entity)
        }

        override suspend fun upsertAll(entities: List<SeriesSkipRuleEntity>) {
            rows.value = rows.value + entities.associateBy { it.siteId to it.seriesKey }
        }

        override suspend fun delete(siteId: String, seriesKey: String) {
            rows.value = rows.value - (siteId to seriesKey)
        }

        override suspend fun deleteBySite(siteId: String) {
            rows.value = rows.value.filterKeys { it.first != siteId }
        }

        override suspend fun deleteAll() {
            rows.value = emptyMap()
        }
    }
}
