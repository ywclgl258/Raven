package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WnacgReaderTest {
    private val base = "https://www.wnacg.com"
    private val album = "$base/photos-index-aid-123.html"
    private val host = "img5.qy0.ru"
    private val page = "$host/data/12/123/1.jpg?verify=fixture"

    private fun reader(script: String, suffix: String = "-sid-456") = WnacgSitePlugin(FakeHttpClientAdapter().apply {
        onUrlText(album, """
            <h2>Sample</h2><div class="uwconn"><label>頁數：1</label></div>
            <a href="/photos-slide-aid-123$suffix.html">Read</a>
        """.trimIndent())
        onUrlText("$base/photos-item-aid-123.html", script)
    }).gallerySource

    @Test
    fun slideReaderUsesOnlyThisAlbumsPageArrayAndPreservesSignedQueryOnReload() = runTest {
        val reader = reader("""mReader.initData({"page_url":["http://$page"],"thumb":["//foreign.invalid/x.jpg"]});""")
        val first = reader.loadGalleryDetail(album).pages.single()
        assertEquals("https://$page", first.imageUrl)
        assertEquals(first.imageUrl, reader.resolvePageImage(first.pageUrl, false, true).imageUrl)
    }

    @Test
    fun simpleSlideLinkAcceptsTrailingCommaAndIgnoresJavascriptOutsideThePageArray() = runTest {
        val script = """mReader.initData({"page_url" : ["//$page", ],"other":window.getSetting(1,2)});"""
        if (RustParsers.available) assertEquals(listOf("//$page"), nativeSlideImageUrls(script))
        val detail = reader(script, suffix = "").loadGalleryDetail(album)
        assertEquals("https://$page", detail.pages.single().imageUrl)
    }

    @Test
    fun legacyReaderExtractsOnlyUrlsAndTrimsTheTerminalReminder() = runTest {
        val body = """document.writeln("var imglist = [{url: fast_img_host + \"//$page\", caption: \"1\"}, {url: \"/themes/weitu/images/bg/shoucang.jpg\"}];");"""
        if (RustParsers.available) assertEquals(listOf("//$page"), nativeLegacyImageUrls(body))
        val http = FakeHttpClientAdapter().apply {
            onUrlText(album, "<h2>Sample</h2>")
            onUrlText("$base/photos-gallery-aid-123.html", body)
        }
        val detail = WnacgSitePlugin(http).gallerySource.loadGalleryDetail(album)
        assertEquals("https://$page", detail.pages.single().imageUrl)
    }

    @Test
    fun aRelatedSlideCannotSelectTheReaderAndAnUnrelatedRedirectCannotProvidePages() = runTest {
        val http = FakeHttpClientAdapter().apply {
            onUrlText(album, """<h2>Sample</h2><a href="/photos-slide-aid-987-sid-5.html">Other</a>""")
            onUrlText("$base/photos-gallery-aid-123.html", """var imglist = [{url:"//$page"}];""",
                finalUrl = "$base/photos-gallery-aid-987.html")
        }
        val plugin = WnacgSitePlugin(http)
        assertEquals(album, plugin.linkResolver.canonicalize("$base/photos-slide-aid-123-sid-456.html"))
        val error = runCatching { plugin.gallerySource.loadGalleryDetail(album) }.exceptionOrNull()
        assertTrue(error is SiteException.ParseError)
        assertEquals(listOf(album, "$base/photos-gallery-aid-123.html"), http.recordedRequests.map { it.url })
    }

    @Test
    fun seriesUsesOnlyListedChaptersAndRefreshesTheSelectedChapter() = runTest {
        val one = "/photos-slide-aid-111-sid-123.html"
        val two = "/photos-slide-aid-222-sid-123.html"
        val body = """
            <h2>Series</h2><div class="uwconn"><label>章節：2</label></div>
            <a id="reader-btn" href="$one">Read</a>
            <div class="sr_compact">
                <a class="tagshow" data-chid="111" href="$one">第<b>一</b>章</a>
                <a class="tagshow" data-chid="111" href="$one">Duplicate</a>
                <a class="tagshow" data-chid="222" href="$two" title="第二章"></a>
                <a class="tagshow" data-chid="333" href="/photos-slide-aid-333-sid-999.html">Unrelated</a>
                <a class="tagshow" data-chid="444" href="/photos-slide-aid-555-sid-123.html">Mismatch</a>
                <a class="tagshow" data-chid="666" href="https://foreign.invalid/photos-slide-aid-666-sid-123.html">Bad</a>
            </div>
        """.trimIndent()
        val http = FakeHttpClientAdapter().apply {
            onUrlText(album, body)
            onUrlText("$base/photos-item-aid-111.html", """mReader.initData({"page_url":["//$host/a.jpg"]});""")
            onUrlText("$base/photos-item-aid-222.html", """mReader.initData({"page_url":["//$host/b.jpg"]});""")
        }
        val plugin = WnacgSitePlugin(http)
        val chapters = plugin.feedSource.loadFeed(FeedRequest(SiteId.WNACG, section = "chapters", category = "123")).items
        assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
        assertEquals(listOf("123:111", "123:222"), chapters.map { it.id })
        if (RustParsers.available) assertEquals(chapters, requireNotNull(plugin.nativeMetadata(body, album)).chapters)
        val reader = plugin.gallerySource
        val root = reader.loadGalleryDetail(album)
        assertEquals(MediaKind.SERIAL_COMIC, root.item.kind)
        assertEquals("123", root.item.id)
        assertEquals("123:111", root.item.extra["chapterMediaId"])
        assertEquals("$album#chapters", root.chaptersUrl)
        assertEquals("https://$host/a.jpg", root.pages.single().imageUrl)
        val detail = reader.loadGalleryDetail(chapters.last().url)
        assertEquals("123:222", detail.item.id)
        assertEquals("https://$host/b.jpg", detail.pages.single().imageUrl)
        assertEquals(detail.pages.single(), reader.loadGalleryPage(detail, 1, forceReload = true))
        val missing = runCatching { reader.loadGalleryDetail("$base/photos-slide-aid-333-sid-123.html") }.exceptionOrNull()
        assertTrue(missing is SiteException.ParseError)
        assertTrue(http.recordedRequests.none { "photos-gallery" in it.url || "aid-333" in it.url })
    }

    @Test
    fun refusesForeignMissingDamagedAndIncompleteSlideData() = runTest {
        val scripts = listOf(
            """{"page_url":["//foreign.invalid/x.jpg"]}""",
            """{"page_url":["//user@$page"]}""",
            """{"page_url":["//$page","//$host/data/12/123/2.jpg"]}""",
            """{"page_url":[]}""",
            """{"page_url":[false]}""",
            """{"thumb":["//$page"]}""",
            """{"page_url":["//$page"]""",
        )
        scripts.forEach { data ->
            val failure = runCatching { reader("mReader.initData($data);").loadGalleryDetail(album) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError)
        }
    }
}
