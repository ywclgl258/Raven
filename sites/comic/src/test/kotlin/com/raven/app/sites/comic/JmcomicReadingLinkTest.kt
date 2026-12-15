package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JmcomicReadingLinkTest {
    private val plugin = JmcomicSitePlugin(FakeHttpClientAdapter())

    private fun album(href: String, aid: String = "123", other: String = "") = plugin.parseAlbum(
        Jsoup.parse(
            """
            <h1 id="book-name">Sample</h1>
            <div class="read-block"><div class="reading dropdown-toggle" data-aid="$aid"></div></div>
            <div class="timeline-ft"><a href="/photo/123"></a></div>
            <div class="thumb-overlay"><a href="$href"></a></div>
            $other
            """.trimIndent(),
            "https://jmcomic-zzz.one/album/123",
        ),
        "123",
    )

    @Test
    fun readingMenuUsesMatchingCoverLinkOnlyWhenThereIsNoExplicitChapter() {
        assertEquals("123", album("/photo/123/").readingId)
        assertEquals("321", album("/photo/123/", other = """<a class="reading" href="/photo/321"></a>""").readingId)
    }

    @Test
    fun loginRedirectStopsBeforeFollowingTheLinkOrTryingOtherMirrors() = runTest {
        val photo = "https://jmcomic-zzz.one/photo/123"
        val http = FakeHttpClientAdapter().apply {
            onUrlText(photo, "", code = 301, headers = mapOf("Location" to listOf("/login")))
        }
        val source = JmcomicSitePlugin(http).gallerySource
        val failure = runCatching { source.loadGalleryDetail(photo) }.exceptionOrNull()
        assertEquals(SiteException.AuthRequired::class.java, failure?.javaClass)
        assertEquals(listOf(photo), http.recordedRequests.map { it.url }.dropWhile { it.endsWith("/albums?o=mr") })
    }

    @Test
    fun timelineForeignHostUnrelatedCoverAndWrongMenuDoNotEstablishAChapter() {
        listOf("/photo/888", "https://foreign.invalid/photo/123", "/album/123").forEach {
            assertThrows(SiteException.ParseError::class.java) { album(it) }
        }
        assertThrows(SiteException.ParseError::class.java) { album("/photo/123", aid = "888") }
    }
}
