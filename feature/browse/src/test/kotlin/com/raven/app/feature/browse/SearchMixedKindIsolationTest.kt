package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * PixiBB（G12）：双媒体搜索站的同一查询同时返回图集与视频。
 * 单站结果流必须两类都保留（不因 mediaKind 过滤/去重丢某一类），且搜索不触发额外站点。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SearchMixedKindIsolationTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `single-site dual-kind search keeps both albums and videos in one query`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val site = SiteId.PIXIBB
        val album = sampleMediaItem(site, "album", MediaKind.PHOTO)
        val video = sampleMediaItem(site, "video", MediaKind.VIDEO)
        val pix = FakeSitePlugin(
            descriptor = SiteDescriptor(site, "PixiBB", primaryKind = MediaKind.PHOTO, defaultHost = "hub.pixibb.example"),
            searchKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
            searchHandler = { FeedPage(listOf(album, video)) },
        )
        val vm = harness.searchViewModel(listOf(pix), RavenRoute.Search(initialQuery = "red tree"))
        vm.uiState.test {
            advanceUntilIdle()
            vm.updateQuery("red tree")
            vm.submitSearch()
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals(listOf(album, video), state.singleSiteItems)
            // 两类结果都保留：去重/过滤不吞掉 VIDEO。
            assertTrue(state.singleSiteItems.any { it.kind.isVideo })
            assertTrue(state.singleSiteItems.any { it.kind.isGallery })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `dual-kind search site is included for both kinds in cross-site routes`() = runTest(mainDispatcherRule.dispatcher) {
        val h = BrowseTestHarness(mainDispatcherRule.dispatcher)
        val dual = FakeSitePlugin(
            descriptor = SiteDescriptor(
                SiteId.PIXIBB, "PixiBB", primaryKind = MediaKind.PHOTO,
                supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO), defaultHost = "hub.pixibb.example",
            ),
            searchKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
            searchHandler = { FeedPage(emptyList()) },
        )
        for (kind in listOf(MediaKind.VIDEO, MediaKind.PHOTO)) {
            val vm = h.searchViewModel(listOf(dual), RavenRoute.Search(crossSite = true, initialMediaKind = kind.name))
            vm.uiState.test {
                advanceUntilIdle()
                assertEquals(setOf(dual.id), expectMostRecentItem().selectedCrossSiteIds.toSet())
            }
        }
    }
}
