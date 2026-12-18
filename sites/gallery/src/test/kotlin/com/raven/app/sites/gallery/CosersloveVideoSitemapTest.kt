package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.flow.single
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The videos channel is driven by the challenge-free `videos.xml` sitemap, which holds all 2,318
 * works; the paged channel only reaches 1,018 of them. Pages past the end must return an empty page
 * rather than the channel's 404, and a failed sitemap fetch must fall back to the channel HTML.
 */
class CosersloveVideoSitemapTest {

    private fun block(id: String, title: String, lang: String = "") {
        val prefix = if (lang.isBlank()) "" else "/" + lang
        entries += """
            <url>
              <loc>https://coserslove.com$prefix/video/$id</loc>
              <lastmod>2026-12-05T15:55:42.418Z</lastmod>
              <video:video>
                <video:thumbnail_loc>https://img.coserslove.com/pic/718aa37c-0f38-57f4-9b59-7ac6fe9406c9/6d85b78f-9228-5863-b084-e4863fab9cee/md.avif</video:thumbnail_loc>
                <video:title>$title</video:title>
                <video:description>desc</video:description>
                <video:content_loc>https://img.coserslove.com/videos/$id/abc/master.m3u8</video:content_loc>
              </video:video>
            </url>
        """.trimIndent()
    }

    private val entries = mutableListOf<String>()

    private fun sitemap(body: List<String>): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\" " +
            "xmlns:video=\"http://www.google.com/schemas/sitemap-video/1.1\">" +
            body.joinToString("") + "</urlset>"

