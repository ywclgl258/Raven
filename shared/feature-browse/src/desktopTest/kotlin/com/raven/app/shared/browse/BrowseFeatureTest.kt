package com.raven.app.shared.browse

import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.raven.app.shared.browse.data.BrowseGateway
import com.raven.app.shared.browse.image.RavenSiteImageFetcher
import com.raven.app.shared.browse.image.RavenSiteImageKeyer
import com.raven.app.shared.browse.image.RavenSiteImageRequest
import com.raven.app.shared.browse.image.buildRavenImageLoader
import com.raven.app.shared.browse.image.ravenImageCacheKey
import com.raven.app.shared.browse.model.BrowseCardItem
import com.raven.app.shared.browse.model.BrowseFilterState
import com.raven.app.shared.browse.model.BrowseMediaKind
import com.raven.app.shared.browse.model.BrowsePageResult
import com.raven.app.shared.browse.model.BrowseSection
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.browse.state.BrowseStateHolder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseFeatureTest {

    @Test
    fun coilKeyerPartitionsIdenticalUrlsBySiteId() {
        val sharedUrl = "https://cdn.example.invalid/cover/101.jpg"
        val requestA = RavenSiteImageRequest(siteId = "alpha", url = sharedUrl)
        val requestB = RavenSiteImageRequest(siteId = "beta", url = sharedUrl)
        val keyer = RavenSiteImageKeyer()
        val options = Options(PlatformContext.INSTANCE)

        val keyA = keyer.key(requestA, options)
        val keyB = keyer.key(requestB, options)

        assertEquals(ravenImageCacheKey("alpha", sharedUrl), keyA)
        assertEquals(ravenImageCacheKey("beta", sharedUrl), keyB)
        assertNotEquals(keyA, keyB)
        assertEquals(keyA, requestA.cacheKey)
        assertEquals(keyB, requestB.cacheKey)
    }

    @Test
    fun siteImageFetcherLoadsAndPostProcessesBytes() = runTest {
        val raw = byteArrayOf(1, 2, 3, 4)
        val processed = byteArrayOf(9, 8, 7)
        val capturedRequests = mutableListOf<RavenSiteImageRequest>()
        val loader = buildRavenImageLoader(
            context = PlatformContext.INSTANCE,
            loader = { req ->
                capturedRequests.add(req)
                raw
            },
        )
        val request = RavenSiteImageRequest(
            siteId = "alpha",
            url = "https://cdn.example.invalid/page/1.png",
            headers = mapOf("Referer" to "https://alpha.example.invalid/"),
            jmChapterId = 42L,
            jmFilenameStem = "00001",
        )
        val fetcher = RavenSiteImageFetcher(
            request = request,
            options = Options(PlatformContext.INSTANCE),
            loader = { req ->
                capturedRequests.add(req)
                raw
            },
            postProcessor = { req, bytes ->
                assertEquals(42L, req.jmChapterId)
                assertContentEquals(raw, bytes)
                processed to "image/png"
            },
        )

        val result = fetcher.fetch() as SourceFetchResult
        assertEquals("image/png", result.mimeType)
        assertEquals(DataSource.NETWORK, result.dataSource)
        assertContentEquals(processed, result.source.source().readByteArray())
        assertEquals(1, capturedRequests.size)
        loader.shutdown()
    }

    @Test
    fun initializeSiteSwitchSearchPaginationAndFavoriteFlow() = runTest {
        val gateway = FakeBrowseGateway()
        val holder = BrowseStateHolder(gateway = gateway, scope = this)

        holder.initialize()
        advanceUntilIdle()
        assertEquals("alpha", holder.uiState.value.activeSiteId)
        assertEquals(listOf("alpha:1", "alpha:2"), holder.uiState.value.items.map { it.compositeKey })
        assertTrue(holder.uiState.value.hasMore)
        assertFalse(holder.uiState.value.isIncognito)

        // Load next page with overlapping item "alpha:2" -> must deduplicate by compositeKey
        holder.loadNextPage()
        advanceUntilIdle()
        assertEquals(
            listOf("alpha:1", "alpha:2", "alpha:3"),
            holder.uiState.value.items.map { it.compositeKey },
        )
        assertFalse(holder.uiState.value.hasMore)

        // Toggle favorite
        val target = holder.uiState.value.items.first()
        holder.toggleFavorite(target)
        advanceUntilIdle()
        assertTrue(holder.uiState.value.items.first().isFavorited)
        assertEquals(listOf("alpha:1" to true), gateway.favoriteCalls)

        // Switch site -> resets filter and picks up incognito badge
        holder.selectSite("beta")
        advanceUntilIdle()
        assertEquals("beta", holder.uiState.value.activeSiteId)
        assertTrue(holder.uiState.value.isIncognito)
        assertEquals(listOf("beta:10"), holder.uiState.value.items.map { it.compositeKey })

        // Search with query + kind filter
        holder.applyFilter(BrowseFilterState(query = "mecha", kindFilter = BrowseMediaKind.COMIC))
        advanceUntilIdle()
        assertEquals("mecha", gateway.lastSearchFilter?.query)
        assertEquals(listOf("beta:99"), holder.uiState.value.items.map { it.compositeKey })
    }

    @Test
    fun errorStateRecoversOnRetry() = runTest {
        val gateway = FakeBrowseGateway(failNextHomeLoad = true)
        val holder = BrowseStateHolder(gateway = gateway, scope = this)

        holder.initialize()
        advanceUntilIdle()
        assertEquals("boom", holder.uiState.value.errorMessage)
        assertTrue(holder.uiState.value.items.isEmpty())

        holder.retry()
        advanceUntilIdle()
        assertNull(holder.uiState.value.errorMessage)
        assertEquals(listOf("alpha:1", "alpha:2"), holder.uiState.value.items.map { it.compositeKey })
    }

    private class FakeBrowseGateway(
        var failNextHomeLoad: Boolean = false,
    ) : BrowseGateway {
        val favoriteCalls = mutableListOf<Pair<String, Boolean>>()
        var lastSearchFilter: BrowseFilterState? = null

        private val sites = listOf(
            BrowseSiteTab(id = "alpha", name = "Alpha", primaryKind = BrowseMediaKind.COMIC),
            BrowseSiteTab(id = "beta", name = "Beta", primaryKind = BrowseMediaKind.PHOTO, isIncognito = true),
        )

        override suspend fun listActiveSites(): List<BrowseSiteTab> = sites

        override suspend fun loadHome(siteId: String, page: Int): BrowsePageResult {
            if (failNextHomeLoad) {
                failNextHomeLoad = false
                error("boom")
            }
            return when (siteId) {
                "alpha" -> if (page == 1) {
                    val items = listOf(
                        BrowseCardItem("1", "alpha", "One", BrowseMediaKind.COMIC),
                        BrowseCardItem("2", "alpha", "Two", BrowseMediaKind.COMIC),
                    )
                    BrowsePageResult(
                        sections = listOf(BrowseSection("s1", "Latest", items)),
                        items = items,
                        page = 1,
                        hasMore = true,
                    )
                } else {
                    BrowsePageResult(
                        items = listOf(
                            BrowseCardItem("2", "alpha", "Two Duplicate", BrowseMediaKind.COMIC),
                            BrowseCardItem("3", "alpha", "Three", BrowseMediaKind.COMIC),
                        ),
                        page = 2,
                        hasMore = false,
                    )
                }
                else -> BrowsePageResult(
                    items = listOf(BrowseCardItem("10", "beta", "Beta Ten", BrowseMediaKind.PHOTO)),
                    page = 1,
                    hasMore = false,
                )
            }
        }

        override suspend fun search(
            siteId: String,
            filter: BrowseFilterState,
            page: Int,
        ): BrowsePageResult {
            lastSearchFilter = filter
            return BrowsePageResult(
                items = listOf(BrowseCardItem("99", siteId, "Hit ${filter.query}", BrowseMediaKind.COMIC)),
                page = 1,
                hasMore = false,
            )
        }

        override suspend fun toggleFavorite(item: BrowseCardItem, favorited: Boolean) {
            favoriteCalls.add(item.compositeKey to favorited)
        }

        override suspend fun isIncognito(siteId: String): Boolean = siteId == "beta"
    }
}
