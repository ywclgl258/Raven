package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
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
        val detail = reader(script, suffix = "").loadGalleryDetail(album)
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
