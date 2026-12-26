package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XxCosplaySitePluginTest {
    @Test
    fun publicSearchConsumesFramesAndValidatesTheOriginalResponse() = runTest {
        org.junit.Assume.assumeTrue(RustParsers.available)
        var calls = 0
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected second GET")

            override suspend fun fetchAndParse(
                request: SiteHttpRequest, parseOp: Int, bodyMode: Int, parsePrefix: ByteArray, parseSuffix: ByteArray,
                parseArgument: Long, parseLimit: Int, parseAscending: Boolean,
            ): SiteParsedResponse {
                assertEquals(219, parseOp)
                assertEquals(0, bodyMode)
                assertEquals(SiteRequestKind.PAGE, request.kind)
                assertEquals("$ORIGIN/", request.headers["Referer"])
                return when (++calls) {
                    1 -> SiteParsedResponse(SiteHttpResponse(200, request.url), RustParsers.encodePacket {
                        text("")
                        flag(false)
                        flag(true)
                        int(0)
                    })
                    2 -> SiteParsedResponse(SiteHttpResponse(200, "https://other.example/"), null)
                    else -> SiteParsedResponse(403, mapOf("cf-mitigated" to listOf("challenge")), null)
                }
            }
        }
        val plugin = XxCosplaySitePlugin(http)
        val query = FeedRequest(SiteId.XXCOSPLAY, query = "book")
        assertTrue(plugin.loadFeed(query).items.isEmpty())
        assertTrue(runCatching { plugin.loadFeed(query) }.exceptionOrNull() is SiteException.ParseError)
        val error = runCatching { plugin.loadFeed(query) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
        assertEquals(3, calls)
    }

    @Test
    fun photoCardsStayUniqueAndClipIdsMatchRoutesAcrossAlbums() = runTest {
        val secondAlbum = "$ORIGIN/albums/another-work"
        val photo = listing().replace("""<span aria-label="1 videos">1</span>""", "")
        val plugin = XxCosplaySitePlugin(FakeHttpClientAdapter().apply {
            stubHtml("$ORIGIN/", photo + photo)
            stubHtml(ALBUM, DETAIL)
            stubHtml(secondAlbum, DETAIL.replace("forest-light", "another-work"))
        })
        val card = plugin.feedSource.loadHome().primaryFeedPage?.items?.single()
        assertEquals("图片", card?.extra?.get("badge"))
        assertEquals(MediaKind.PHOTO, card?.kind)
        val videos = listOf(ALBUM, secondAlbum).map { plugin.gallerySource.loadGalleryDetail(it).embeddedVideos.first() }
        assertEquals(2, videos.map { it.id }.distinct().size)
        assertEquals(2, videos.map { it.url }.distinct().size)
        val resolved = videos.map { plugin.linkResolver.resolve(it.url) as ResolvedLink.Video }
        assertEquals(videos.map { it.id }, resolved.map { it.id })
        assertEquals(videos.map { it.url }, resolved.map { it.canonicalUrl })
    }

    @Test
    fun secondVideoSurvivesAReopenAndMissingClipsDoNotFallBackToTheFirst() = runTest {
        val second = """<video playsinline><source src="$MEDIA/second.mp4"></video>"""
        val http = FakeHttpClientAdapter().apply { stubHtml(ALBUM, DETAIL.replace("</video>", "</video>$second")) }
        val plugin = XxCosplaySitePlugin(http)
        val target = plugin.gallerySource.loadGalleryDetail(ALBUM).embeddedVideos[1]
        assertEquals("$ALBUM#video-2", target.url)
        repeat(2) {
            val video = plugin.videoSource.loadVideoDetail(target.url)
            assertEquals("$MEDIA/second.mp4", video.streams.single().url)
        }
        listOf("0", "-1", "bad", "999999999999", "").forEach { index ->
            val url = "$ALBUM#video-$index"
            assertNull(plugin.linkResolver.resolve(url))
            assertTrue(runCatching { plugin.videoSource.loadVideoDetail(url) }.exceptionOrNull() is SiteException.ParseError)
        }
        val failure = runCatching { plugin.videoSource.loadVideoDetail("$ALBUM#video-3") }.exceptionOrNull()
        assertTrue(failure is SiteException.NotFound)
    }

    @Test
    fun homeUsesAlbumCardsAndNumberedPagination() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$ORIGIN/", listing("""<a href="/?page=2" rel="next">2</a>"""), fromCache = true)
            stubHtml("$ORIGIN/?page=2", listing("""<a href="/?page=1" rel="prev">1</a>"""))
        }
        val plugin = XxCosplaySitePlugin(http)
        val home = plugin.feedSource.loadHome()
        val first = requireNotNull(home.primaryFeedPage)
        val item = first.items.single()
        assertEquals(SiteId.XXCOSPLAY, item.siteId)
        assertEquals(MediaKind.PHOTO, item.kind)
        assertEquals(ALBUM, item.url)
        assertEquals("Forest & Light", item.title)
        assertEquals(FIRST_IMAGE, item.coverUrl)
        assertEquals(2, item.pageCount)
        assertEquals("含视频", item.extra["badge"])
        assertEquals(0.75f, requireNotNull(item.coverAspectRatio), 0.001f)
        assertEquals(first.items, home.heroItems)
        assertTrue(home.fromCache)
        assertEquals(2, first.nextPage)
        assertEquals(2, first.totalPages)

        val last = plugin.loadFeed(FeedRequest(plugin.id, page = 2))
        assertFalse(last.hasMore)
        assertEquals(2, last.totalPages)
        assertEquals(listOf("$ORIGIN/", "$ORIGIN/?page=2"), http.recordedRequests.map { it.url })
    }

    @Test
    fun searchEncodesQueryAndAcceptsKnownEmptyMarkup() = runTest {
        val search = "$ORIGIN/search?q=Forest+%26+%E6%98%9F&page=2"
        val http = FakeHttpClientAdapter().apply {
            stubHtml(search, listing("""
                <a href="/search?q=Forest+%26+%E6%98%9F&amp;page=3" rel="next">3</a>
                <a href="/search?q=unrelated&amp;page=90">90</a>
            """))
            stubHtml("$ORIGIN/search?q=missing", "<main><p>No results found.</p></main>")
        }
        val plugin = XxCosplaySitePlugin(http)
        val page = plugin.search(FeedRequest(plugin.id, query = "  Forest & 星 ", page = 2))
        assertEquals(ALBUM, page.items.single().url)
        assertEquals(3, page.nextPage)
        assertEquals(3, page.totalPages)
        val empty = plugin.search(FeedRequest(plugin.id, query = "missing"))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertEquals(listOf(search, "$ORIGIN/search?q=missing"), http.recordedRequests.map { it.url })
        // Scopes the keyword endpoint cannot filter are rejected before any request.
        val scoped = runCatching { plugin.search(FeedRequest(plugin.id, query = "forest", scope = SearchScope.TAG)) }
        assertTrue(scoped.exceptionOrNull() is SiteException.Unsupported)
        assertEquals(2, http.recordedRequests.size)
    }

    @Test
    fun albumUsesOnlyLightboxPhotosAndResolvesReaderPages() = runTest {
        val http = FakeHttpClientAdapter().apply { stubHtml(ALBUM, DETAIL) }
        val plugin = XxCosplaySitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("$ALBUM?tracking=1")
        assertEquals(2, detail.pageCount)
        assertEquals(2, detail.item.pageCount)
        assertEquals(FIRST_IMAGE, detail.item.coverUrl)
        assertEquals("A fictional forest portrait session.", detail.description)
        assertEquals("$ORIGIN/artists/luna", detail.authors.single().url)
        assertEquals("$ORIGIN/tags/forest", detail.tags.single().url)
        assertEquals("$ORIGIN/albums/river-walk", detail.related.single().url)
        val embedded = detail.embeddedVideos.single()
        assertEquals(MediaKind.VIDEO, embedded.kind)
        assertEquals("$ALBUM#video-1", embedded.url)
        assertEquals("$MEDIA/poster.webp", embedded.coverUrl)
        assertEquals(listOf(FIRST_IMAGE, SECOND_IMAGE), detail.pages.map { it.imageUrl })
        assertEquals(listOf(1, 2), detail.pages.map { it.index })
        assertEquals(600, detail.pages[0].width)
        assertNull(detail.pages[0].thumbUrl)
        assertEquals("$ALBUM#2-1-1", detail.pages[1].pageUrl)

        val page = detail.pages[1]
        assertEquals(page, plugin.loadGalleryPage(detail, 2, forceReload = false))
        assertEquals(page, plugin.resolvePageImage(page.pageUrl, preferOriginal = true, forceReload = false))
        assertEquals(1, http.recordedRequests.size)
        val restarted = XxCosplaySitePlugin(http)
        assertEquals(page, restarted.resolvePageImage(page.pageUrl, preferOriginal = false, forceReload = false))
        assertEquals(page, restarted.loadGalleryPage(detail, 2, forceReload = true))
        assertEquals(List(3) { ALBUM }, http.recordedRequests.map { it.url })
        assertTrue(http.recordedRequests.all { it.kind == SiteRequestKind.PAGE })
        assertFalse(http.recordedRequests.last().allowCache)
    }

    @Test
    fun redirectedDetailMustIdentifyTheRequestedAlbumBeforeCaching() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml(ALBUM, DETAIL, finalUrl = "$ORIGIN/albums/river-walk")
        }
        val plugin = XxCosplaySitePlugin(http)
        val failure = runCatching { plugin.loadGalleryDetail(ALBUM) }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)

        http.stubHtml(ALBUM, DETAIL, finalUrl = "https://www.xxcosplay.com/albums/forest-light/?ref=fixture")
        val page = plugin.resolvePageImage("$ALBUM#2-1-1", preferOriginal = true, forceReload = false)
        assertEquals(SECOND_IMAGE, page.imageUrl)
        assertEquals(listOf(ALBUM, ALBUM), http.recordedRequests.map { it.url })
    }

    @Test
    fun directoryRowsRouteToArtistAndTagAlbumListings() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$ORIGIN/artists?page=2", """
                <main><article>
                  <a href="/artists/shortcut">Popular artist shortcut</a>
                  <div><a class="break-inside-avoid" href="/artists/luna">
                    <div class="skeleton"><img src="$FIRST_IMAGE" alt="Luna"></div>
                    <div><span>9 albums</span></div><div><p>Luna</p></div>
                  </a></div>
                </article></main>
            """)
            stubHtml("$ORIGIN/tags", """
                <main><article><div class="grid">
                  <a href="/tags/forest"><p>Forest</p><p>2 albums</p></a>
                </div></article></main>
            """)
            stubHtml("$ORIGIN/artists/luna?page=3", listing())
            stubHtml("$ORIGIN/tags/forest", listing())
        }
        val plugin = XxCosplaySitePlugin(http)
        val artist = plugin.directorySource.loadDirectory("artists", page = 2).single()
        val tag = plugin.directorySource.loadDirectory("tags", query = "fore").single()
        assertEquals(SearchScope.AUTHOR, artist.kind)
        assertEquals(9, artist.itemCount)
        assertEquals(FIRST_IMAGE, artist.coverUrl)
        assertEquals(SearchScope.TAG, tag.kind)
        assertEquals(2, tag.itemCount)
        val artistFeed = plugin.linkResolver.resolve("${artist.url}?page=3") as ResolvedLink.Feed
        val tagFeed = plugin.linkResolver.resolve(tag.url) as ResolvedLink.Feed
        assertEquals("luna", artistFeed.request.category)
        assertEquals("forest", tagFeed.request.category)
        assertEquals(ALBUM, plugin.loadFeed(artistFeed.request).items.single().url)
        assertEquals(ALBUM, plugin.loadFeed(tagFeed.request).items.single().url)
        val directory = plugin.linkResolver.resolve("$ORIGIN/tags?page=2") as ResolvedLink.Directory
        assertEquals("tags", directory.section)
        assertEquals("$ORIGIN/tags?page=2", directory.canonicalUrl)
    }

    @Test
    fun linksResolveOnlySitePagesAndPreserveReaderIndex() {
        val links = XxCosplaySitePlugin(FakeHttpClientAdapter()).linkResolver
        val album = links.resolve("$ALBUM/?ref=gallery#2-1-1") as ResolvedLink.Gallery
        assertEquals(2, album.pageIndex)
        assertEquals(ALBUM, album.canonicalUrl)
        val video = links.resolve("$ALBUM#video-2") as ResolvedLink.Video
        assertEquals("$ALBUM#video-2", video.canonicalUrl)
        assertEquals("$ALBUM#video-2", links.canonicalize("$ALBUM#video-2"))
        assertEquals("$ORIGIN/search?q=Forest+Light&page=3", links.canonicalize("$ORIGIN/search?q=Forest%20Light&page=3"))
        assertNull(links.resolve("$ORIGIN/albums/forest%2Flight"))
        assertNull(links.resolve("https://example.invalid/albums/forest-light"))
        assertNull(links.resolve("https://xxcosplay.com:8443/albums/forest-light"))
        assertNull(links.resolve(FIRST_IMAGE))
    }

    @Test
    fun videoSourceResolvesInlineAlbumClipWithCdNReferer() = runTest {
        val http = FakeHttpClientAdapter().apply { stubHtml(ALBUM, DETAIL) }
        val plugin = XxCosplaySitePlugin(http)

        val detail = plugin.videoSource.loadVideoDetail("$ALBUM#video-1")

        assertEquals(MediaKind.VIDEO, detail.item.kind)
        assertEquals("$ALBUM#video-1", detail.item.url)
        assertEquals("Forest & Light", detail.item.title)
        assertEquals("$MEDIA/poster.webp", detail.item.coverUrl)
        val stream = detail.streams.single()
        assertEquals("$MEDIA/clip.mp4", stream.url)
        assertFalse(stream.isHls)
        assertEquals("video/mp4", stream.mimeTypeHint)
        assertEquals("$ORIGIN/", stream.headers["Referer"])
    }

    @Test
    fun videoSourceReadsLiveVideoPlayerSourceAttribute() = runTest {
        val liveAlbum = "$ORIGIN/albums/player-fixture"
        val http = FakeHttpClientAdapter().apply { stubHtml(liveAlbum, PLAYER_DETAIL) }
        val plugin = XxCosplaySitePlugin(http)

        val detail = plugin.videoSource.loadVideoDetail("$liveAlbum#video-1")

        val stream = detail.streams.single()
        assertEquals("$MEDIA/video_0001/playlist.m3u8", stream.url)
        assertTrue(stream.isHls)
        assertEquals("application/vnd.apple.mpegurl", stream.mimeTypeHint)
        assertEquals("$MEDIA/video_0001/poster.webp", detail.item.coverUrl)
    }

    @Test
    fun videoOnlyAlbumDetailKeepsVideosWithoutPhotos() = runTest {
        val http = FakeHttpClientAdapter().apply { stubHtml(ALBUM, VIDEO_ONLY_DETAIL) }
        val plugin = XxCosplaySitePlugin(http)

        val detail = plugin.gallerySource.loadGalleryDetail(ALBUM)

        assertEquals(0, detail.pageCount)
        assertTrue(detail.pages.isEmpty())
        assertEquals(1, detail.embeddedVideos.size)
        assertEquals("$ALBUM#video-1", detail.embeddedVideos.single().url)
        assertNull(detail.item.pageCount)
    }

    @Test
    fun blockedAndMissingPagesSurfaceTheirHttpErrors() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$ORIGIN/", "<title>Just a moment...</title>", code = 403)
            stubHtml(ALBUM, "", code = 404)
        }
        val plugin = XxCosplaySitePlugin(http)
        val forbidden = runCatching { plugin.feedSource.loadHome() }.exceptionOrNull() as SiteException.Forbidden
        assertTrue(forbidden.isChallenge)
        val missing = runCatching { plugin.loadGalleryDetail(ALBUM) }.exceptionOrNull()
        assertTrue(missing is SiteException.NotFound)
        assertEquals(listOf("$ORIGIN/", ALBUM), http.recordedRequests.map { it.url })
    }

    private fun listing(pager: String = "") = """
        <main>
          <h1>Sample albums</h1>
          <div class="columns-1">
            <a class="break-inside-avoid mb-4 block" href="/albums/forest-light">
              <div class="skeleton"><img src="$FIRST_IMAGE" width="600" height="800"></div>
              <div><span aria-label="2 images">2</span><span aria-label="1 videos">1</span></div>
              <div><p>Luna</p><h3>Forest &amp; Light</h3></div>
            </a>
            <a class="break-inside-avoid" href="/artists/luna"><h3>Directory noise</h3></a>
          </div>
          <nav class="pagy series-nav">$pager</nav>
        </main>
    """.trimIndent()

    private companion object {
        const val ORIGIN = "https://xxcosplay.com"
        const val ALBUM = "$ORIGIN/albums/forest-light"
        const val MEDIA = "https://media.xxcosplay.com/Fixture%20Set%20%5B2P-1MB%5D"
        const val FIRST_IMAGE = "$MEDIA/0001.webp"
        const val SECOND_IMAGE = "$MEDIA/0002.webp"
        val PLAYER_DETAIL = """
            <html><body><main><article>
              <header><h1>Player Fixture</h1></header>
              <div data-controller="lightbox">
                <div class="break-inside-avoid mb-4">
                  <div data-controller="video-player" data-video-player-src-value="$MEDIA/video_0001/playlist.m3u8" style="aspect-ratio: 404 / 720">
                    <button><img src="$MEDIA/video_0001/poster.webp" alt="Video 1" /></button>
                    <video class="hidden" playsinline></video>
                  </div>
                </div>
              </div>
            </article></main></body></html>
        """.trimIndent()

        val VIDEO_ONLY_DETAIL = """
            <html><head><meta property="og:image" content="$MEDIA/poster.webp"></head><body>
            <main><article>
              <header><h1>Clip Only</h1></header>
              <div data-controller="lightbox">
                <div><video playsinline poster="$MEDIA/poster.webp"><source src="$MEDIA/clip.mp4"></video></div>
              </div>
              <footer><div data-controller="truncate">Video only fixture.</div></footer>
            </article></main>
            </body></html>
        """.trimIndent()

        val DETAIL = """
            <html><head><meta property="og:image" content="$FIRST_IMAGE"></head><body>
            <main><article>
              <header><h1>Forest &amp; Light</h1>
                <p><a href="/artists/luna">Luna</a></p><div><a href="/tags/forest">Forest</a></div>
              </header>
              <div data-controller="lightbox">
                <div class="break-inside-avoid">
                  <a class="block cursor-zoom-in" href="$FIRST_IMAGE" data-src="$FIRST_IMAGE">
                    <img src="$FIRST_IMAGE" width="600" height="800" loading="lazy">
                  </a>
                </div>
                <div><video playsinline poster="$MEDIA/poster.webp"><source src="$MEDIA/clip.mp4"></video></div>
                <div><a href="$SECOND_IMAGE" data-src="$SECOND_IMAGE"><img src="$SECOND_IMAGE"></a></div>
                <div><a href="$SECOND_IMAGE" data-src="$SECOND_IMAGE"><img src="$SECOND_IMAGE"></a></div>
                <div><a href="https://example.invalid/photo.webp" data-src="https://example.invalid/photo.webp"></a></div>
              </div>
              <footer><div data-controller="truncate">A fictional forest portrait session.</div></footer>
              <section><h2>You Might Also Like</h2><div>
                <a class="break-inside-avoid mb-4 block" href="/albums/river-walk">
                  <img src="$MEDIA/recommendation.webp"><h3>River Walk</h3>
                </a>
              </div></section>
            </article></main>
            </body></html>
        """.trimIndent()
    }
}