    private fun plugin(sitemapBody: String?): CosersloveSitePlugin =
        CosersloveSitePlugin(
            object : HttpClientAdapter {
                override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                    if (request.url == COSERSLOVE_VIDEOS_SITEMAP_URL) {
                        return if (sitemapBody == null) {
                            SiteHttpResponse(503, request.url, body = "unavailable".toByteArray())
                        } else {
                            SiteHttpResponse(200, request.url, body = sitemapBody.toByteArray(Charsets.UTF_8))
                        }
                    }
                    // channel HTML fallback: one video card + a next link
                    val html = """
                        <article class="masonry-item">
                          <a href="/video/8f96b3f3-4057-5a2d-b180-f6c892b9c181">
                            <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/b33d3a2e-df1d-556c-a396-8db37397ae04/md.avif" alt="Channel Card">
                          </a>
                        </article>
                        <a rel="next" href="/albums/with-video/page/2">next</a>
                    """.trimIndent()
                    return SiteHttpResponse(200, request.url, body = html.toByteArray(Charsets.UTF_8))
                }
            },
        )

    @Test
    fun `sitemap keeps only exact-origin entries so each video counts once`() = runBlocking {
        block("11111111-1111-5111-8111-111111111111", "A")
        block("11111111-1111-5111-8111-111111111111", "A", lang = "en")
        block("11111111-1111-5111-8111-111111111111", "A", lang = "ja")
        block("22222222-2222-5222-8222-222222222222", "B")

        val page = plugin(sitemap(entries)).loadFeed(
            FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1),
        )

        assertEquals(2, page.items.size)
        assertEquals("A", page.items.first().title)
    }

    @Test
    fun `feed pages slice the sitemap in 24s and stop without 404`() = runBlocking {
        repeat(30) { index ->
            block("33333333-3333-5333-8333-" + index.toString().padStart(12, '0'), "T" + index)
        }
        val plugin = plugin(sitemap(entries))

        val first = plugin.loadFeed(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1))
        val second = plugin.loadFeed(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 2))

        assertEquals(24, first.items.size)
        assertTrue(first.hasMore)
        assertEquals(2, first.nextPage)
        assertEquals(6, second.items.size)
        assertFalse(second.hasMore)
        assertEquals(null, second.nextPage)
    }

    @Test
    fun `page past the end returns an empty page instead of 404`() = runBlocking {
        block("44444444-4444-5444-8444-444444444444", "Only")
        val page = plugin(sitemap(entries)).loadFeed(
            FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 97),
        )

        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
        assertEquals(null, page.nextPage)
    }

    @Test
    fun `sitemap failure falls back to the paged channel`() = runBlocking {
        val page = plugin(sitemapBody = null).loadFeed(
            FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1),
        )

        assertEquals(1, page.items.size)
        assertEquals("Channel Card", page.items.single().title)
        assertTrue(page.hasMore)
    }

    @Test
    fun `video detail plays the challenge-free HLS master playlist`() = runBlocking {
        val videoId = "11111111-1111-5111-8111-111111111111"
        block(videoId, "Playable")
        val plugin = plugin(sitemap(entries))

        val detail = plugin.videoSource.loadVideoDetail("https://coserslove.com/video/" + videoId)

        assertEquals(MediaKind.VIDEO, detail.item.kind)
        assertEquals("$COSERSLOVE_BASE_URL/video/$videoId", detail.item.url)
        assertEquals(1, detail.streams.size)
        val hls = detail.streams.single()
        assertTrue(hls.isHls)
        assertEquals("application/vnd.apple.mpegurl", hls.mimeTypeHint)
        assertTrue(hls.url.endsWith("/master.m3u8"))
    }

    @Test
    fun `video feed cards carry the work url and VIDEO kind`() = runBlocking {
        block("55555555-5555-5555-8555-555555555555", "Card")
        val page = plugin(sitemap(entries)).loadFeed(
            FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1),
        )

        val card = page.items.single()
        assertEquals(MediaKind.VIDEO, card.kind)
        assertEquals("$COSERSLOVE_BASE_URL/video/${card.id}", card.url)
    }

    private val video = "11111111-1111-5111-8111-111111111111"
    private val other = "22222222-2222-5222-8222-222222222222"
    private val canonical = "$COSERSLOVE_BASE_URL/video/$video"
    private val playlist = "https://img.coserslove.com/videos/$video/abc/master.m3u8"
    private val request = FeedRequest(SiteId.RETIRED_COSERSLOVE, section = "videos")

    @Test fun shortcutAndLegacyUrlsReopenOnlyThePublishedStream() = runBlocking {
        block(video, "Playable")
        val site = plugin(sitemap(entries))
        val item = site.loadFeed(request.copy(category = "videos", mediaKind = MediaKind.VIDEO)).items.single()
        assertEquals(canonical, item.url)
        assertEquals(video, (site.resolve(canonical) as ResolvedLink.Video).id)
        assertEquals(canonical, site.canonicalize("$canonical/"))
        for (url in listOf(item.url, playlist.replace("/abc/", "/old/"))) {
            val detail = site.videoSource.playbackDetails(url).single()
            assertEquals(item, detail.item)
            assertEquals(playlist, detail.streams.single().url)
        }
        assertEquals(null, site.resolve(playlist))
    }

    @Test fun invalidCategoryPairsAndUntrustedPlaybackUrlsAreRejected() = runBlocking {
        block(video, "Playable")
        val site = plugin(sitemap(entries))
        for (bad in listOf(request.copy(category = "other"), request.copy(section = "latest", category = "videos"))) {
            assertTrue(runCatching { site.loadFeed(bad) }.exceptionOrNull() is SiteException.Unsupported)
        }
        for (bad in listOf(
            canonical.replace("https:", "http:"), canonical.replace("coserslove.com", "evil.test"),
            canonical.replace("coserslove.com", "user@coserslove.com"), playlist.replace("img.", "evil."),
            playlist.replace("/abc/", "/../"), playlist.replace("/abc/", "/a/b/"), playlist + "?url=unsafe",
        )) {
            assertTrue(bad, runCatching { site.videoSource.loadVideoDetail(bad) }.exceptionOrNull() is SiteException.ParseError)
        }
    }

    @Test fun sharedPublishedPlaylistsAreValidForBothWorksButNotAnIdentity() = runBlocking {
        block(video, "First")
        block(other, "Second")
        val shared = playlist.replace("/abc/", "/first/second/")
        val xml = sitemap(entries).replace(playlist, shared).replace(playlist.replace(video, other), shared)
        val source = plugin(xml)
        val cards = source.loadFeed(request).items
        assertEquals(listOf(video, other), cards.map { it.id })
        for (card in cards) {
            val detail = source.videoSource.playbackDetails(card.url).single()
            assertEquals(card, detail.item)
            assertEquals(shared, detail.streams.single().url)
        }
        assertTrue(runCatching { source.videoSource.loadVideoDetail(shared) }.exceptionOrNull() is SiteException.ParseError)
    }

    @Test fun largePublicIndexRequestsHaveAnAnonymousBoundedDownloadBudget() = runBlocking {
        val site = CosersloveSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertTrue((request.timeoutMs ?: 0L) > 32_000L)
                assertTrue((request.maxResponseBytes ?: 0L) >= 5_583_409L)
                assertFalse(request.allowCookies || request.followRedirects)
                return SiteHttpResponse(200, request.url, body = sitemap(emptyList()).toByteArray())
            }
        })
        assertTrue(site.loadFeed(request).items.isEmpty())
    }

    @Test fun damagedEntryCannotBorrowAnotherWorkOrSupplyAForeignPlaylist() = runBlocking {
        block(video, "Broken")
        block(other, "Actual &amp; Safe")
        for (bad in listOf("", playlist.replace("abc", ".."), playlist.replace("img.", "evil."))) {
            val xml = sitemap(listOf(entries.first().replace(playlist, bad), entries.last(), entries.last()))
            val item = plugin(xml).loadFeed(request).items.single()
            assertEquals(other, item.id)
            assertEquals("Actual & Safe", item.title)
        }
    }

    private fun responding(reply: (String) -> Pair<Int, String>) = CosersloveSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val (status, body) = reply(request.url)
            return SiteHttpResponse(status, request.url, body = body.toByteArray())
        }
    })

    @Test fun genuineEmptyIsTerminalAndCorruptionDoesNotPoisonRetry() = runBlocking {
        val empty = plugin(sitemap(emptyList())).loadFeed(request)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        block(video, "Recovered")
        for (bad in listOf("broken", "<urlset>", sitemap(listOf("<url/>")), sitemap(entries).dropLast(2))) {
            var body = bad
            val site = responding { url ->
                assertEquals(COSERSLOVE_VIDEOS_SITEMAP_URL, url)
                200 to body
            }
            assertTrue(runCatching { site.loadFeed(request) }.exceptionOrNull() is SiteException.ParseError)
            body = sitemap(entries)
            assertEquals(video, site.loadFeed(request).items.single().id)
        }
    }

    @Test fun challengesAndBrokenFallbackAreNotEmptySuccesses() = runBlocking {
        for (code in listOf(200, 403, 503)) {
            val site = responding { url ->
                assertEquals(COSERSLOVE_VIDEOS_SITEMAP_URL, url)
                code to "<title>Just a moment...</title>"
            }
            val error = runCatching { site.loadFeed(request) }.exceptionOrNull()
            assertTrue(error is SiteException.Forbidden && error.isChallenge)
        }
        val broken = responding { if (it.endsWith(".xml")) 503 to "down" else 200 to "bad" }
        assertTrue(runCatching { broken.loadFeed(request) }.exceptionOrNull() is SiteException.ParseError)
        val offline = responding { throw SiteException.Network("offline") }
        assertTrue(runCatching { offline.loadFeed(request) }.exceptionOrNull() is SiteException.Network)
    }

    @Test fun fallbackPagesRemainAlbumsWhenNetworkRecovers() = runBlocking {
        var maps = 0
        block(video, "Recovered")
        val site = responding { url ->
            if (url.endsWith(".xml")) {
                if (++maps == 1) throw SiteException.Network("offline")
                200 to sitemap(entries)
            } else {
                val album = if (url.endsWith("/page/2")) other else video
                val image = CosersloveParsers.imageUrl(album, video, "md")
                200 to """<article class="masonry-item"><a href="/video/$other"><img src="$image" alt="Work"></a></article>
                    <a rel="next" href="/albums/with-video/page/2">Next</a>"""
            }
        }
        val first = site.loadFeed(request)
        val second = site.loadFeed(request.copy(page = requireNotNull(first.nextPage), cursor = first.nextCursor))
        assertEquals(1, maps)
        assertEquals(other, second.items.single().id)
        assertEquals(MediaKind.PHOTO, second.items.single().kind)
        assertEquals("含视频", second.items.single().extra["badge"])
        assertEquals(MediaKind.VIDEO, site.loadFeed(request).items.single().kind)
    }
}
