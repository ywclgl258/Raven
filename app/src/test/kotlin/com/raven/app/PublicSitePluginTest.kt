package com.raven.app

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicSitePluginTest {
    private val host = object : SitePlugin {
        override val descriptor = SiteDescriptor(SiteId("portable"), "Demo", primaryKind = MediaKind.VIDEO, defaultHost = "demo.example")
        override val feedSource = object : FeedSource {
            override suspend fun loadHome(language: com.raven.app.core.model.ComicLanguage) = error("Unused")
            override suspend fun loadFeed(request: FeedRequest) = FeedPage(emptyList(), nextPage = 1)
        }
    }

    @Test fun publicVideoAndSeriesRejectCrossSiteOutputAndHeaders() = runTest {
        val item = MediaItem(host.id, "1", "https://demo.example/item", MediaKind.VIDEO, "Title")
        val stream = VideoStream("HD", "HD", "https://demo.example/file")
        val extended = object : SitePlugin by host {
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String) = VideoDetail(item)
            }
            override val seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String) = emptyList<MediaItem>()
            }
        }
        var candidate = stream
        var chapter = item
        val plugin = PublicSitePlugin(extended, { false }) { operation, _ ->
            if (operation == "video") Json.encodeToString(VideoDetail(item, streams = listOf(candidate)))
            else Json.encodeToString(listOf(chapter))
        }
        suspend fun streams() = requireNotNull(plugin.videoSource).loadVideoDetail(item.url).streams
        suspend fun chapters() = requireNotNull(plugin.seriesSource).loadChapters(item.id)
        assertEquals(listOf(stream), streams())
        candidate = stream.copy(headers = mapOf("Cookie" to "disallowed"))
        assertTrue(streams().isEmpty())
        assertEquals(listOf(item), chapters())
        chapter = item.copy(siteId = SiteId("other"))
        assertTrue(chapters().isEmpty())
    }

    @Test fun catalogOnlySiteAdvertisesOnlyPublicSourcesAndCannotFallbackToAnotherSite() = runTest {
        val descriptor = host.descriptor.copy(capabilities = setOf(SiteCapability.FEED, SiteCapability.SEARCH))
        val identity = CatalogSite(descriptor)
        val matching = MediaItem(identity.id, "new", "https://demo.example/watch", MediaKind.VIDEO, "Demo")
        val plugin = PublicSitePlugin(identity, { false }) { op, _ ->
            if (op == "feed") Json.encodeToString(FeedPage(listOf(matching)))
            else error("Unavailable")
        }
        assertTrue(plugin.videoSource != null && plugin.gallerySource == null && plugin.novelSource == null)
        val request = FeedRequest(identity.id)
        assertEquals(matching, requireNotNull(plugin.feedSource).loadFeed(request).items.single())
        val error = runCatching { requireNotNull(plugin.searchSource).search(request) }.exceptionOrNull()
        assertTrue(error is SiteException.ParseError)
        for (bad in listOf(
            descriptor.copy(id = SiteId.IWARA),
            descriptor.copy(defaultHost = "localhost"),
            descriptor.copy(capabilities = descriptor.capabilities + SiteCapability.AUTH),
            descriptor.copy(networkProfile = SiteNetworkProfile(apiHosts = setOf("different.example"))),
        )) assertTrue(runCatching { CatalogSite(bad) }.isFailure)
    }

    @Test fun brokerConfinesWorkerToAnonymousPageAndApiRequests() {
        val request = publicSiteRequest(host.descriptor, "PAGE", "https://demo.example/posts")
        assertFalse(request.allowCookies || request.followRedirects || request.allowCache)
        assertEquals(RequestSessionScope.ISOLATED, request.sessionScope)
        for (url in listOf("https://demo.example@evil.test", "http://demo.example", "https://evil.test",
            "https://demo.example:8080", "file:///etc", "https://demo.example\\@evil.test")) {
            assertTrue(runCatching { publicSiteRequest(host.descriptor, "API", url) }.isFailure)
        }
        assertTrue(runCatching { publicSiteRequest(host.descriptor, "MEDIA", "https://demo.example") }.isFailure)
    }

    @Test fun publicFeedUsesWorkerFallsBackOnFailureAndPreservesCancellation() = runTest {
        var account = false
        var reply: () -> String = { Json.encodeToString(FeedPage(emptyList(), nextPage = 2)) }
        val plugin = PublicSitePlugin(host, { account }) { _, _ -> reply() }
        suspend fun page() = requireNotNull(plugin.feedSource).loadFeed(FeedRequest(host.id)).nextPage
        assertEquals(2, page())
        account = true
        assertEquals(1, page())
        account = false
        val foreign = MediaItem(
            host.id, "photo", "https://demo.example/item", MediaKind.VIDEO, "Title",
            previewUrl = "https://unrelated.example/preview",
        )
        reply = { Json.encodeToString(FeedPage(listOf(foreign), nextPage = 3)) }
        assertEquals(1, page())
        reply = { error("Worker terminated") }
        assertEquals(1, page())
        reply = { throw CancellationException() }
        assertTrue(runCatching { page() }.exceptionOrNull() is CancellationException)
    }
}
