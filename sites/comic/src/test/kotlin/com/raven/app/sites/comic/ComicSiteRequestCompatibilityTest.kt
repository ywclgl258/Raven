package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicSiteRequestCompatibilityTest {
    @Test
    fun comicUrlKeepsInteriorEmptySegmentsPlusAndRepeatedKeys() {
        val url = ComicUrl.requireParse("https://comic.test/a+b//c%2Fd?tag=a+b&tag=%2B&flag&=x#p+%2B")
        assertEquals(listOf("a+b", "", "c/d"), url.pathSegments)
        assertEquals("a b", url.queryParameter("tag"))
        assertEquals(listOf("a b", "+"), url.queryParameters("tag"))
        assertEquals("x", url.queryParameter(""))
        assertEquals("", url.queryParameter("flag"))
        assertEquals("p++", url.fragment)
    }

    @Test
    fun detailPagesSendSiteSpecificDocumentHeaders() = runTest {
        val http = FakeHttpClientAdapter()
        suspend fun verify(plugin: SitePlugin, path: String, language: String, userAgent: String? = null) {
            val url = plugin.descriptor.baseUrl + path
            val source = requireNotNull(plugin.gallerySource)
            val error = runCatching { source.loadGalleryDetail(url) }.exceptionOrNull()
            assertTrue(error is SiteException.NotFound)
            val request = http.recordedRequests.single()
            assertEquals(plugin.descriptor.id, request.siteId)
            assertEquals(SiteRequestKind.PAGE, request.kind)
            assertEquals(plugin.descriptor.baseUrl + "/", request.headers["Referer"])
            assertEquals("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", request.headers["Accept"])
            assertEquals(language, request.headers["Accept-Language"])
            assertEquals(userAgent, request.headers["User-Agent"])
            assertTrue(request.allowCache)
            http.recordedRequests.clear()
        }
        verify(GuazimanhuaSitePlugin(http), "/comic.php?id=88", "zh-CN,zh;q=0.9,en;q=0.8")
        verify(HipmhSitePlugin(http), "/works/m-301", "zh-TW,zh;q=0.9,en;q=0.8")
        verify(WnacgSitePlugin(http), "/photos-index-aid-555.html", "zh-CN,zh;q=0.9,en;q=0.8", SiteNetworkProfile.DESKTOP_WINDOWS_UA)
    }

    @Test
    fun eachAccountDecoratesOnlyItsOwnPinnedHostsAndRejectsItsOldEpoch() {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val copy = MangacopySitePlugin(http, store)
        val hot = RelamanhuaSitePlugin(http, store)
        val copyHost = CopyHotApiSupport.COPY_API_HOSTS.first()
        val hotHost = CopyHotApiSupport.HOTMANGA_API_HOSTS.first()
        for ((plugin, pinned, foreign) in listOf(Triple(copy, copyHost, hotHost), Triple(hot, hotHost, copyHost))) {
            val id = plugin.descriptor.id
            val auth = requireNotNull(plugin.authProvider)
            store.saveBearerToken(id, id.value)
            val request = SiteHttpRequest(url = "https://$pinned/", siteId = id, authEpoch = store.authEpoch(id))
            assertEquals(mapOf("Authorization" to "Token ${id.value}"), auth.decorateRequestHeaders(request, pinned.uppercase()))
            assertTrue(auth.decorateRequestHeaders(request, foreign).isEmpty())
            assertTrue(auth.decorateRequestHeaders(request, "$pinned.invalid").isEmpty())
            store.clearSite(id)
            assertThrows(SiteException.Cancelled::class.java) { auth.decorateRequestHeaders(request, foreign) }
        }
    }
}
