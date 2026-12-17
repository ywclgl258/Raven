package com.raven.app

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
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
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.UnlockedGallery
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteWire
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import com.raven.app.sites.gallery.CosersloveSitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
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

    @Test fun typedHomeAndProtectedChannelsNeverUseALegacyPublicWorker() = runTest {
        val kinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
        val original = object : SitePlugin by host {
            override val descriptor = host.descriptor.copy(
                supportedKinds = kinds,
                sections = listOf(SiteSectionSpec("personal", "Following", requiresAuth = true)),
            )
            override val feedSource = object : FeedSource by host.feedSource {
                override val supportedHomeKinds = kinds
                override suspend fun loadHome(language: ComicLanguage, mediaKind: MediaKind) =
                    HomeFeed(host.id, primaryFeedRequest = FeedRequest(host.id, mediaKind = mediaKind))
            }
        }
        val calls = mutableListOf<String>()
        val wrapped = requireNotNull(PublicSitePlugin(original, { false }) { operation, _ ->
            calls += operation
            Json.encodeToString(HomeFeed(host.id))
        }.feedSource)
        assertEquals(kinds, wrapped.supportedHomeKinds)
        assertEquals(MediaKind.PHOTO, wrapped.loadHome(ComicLanguage.ALL, MediaKind.PHOTO).primaryFeedRequest?.mediaKind)
        assertEquals(1, wrapped.loadFeed(FeedRequest(host.id, section = "personal")).nextPage)
        assertTrue(calls.isEmpty())
        wrapped.loadHome()
        assertEquals(listOf("home"), calls)
    }

    @Test fun publicSearchOnlyOffersKindsExplicitlyDeclaredByTheHostSource() {
        val kinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
        val dual = host.descriptor.copy(supportedKinds = kinds, capabilities = setOf(SiteCapability.FEED, SiteCapability.SEARCH))
        val original = object : SitePlugin by host {
            override val descriptor = dual
            override val searchSource = object : SearchSource {
                override val supportedMediaKinds = kinds
                override suspend fun search(request: FeedRequest) = FeedPage(emptyList())
            }
        }
        fun advertised(site: SitePlugin) = requireNotNull(PublicSitePlugin(site, { false }) { _, _ -> error("Unexpected call") }.searchSource)
            .supportedMediaKinds
        assertEquals(kinds, advertised(original))
        assertTrue(advertised(CatalogSite(dual)).isEmpty())
    }

    @Test fun publicSearchForwardsHostQueryProfile() {
        val profile = SearchQueryProfile(
            enabled = true,
            scriptHint = SearchScriptHint.ZH_HANT,
            strictAllTermsAnd = true,
        )
        val original = object : SitePlugin by host {
            override val searchSource = object : SearchSource {
                override val searchQueryProfile = profile
                override suspend fun search(request: FeedRequest) = FeedPage(emptyList())
            }
        }
        val wrapped = requireNotNull(PublicSitePlugin(original, { false }) { _, _ -> error("Unexpected call") }.searchSource)
        assertEquals(profile, wrapped.searchQueryProfile)
        assertFalse(host.searchSource?.searchQueryProfile?.enabled ?: false)
    }

    private fun newWorker(host: CosersloveSitePlugin, http: HttpClientAdapter, operation: String): CosersloveSitePlugin {
        val policy = SiteCallPolicy(host.descriptor, operation = operation, index = host.videoSource.publicIndex)
        assertEquals(60_000L, policy.timeoutMs)
        return CosersloveSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                val authorized = policy.authorize(request)
                val response = policy.execute(http, authorized)
                val bytes = ByteArrayOutputStream()
                val empty = DataInputStream(byteArrayOf().inputStream())
                SiteWire(empty, DataOutputStream(bytes)).respond(response, authorized)
                val worker = SiteWire(DataInputStream(bytes.toByteArray().inputStream()), DataOutputStream(ByteArrayOutputStream()))
                return worker.execute(request)
            }
        })
    }

    @Test fun coserslovePublicFeedAndPlaybackUseOneWorkerSitemapWithoutHostRetry() = runTest {
        val id = "11111111-1111-5111-8111-111111111111"
        val work = "https://coserslove.com/video/$id"
        val hls = "https://img.coserslove.com/videos/$id/abc/master.m3u8"
        val xml = """<urlset xmlns:video="http://www.google.com/schemas/sitemap-video/1.1">
            <url><loc>$work</loc><video:video>
            <video:thumbnail_loc>https://img.coserslove.com/pic/$id/$id/md.avif</video:thumbnail_loc>
            <video:title>Clip</video:title><video:content_loc>$hls</video:content_loc>
            </video:video></url></urlset>"""
        val requests = mutableListOf<String>()
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request.url
                assertEquals(40_000L, request.timeoutMs)
                assertFalse(request.allowCookies || request.allowCache || request.allowRetry || request.followRedirects)
                assertEquals(RequestSessionScope.ISOLATED, request.sessionScope)
                return SiteHttpResponse(200, request.url, body = xml.padEnd(5_583_409).toByteArray())
            }
        }
        val base = CosersloveSitePlugin(http)
        val calls = mutableListOf<String>()
        val plugin = PublicSitePlugin(base, { false }) { operation, payload ->
            calls += operation
            val worker = newWorker(base, http, operation)
            if (operation == "feed") Json.encodeToString(worker.loadFeed(Json.decodeFromString<FeedRequest>(payload)))
            else Json.encodeToString(worker.videoSource.loadVideoDetail(payload))
        }
        val request = FeedRequest(plugin.id, section = "videos")
        val card = requireNotNull(plugin.feedSource).loadFeed(request).items.single()
        val source = requireNotNull(plugin.videoSource)
        val detail = source.playbackDetails(work).toList().single()
        assertEquals(listOf("https://coserslove.com/sitemaps/videos.xml"), requests)
        assertEquals(listOf("feed", "video"), calls)
        assertEquals(work, card.url)
        assertEquals(card, detail.item)
        assertEquals(hls, detail.streams.single().url)
        assertEquals(detail, source.playbackDetails(hls).toList().single())
        assertEquals(listOf("feed", "video"), calls)
        assertEquals(listOf("https://coserslove.com/sitemaps/videos.xml"), requests)
        assertTrue(runCatching { publicSiteRequest(base.descriptor, "PAGE", hls) }.isFailure)
        assertTrue(runCatching { source.loadVideoDetail(hls.replace("img.", "bad.")) }.exceptionOrNull() is SiteException.ParseError)
        assertEquals(1, requests.size)
    }

    @Test fun onlyExactBaseIndexReceivesLargeFramesAndNetworkFailureReachesFallback() = runTest {
        val requests = mutableListOf<String>()
        val id = "11111111-1111-5111-8111-111111111111"
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request.url
                if (request.url.endsWith("xml")) throw SiteException.Network("offline")
                val html = """<article class="masonry-item"><img src="https://img.coserslove.com/pic/$id/$id/md.avif" alt="Clip"></article>"""
                return SiteHttpResponse(200, request.url, body = html.toByteArray())
            }
        }
        val original = CosersloveSitePlugin(http)
        val index = requireNotNull(original.videoSource.publicIndex)
        val request = index.request
        val policy = SiteCallPolicy(original.descriptor, operation = "video", index = index)
        assertEquals(request, policy.authorize(request))
        val normal = SiteWire.MAX_BODY.toLong()
        assertEquals(normal, policy.authorize(request.copy(url = request.url + "?x")).maxResponseBytes)
        assertEquals(normal, policy.authorize(request.copy(allowCookies = true)).maxResponseBytes)
        assertEquals(normal, policy.authorize(request.copy(rangeHeader = "bytes=0-100")).maxResponseBytes)
        assertEquals(normal, SiteCallPolicy(original.descriptor, operation = "search", index = index).authorize(request).maxResponseBytes)
        assertEquals(20_000L, SiteCallPolicy(original.descriptor, operation = "video", signedOrigins = true, index = index).timeoutMs)
        val worker = newWorker(original, http, "feed")
        val item = worker.loadFeed(FeedRequest(original.id, section = "videos")).items.single()
        assertEquals(MediaKind.PHOTO, item.kind)
        assertEquals(listOf(request.url, "https://coserslove.com/albums/with-video"), requests)
    }

    @Test fun signedPublicReplacementCannotDropLocalChallengeSectionMetadata() {
        val local = CosersloveSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("No network")
        })
        val wrapped = PublicSitePlugin(local, { false }) { _, _ -> error("Not called") }
        val decoded = Json.decodeFromString<SiteDescriptor>(Json.encodeToString(local.descriptor))
        fun fallback(site: SiteDescriptor) = site.sections.single { it.id == "videos" }.fallbackMediaKind
        assertEquals(MediaKind.PHOTO, fallback(wrapped.descriptor))
        assertEquals(null, fallback(decoded))
        assertTrue(runCatching { CatalogSite.withSignedOrigins(decoded) }.isFailure)
    }

    @Test fun searchDeclarationSurvivesNewWorkersAndVerifiedAlbumsAlwaysReachTheHost() = runTest {
        val id = "11111111-1111-5111-8111-111111111111"
        val album = "https://coserslove.com/album/$id"
        val images = (1..20).map { "https://img.coserslove.com/pic/$id/11111111-2222-5333-8444-${it.toString().padStart(12, '0')}/lg.avif" }
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                val text = when {
                    request.url == album -> images.take(5).joinToString("") { "<img src='$it'>" }
                    request.url.endsWith("/continue") -> """{"ids":[]}"""
                    else -> """{"data":[{"id":"$id","title":"Album","image_count":20}]}"""
                }
                return SiteHttpResponse(200, request.url, body = text.toByteArray())
            }
        }
        var session = false
        val operations = mutableListOf<String>()
        val original = CosersloveSitePlugin(http)
        val site = PublicSitePlugin(original, { session }) { op, payload ->
            operations += op
            val worker = CosersloveSitePlugin(http)
            if (op == "search") Json.encodeToString(worker.search(Json.decodeFromString<FeedRequest>(payload)))
            else Json.encodeToString(worker.loadGalleryDetail(payload))
        }
        val hit = requireNotNull(site.searchSource).search(FeedRequest(site.id, query = "work")).items.single()
        val source = requireNotNull(site.gallerySource)
        val error = runCatching { source.loadGalleryDetail(hit.url) }.exceptionOrNull()
        assertTrue(error is SiteException.ParseError && "5/20" in error.message)
        try {
            for (hasSession in listOf(false, true)) {
                session = hasSession
                GalleryUnlockCache.put(UnlockedGallery(site.id, id, imageUrls = images.take(5)))
                val partial = runCatching { source.loadGalleryDetail(hit.url) }.exceptionOrNull()
                assertTrue(partial is SiteException.ParseError && "5/20" in partial.message)
                GalleryUnlockCache.put(UnlockedGallery(site.id, id, imageUrls = images))
                assertEquals(20, source.loadGalleryDetail(hit.url).pages.size)
                assertEquals(null, GalleryUnlockCache.peek(site.id, id))
            }
        } finally {
            GalleryUnlockCache.clear()
        }
        assertEquals(listOf("search", "gallery"), operations)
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

    @Test fun videoPlaybackKeepsHostUpdatesWhenWorkerIsUnavailableOrSessionRequiresHost() = runTest {
        val item = MediaItem(host.id, "1", "https://demo.example/item", MediaKind.VIDEO, "Title")
        val first = VideoDetail(item, streams = listOf(VideoStream("HD", "HD", "https://demo.example/one")))
        val full = first.copy(streams = first.streams + VideoStream("SD", "SD", "https://demo.example/two"))
        val original = object : SitePlugin by host {
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String) = full
                override fun playbackDetails(url: String) = flowOf(first, full)
            }
        }
        var requiresHost = false
        var calls = 0
        val plugin = PublicSitePlugin(original, { requiresHost }) { _, _ ->
            calls++
            if (calls > 1) throw SiteException.Network("offline")
            Json.encodeToString(first)
        }
        val source = requireNotNull(plugin.videoSource)
        assertEquals(listOf(first), source.playbackDetails(item.url).toList())
        assertEquals(listOf(first, full), source.playbackDetails(item.url).toList())
        requiresHost = true
        assertEquals(listOf(first, full), source.playbackDetails(item.url).toList())
        assertEquals(2, calls)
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

    private fun catalog(kind: MediaKind) = CatalogSite(
        host.descriptor.copy(primaryKind = kind, supportedKinds = setOf(kind), capabilities = setOf(SiteCapability.FEED)),
    )

    @Test fun catalogGalleryResolvesMissingImagesAndRejectsForeignMedia() = runTest {
        val site = catalog(MediaKind.PHOTO)
        val item = MediaItem(site.id, "album", "https://demo.example/album", MediaKind.PHOTO, "Album")
        val page = GalleryPage(1, "https://demo.example/page")
        val album = GalleryDetail(item, pageCount = 1, pages = listOf(page))
        var image = page.copy(imageUrl = "https://demo.example/image")
        val plugin = PublicSitePlugin(site, { false }) { operation, url ->
            if (operation == "gallery") {
                assertEquals(item.url, url)
                Json.encodeToString(album)
            } else {
                assertEquals("image", operation)
                assertEquals(page.pageUrl, url)
                Json.encodeToString(image)
            }
        }
        val source = requireNotNull(plugin.gallerySource)
        assertEquals(album, source.loadGalleryDetail(item.url))
        assertEquals(image, source.loadGalleryPage(album, page.index, false))
        val cached = album.copy(pages = listOf(image))
        image = page.copy(imageUrl = "https://foreign.example/file")
        assertEquals(cached.pages.single(), source.loadGalleryPage(cached, page.index, false))
        assertTrue(runCatching { source.loadGalleryPage(cached, page.index, true) }.exceptionOrNull() is SiteException.ParseError)
        assertTrue(runCatching { source.loadGalleryPage(album, 2, false) }.exceptionOrNull() is SiteException.ParseError)
    }

    @Test fun catalogNovelValidatesVolumesAndNextChapterBeforeNavigation() = runTest {
        val site = catalog(MediaKind.NOVEL)
        val item = MediaItem(site.id, "book", "https://demo.example/book", MediaKind.NOVEL, "Book")
        val intro = NovelChapterRef("intro", "Intro", "https://demo.example/intro")
        val volume = NovelVolume("I", chapters = listOf(intro), detailUrl = "https://demo.example/vol")
        val novel = NovelDetail(item, volumes = listOf(volume))
        var chapter = NovelChapterContent(
            site.id, item.id, intro.id, intro.title, intro.url, listOf(NovelContentBlock.Paragraph("Content")),
        )
        val plugin = PublicSitePlugin(site, { false }) { operation, _ ->
            when (operation) {
                "novel" -> Json.encodeToString(novel)
                "volume" -> Json.encodeToString(volume.chapters)
                else -> Json.encodeToString(chapter)
            }
        }
        val source = requireNotNull(plugin.novelSource)
        assertEquals(novel, source.loadNovelDetail(item.url))
        assertEquals(volume.chapters, source.loadVolumeChapters(volume.detailUrl))
        assertEquals(chapter, source.loadChapterContent(intro.url))
        chapter = chapter.copy(nextChapterUrl = "https://foreign.example/next")
        assertTrue(runCatching { source.loadChapterContent(intro.url) }.exceptionOrNull() is SiteException.ParseError)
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
    @Test fun aTruncatedResultOutsideTheSeriesCheckStillFallsBackToTheBuiltInAdapter() = runTest {
        // Only a series-catalogue check owes the caller the "truncated" meaning; every other
        // operation keeps the historical retry through the built-in adapter.
        val plugin = PublicSitePlugin(host, { false }) { operation, _ ->
            check(operation == "feed")
            throw SiteException.TruncatedCatalog("目录不完整", siteId = host.id)
        }
        assertEquals(1, requireNotNull(plugin.feedSource).loadFeed(FeedRequest(host.id)).nextPage)
    }

    @Test fun aTruncatedCatalogueIsNeverRetriedThroughTheBuiltInAdapter() = runTest {
        val chapter = MediaItem(host.id, "work:chapter-1", "https://demo.example/work/chapter-1", MediaKind.SERIAL_COMIC, "Chapter 1")
        val serial = object : SitePlugin by host {
            override val descriptor = host.descriptor.copy(
                primaryKind = MediaKind.SERIAL_COMIC,
                supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            )
            override val seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String) = listOf(chapter)
            }
        }
        val plugin = PublicSitePlugin(serial, { false }) { operation, _ ->
            check(operation == "series")
            throw SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = host.id)
        }
        val failure = runCatching { requireNotNull(plugin.seriesSource).loadChapters("work") }.exceptionOrNull()
        assertEquals(
            "an incomplete catalogue must not be answered by another adapter",
            SiteException.TruncatedCatalog::class,
            failure?.let { it::class },
        )
    }
}
