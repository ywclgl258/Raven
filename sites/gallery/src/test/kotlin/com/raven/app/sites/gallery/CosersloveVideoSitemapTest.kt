package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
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
            FeedRequest(siteId = SiteId.COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1),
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

        val first = plugin.loadFeed(FeedRequest(siteId = SiteId.COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1))
        val second = plugin.loadFeed(FeedRequest(siteId = SiteId.COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 2))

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
            FeedRequest(siteId = SiteId.COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 97),
        )

        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
        assertEquals(null, page.nextPage)
    }

    @Test
    fun `sitemap failure falls back to the paged channel`() = runBlocking {
        val page = plugin(sitemapBody = null).loadFeed(
            FeedRequest(siteId = SiteId.COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1),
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
        assertTrue(detail.item.url.endsWith("/master.m3u8"))
        assertEquals(1, detail.streams.size)
        val hls = detail.streams.single()
        assertTrue(hls.isHls)
        assertEquals("application/vnd.apple.mpegurl", hls.mimeTypeHint)
        assertTrue(hls.url.endsWith("/master.m3u8"))
    }

    @Test
    fun `video feed cards carry the playable HLS url and VIDEO kind`() = runBlocking {
        block("55555555-5555-5555-8555-555555555555", "Card")
        val page = plugin(sitemap(entries)).loadFeed(
            FeedRequest(siteId = SiteId.COSERSLOVE, section = COSERSLOVE_VIDEO_SECTION, page = 1),
        )

        val card = page.items.single()
        assertEquals(MediaKind.VIDEO, card.kind)
        assertTrue(card.url.endsWith("/master.m3u8"))
    }
}
