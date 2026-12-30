package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.progressiveHomeFeed
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSpeedOptimizationsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `switching between sites restores cached home instantly without redundant network fetch until session mutates`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val store = InMemorySiteSessionStore()
            val siteA = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.HANIME1,
                    displayName = "Hanime1",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "hanime1.me",
                    capabilities = setOf(SiteCapability.FEED, SiteCapability.AUTH),
                    sections = listOf(SiteSectionSpec("subscriptions", "订阅", requiresAuth = true)),
                ),
                homeHandler = {
                    HomeFeed(
                        siteId = SiteId.HANIME1,
                        primaryFeedPage = FeedPage(
                            items = listOf(sampleMediaItem(SiteId.HANIME1, "ha-1", MediaKind.VIDEO, title = "Hanime 1")),
                        ),
                    )
                },
            )
            val siteB = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.MISSAV,
                    displayName = "MissAV",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "missav.ws",
                    capabilities = setOf(SiteCapability.FEED),
                ),
                homeHandler = {
                    HomeFeed(
                        siteId = SiteId.MISSAV,
                        primaryFeedPage = FeedPage(
                            items = listOf(sampleMediaItem(SiteId.MISSAV, "ms-1", MediaKind.VIDEO, title = "MissAV 1")),
                        ),
                    )
                },
            )
            val registry = SiteRegistry(listOf(siteA, siteB))
            harness.preferencesRepository.sites.selectActiveSiteAndRecordOpen(SiteId.HANIME1)
            val vm = HomeViewModel(
                siteRegistry = registry,
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
                dependencies = HomeViewModelDependencies(sessionStore = store),
            )

            vm.uiState.test {
                advanceUntilIdle()
                assertEquals(listOf("ha-1"), expectMostRecentItem().primaryItems.map { it.id })
                assertEquals(1, siteA.homeRequests.size)

                // Switch to Site B -> loads Site B once
                vm.selectSite(SiteId.MISSAV)
                advanceUntilIdle()
                assertEquals(listOf("ms-1"), expectMostRecentItem().primaryItems.map { it.id })
                assertEquals(1, siteB.homeRequests.size)

                // Switch back to Site A -> instant in-memory LRU restore, zero extra network call!
                vm.selectSite(SiteId.HANIME1)
                advanceUntilIdle()
                assertEquals(listOf("ha-1"), expectMostRecentItem().primaryItems.map { it.id })
                assertEquals(1, siteA.homeRequests.size)

                // Mutate authEpoch on Site A -> cache evicted and fresh load triggered
                store.saveCookies(SiteId.HANIME1, mapOf("session" to "token-2"))
                advanceUntilIdle()
                assertEquals(2, siteA.homeRequests.size)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `progressive homeUpdates renders primary feed immediately while secondary shelf finishes in flight`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            val releasePage = CompletableDeferred<Unit>()
            val releaseRanking = CompletableDeferred<FeedPage>()
            val progressiveSite = object : SitePlugin {
                override val descriptor = SiteDescriptor(
                    id = SiteId.HANIME1,
                    displayName = "Hanime1",
                    primaryKind = MediaKind.VIDEO,
                    defaultHost = "hanime1.me",
                    capabilities = setOf(SiteCapability.FEED),
                )
                override val feedSource = object : FeedSource {
                    override suspend fun loadHome(language: ComicLanguage): HomeFeed = homeUpdates(language).last()
                    override fun homeUpdates(language: ComicLanguage, mediaKind: MediaKind?): Flow<HomeFeed> =
                        progressiveHomeFeed(
                            concurrent = true,
                            loadPrimary = {
                                FeedPage(
                                    items = listOf(sampleMediaItem(SiteId.HANIME1, "p-1", MediaKind.VIDEO)),
                                    nextPage = 2,
                                    hasMore = true,
                                )
                            },
                            loadSecondary = { releaseRanking.await() },
                            assemble = { primary, ranked ->
                                HomeFeed(
                                    siteId = SiteId.HANIME1,
                                    heroItems = primary.items,
                                    sections = listOfNotNull(
                                        ranked?.let {
                                            FeedSection("today", "本日排行", items = it.items, isRanked = true)
                                        },
                                    ),
                                    primaryFeedPage = primary,
                                    primaryFeedRequest = FeedRequest(SiteId.HANIME1, section = "recent"),
                                )
                            },
                        ).onStart {
                            val request = FeedRequest(SiteId.HANIME1, section = "recent")
                            val items = listOf(sampleMediaItem(SiteId.HANIME1, "preview", MediaKind.VIDEO))
                            val section = FeedSection("recent", "最新", items = items, seeAllRequest = request)
                            emit(HomeFeed(SiteId.HANIME1, sections = listOf(section), primaryFeedRequest = request))
                            releasePage.await()
                        }

                    override suspend fun loadFeed(request: FeedRequest): FeedPage = FeedPage(
                        items = listOf(sampleMediaItem(SiteId.HANIME1, "p-${request.page}", MediaKind.VIDEO)),
                        hasMore = false,
                    )
                }
            }

            harness.preferencesRepository.sites.selectActiveSiteAndRecordOpen(SiteId.HANIME1)
            val other = FakeSitePlugin(
                descriptor = progressiveSite.descriptor.copy(id = SiteId.MISSAV, defaultHost = "missav.ws"),
                homeHandler = { HomeFeed(SiteId.MISSAV) },
            )
            val vm = HomeViewModel(
                siteRegistry = SiteRegistry(listOf(progressiveSite, other)),
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                assertEquals("preview", expectMostRecentItem().primaryItems.single().id)
                harness.preferencesRepository.sites.setActiveSiteId(SiteId.MISSAV)
                advanceUntilIdle()
                assertEquals(SiteId.MISSAV, expectMostRecentItem().activeSite?.id)

                // An interrupted preview must not be restored as a finished page.
                harness.preferencesRepository.sites.setActiveSiteId(SiteId.HANIME1)
                advanceUntilIdle()
                val restored = expectMostRecentItem()
                assertEquals("preview", restored.primaryItems.single().id)
                assertTrue(restored.isRefreshing)
                releasePage.complete(Unit)
                advanceUntilIdle()
                val stage1 = expectMostRecentItem()
                assertFalse(stage1.isLoading)
                assertEquals(listOf("p-1"), stage1.primaryItems.map { it.id })
                assertTrue(stage1.sections.isEmpty())

                // User paginates page 2 while secondary ranking is still in flight
                vm.loadNextPage()
                advanceUntilIdle()
                assertEquals(listOf("p-1", "p-2"), expectMostRecentItem().primaryItems.map { it.id })

                // Secondary ranking arrives -> enriches shelves without clobbering page 2!
                releaseRanking.complete(FeedPage(items = listOf(sampleMediaItem(SiteId.HANIME1, "rank-1", MediaKind.VIDEO))))
                advanceUntilIdle()
                val stage2 = expectMostRecentItem()
                assertEquals(listOf("p-1", "p-2"), stage2.primaryItems.map { it.id })
                assertEquals(listOf("today"), stage2.sections.map { it.id })

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `disk SWR snapshot renders cached feed immediately then refreshes live and blocks restricted sites`() =
        runTest(mainDispatcherRule.dispatcher) {
            val tempDir = Files.createTempDirectory("raven-home-snapshots").toFile()
            try {
                val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
                var nowMs = 10_000L
                val snapshotStore = HomeFeedSnapshotStore(directory = tempDir, ttlMs = 60_000L, clockMs = { nowMs })
                val releaseLive = CompletableDeferred<HomeFeed>()
                var useDeferredLive = false

                val publicSite = FakeSitePlugin(
                    descriptor = SiteDescriptor(
                        id = SiteId.MISSAV,
                        displayName = "MissAV",
                        primaryKind = MediaKind.VIDEO,
                        defaultHost = "missav.ws",
                        capabilities = setOf(SiteCapability.FEED),
                    ),
                    homeHandler = {
                        if (useDeferredLive) {
                            releaseLive.await()
                        } else {
                            HomeFeed(
                                siteId = SiteId.MISSAV,
                                primaryFeedPage = FeedPage(
                                    items = listOf(sampleMediaItem(SiteId.MISSAV, "snap-1", MediaKind.VIDEO)),
                                ),
                            )
                        }
                    },
                )
                val disabledSnapshotSite = FakeSitePlugin(
                    descriptor = SiteDescriptor(
                        id = SiteId.EXHENTAI,
                        displayName = "ExHentai",
                        primaryKind = MediaKind.COMIC,
                        defaultHost = "exhentai.org",
                        capabilities = setOf(SiteCapability.FEED),
                        networkProfile = SiteNetworkProfile(disableFeedSnapshot = true),
                    ),
                    homeHandler = {
                        HomeFeed(
                            siteId = SiteId.EXHENTAI,
                            primaryFeedPage = FeedPage(
                                items = listOf(sampleMediaItem(SiteId.EXHENTAI, "ex-1", MediaKind.COMIC)),
                            ),
                        )
                    },
                )
                val registry = SiteRegistry(listOf(publicSite, disabledSnapshotSite))
                harness.preferencesRepository.sites.selectActiveSiteAndRecordOpen(SiteId.MISSAV)

                // Session 1: populates disk snapshot
                val vm1 = HomeViewModel(
                    siteRegistry = registry,
                    preferencesRepository = harness.preferencesRepository,
                    historyRepository = harness.historyRepository,
                    favoriteRepository = harness.favoriteRepository,
                    shelfRepository = harness.shelfRepository,
                    browsePositionRepository = harness.browsePositionRepository,
                    dispatchers = harness.dispatchers,
                    dependencies = HomeViewModelDependencies(snapshotStore = snapshotStore),
                )
                vm1.uiState.test {
                    advanceUntilIdle()
                    assertEquals(listOf("snap-1"), expectMostRecentItem().primaryItems.map { it.id })
                    cancelAndIgnoreRemainingEvents()
                }

                // Verify disableFeedSnapshot / incognito / hidden / authenticated never write snapshots
                val exKey = HomeFeedKey(SiteId.EXHENTAI, ComicLanguage.ALL, 0L, 0L, incognito = false)
                snapshotStore.write(
                    exKey,
                    disabledSnapshotSite,
                    requireNotNull(disabledSnapshotSite.feedSource).loadHome(),
                    isPublicVisible = true,
                    hasAccountSession = false,
                )
                assertNull(snapshotStore.read(exKey, disabledSnapshotSite, isPublicVisible = true, hasAccountSession = false))

                val missavKey = HomeFeedKey(SiteId.MISSAV, ComicLanguage.ALL, 0L, 0L, incognito = false, kind = MediaKind.VIDEO)
                assertNull(snapshotStore.read(missavKey.copy(incognito = true), publicSite, isPublicVisible = true, hasAccountSession = false))
                assertNull(snapshotStore.read(missavKey, publicSite, isPublicVisible = false, hasAccountSession = false))
                assertNull(snapshotStore.read(missavKey, publicSite, isPublicVisible = true, hasAccountSession = true))

                // Session 2 (cold start): live network is still blocked, snapshot renders immediately!
                useDeferredLive = true
                nowMs += 5_000L
                val vm2 = HomeViewModel(
                    siteRegistry = registry,
                    preferencesRepository = harness.preferencesRepository,
                    historyRepository = harness.historyRepository,
                    favoriteRepository = harness.favoriteRepository,
                    shelfRepository = harness.shelfRepository,
                    browsePositionRepository = harness.browsePositionRepository,
                    dispatchers = harness.dispatchers,
                    dependencies = HomeViewModelDependencies(snapshotStore = snapshotStore),
                )
                vm2.uiState.test {
                    advanceUntilIdle()
                    val swrCached = expectMostRecentItem()
                    assertFalse(swrCached.isLoading)
                    assertTrue(swrCached.isRefreshing)
                    assertTrue(swrCached.fromCache)
                    assertEquals(listOf("snap-1"), swrCached.primaryItems.map { it.id })

                    // Live refresh finishes -> seamlessly replaces snapshot
                    releaseLive.complete(
                        HomeFeed(
                            siteId = SiteId.MISSAV,
                            primaryFeedPage = FeedPage(
                                items = listOf(sampleMediaItem(SiteId.MISSAV, "live-2", MediaKind.VIDEO)),
                            ),
                        ),
                    )
                    advanceUntilIdle()
                    val refreshed = expectMostRecentItem()
                    assertFalse(refreshed.isLoading)
                    assertFalse(refreshed.isRefreshing)
                    assertFalse(refreshed.fromCache)
                    assertEquals(listOf("live-2"), refreshed.primaryItems.map { it.id })

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }

    @Test
    fun `anonymous guest cookies do not block home SWR snapshots while signed-in accounts still bypass disk`() =
        runTest(mainDispatcherRule.dispatcher) {
            val tempDir = Files.createTempDirectory("raven-home-guest-cookie").toFile()
            try {
                val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
                val sessionStore = InMemorySiteSessionStore()
                val snapshotStore = HomeFeedSnapshotStore(directory = tempDir, ttlMs = 60_000L, clockMs = { 10_000L })
                var signedIn = false
                // Simulate OkHttp CookieJar storing an anonymous Laravel guest cookie (`XSRF-TOKEN`)
                sessionStore.saveCookies(SiteId.HANIME1, mapOf("XSRF-TOKEN" to "guest-csrf"))

                val baseHanime = FakeSitePlugin(
                    descriptor = SiteDescriptor(
                        id = SiteId.HANIME1,
                        displayName = "Hanime1",
                        primaryKind = MediaKind.VIDEO,
                        defaultHost = "hanime1.me",
                        capabilities = setOf(SiteCapability.FEED, SiteCapability.AUTH),
                    ),
                    homeHandler = {
                        HomeFeed(
                            siteId = SiteId.HANIME1,
                            primaryFeedPage = FeedPage(listOf(sampleMediaItem(SiteId.HANIME1, "h-1", MediaKind.VIDEO))),
                        )
                    },
                )
                val hanime = object : SitePlugin by baseHanime {
                    override val authProvider: AuthProvider = object : AuthProvider {
                        override val mode: AuthMode = AuthMode.CookieImport(requiredCookies = setOf("hanime1_session"))
                        override suspend fun currentAuthState(): AuthState = AuthState(
                            isAuthenticated = signedIn,
                            epoch = sessionStore.authEpoch(SiteId.HANIME1),
                        )
                    }
                }
                val registry = SiteRegistry(listOf(hanime))
                val vm = HomeViewModel(
                    siteRegistry = registry,
                    preferencesRepository = harness.preferencesRepository,
                    historyRepository = harness.historyRepository,
                    favoriteRepository = harness.favoriteRepository,
                    shelfRepository = harness.shelfRepository,
                    browsePositionRepository = harness.browsePositionRepository,
                    dispatchers = harness.dispatchers,
                    dependencies = HomeViewModelDependencies(sessionStore = sessionStore, snapshotStore = snapshotStore),
                )
                vm.uiState.test {
                    advanceUntilIdle()
                    assertEquals(listOf("h-1"), expectMostRecentItem().primaryItems.map { it.id })
                    cancelAndIgnoreRemainingEvents()
                }
                val key = HomeFeedKey(SiteId.HANIME1, ComicLanguage.ALL, sessionStore.authEpoch(SiteId.HANIME1), 0L, incognito = false)
                assertEquals(
                    listOf("h-1"),
                    snapshotStore.read(key, hanime, isPublicVisible = true, hasAccountSession = false)?.primaryFeedPage?.items?.map { it.id },
                )

                // Once actually signed in, snapshots are never written to disk
                tempDir.listFiles()?.forEach { it.delete() }
                signedIn = true
                sessionStore.saveUsername(SiteId.HANIME1, "member")
                val vmSignedIn = HomeViewModel(
                    siteRegistry = registry,
                    preferencesRepository = harness.preferencesRepository,
                    historyRepository = harness.historyRepository,
                    favoriteRepository = harness.favoriteRepository,
                    shelfRepository = harness.shelfRepository,
                    browsePositionRepository = harness.browsePositionRepository,
                    dispatchers = harness.dispatchers,
                    dependencies = HomeViewModelDependencies(sessionStore = sessionStore, snapshotStore = snapshotStore),
                )
                vmSignedIn.uiState.test {
                    advanceUntilIdle()
                    assertEquals(listOf("h-1"), expectMostRecentItem().primaryItems.map { it.id })
                    cancelAndIgnoreRemainingEvents()
                }
                assertTrue(tempDir.listFiles().orEmpty().isEmpty())
            } finally {
                tempDir.deleteRecursively()
            }
        }

    @Test
    fun `restricted sections block snapshot write and retain while load failure preserves content unless auth required`() =
        runTest(mainDispatcherRule.dispatcher) {
            val tempDir = Files.createTempDirectory("raven-home-op877-gates").toFile()
            try {
                val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
                val snapshotStore = HomeFeedSnapshotStore(directory = tempDir, ttlMs = 60_000L, clockMs = { 10_000L })
                var mode = "ok"
                val gatedSite = FakeSitePlugin(
                    descriptor = SiteDescriptor(
                        id = SiteId.HANIME1,
                        displayName = "Hanime1",
                        primaryKind = MediaKind.VIDEO,
                        defaultHost = "hanime1.me",
                        capabilities = setOf(SiteCapability.FEED),
                        sections = listOf(SiteSectionSpec("vip", "VIP", requiresAuth = true)),
                    ),
                    homeHandler = {
                        when (mode) {
                            "restricted" -> HomeFeed(
                                siteId = SiteId.HANIME1,
                                sections = listOf(
                                    FeedSection(
                                        id = "vip",
                                        title = "VIP",
                                        items = listOf(sampleMediaItem(SiteId.HANIME1, "vip-1", MediaKind.VIDEO)),
                                        seeAllRequest = FeedRequest(SiteId.HANIME1, section = "vip"),
                                    ),
                                ),
                            )
                            "transient_error" -> throw IllegalStateException("offline")
                            "auth_error" -> throw com.raven.app.core.model.SiteException.AuthRequired("expired")
                            else -> HomeFeed(
                                siteId = SiteId.HANIME1,
                                primaryFeedPage = FeedPage(
                                    items = listOf(sampleMediaItem(SiteId.HANIME1, "pub-1", MediaKind.VIDEO)),
                                ),
                            )
                        }
                    },
                )
                val otherSite = FakeSitePlugin(
                    descriptor = SiteDescriptor(
                        id = SiteId.MISSAV,
                        displayName = "MissAV",
                        primaryKind = MediaKind.VIDEO,
                        defaultHost = "missav.ws",
                        capabilities = setOf(SiteCapability.FEED),
                    ),
                    homeHandler = {
                        HomeFeed(
                            siteId = SiteId.MISSAV,
                            primaryFeedPage = FeedPage(
                                items = listOf(sampleMediaItem(SiteId.MISSAV, "ms-1", MediaKind.VIDEO)),
                            ),
                        )
                    },
                )
                harness.preferencesRepository.sites.selectActiveSiteAndRecordOpen(SiteId.HANIME1)
                val vm = HomeViewModel(
                    siteRegistry = SiteRegistry(listOf(gatedSite, otherSite)),
                    preferencesRepository = harness.preferencesRepository,
                    historyRepository = harness.historyRepository,
                    favoriteRepository = harness.favoriteRepository,
                    shelfRepository = harness.shelfRepository,
                    browsePositionRepository = harness.browsePositionRepository,
                    dispatchers = harness.dispatchers,
                    dependencies = HomeViewModelDependencies(snapshotStore = snapshotStore),
                )
                vm.uiState.test {
                    advanceUntilIdle()
                    assertEquals(listOf("pub-1"), expectMostRecentItem().primaryItems.map { it.id })

                    // Transient refresh failure keeps current content.
                    mode = "transient_error"
                    vm.refresh()
                    advanceUntilIdle()
                    val transientState = expectMostRecentItem()
                    assertEquals(listOf("pub-1"), transientState.primaryItems.map { it.id })
                    assertFalse(transientState.authGateRequired)

                    // AuthRequired refresh failure clears content and raises auth gate.
                    mode = "auth_error"
                    vm.refresh()
                    advanceUntilIdle()
                    val authState = expectMostRecentItem()
                    assertTrue(authState.primaryItems.isEmpty())
                    assertTrue(authState.authGateRequired)

                    // Restricted section is neither written to disk snapshot nor retained in memory.
                    tempDir.listFiles()?.forEach { it.delete() }
                    mode = "restricted"
                    vm.refresh()
                    advanceUntilIdle()
                    val restrictedState = expectMostRecentItem()
                    assertEquals(listOf("vip-1"), restrictedState.sections.single().items.map { it.id })
                    assertTrue(tempDir.listFiles().orEmpty().isEmpty())

                    vm.selectSite(SiteId.MISSAV)
                    advanceUntilIdle()
                    assertEquals(SiteId.MISSAV, expectMostRecentItem().activeSite?.id)
                    val callsBeforeReturn = gatedSite.homeRequests.size
                    vm.selectSite(SiteId.HANIME1)
                    advanceUntilIdle()
                    assertEquals(callsBeforeReturn + 1, gatedSite.homeRequests.size)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }
}
