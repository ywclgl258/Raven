package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicDiscoveryTest {
    @Test
    fun sharedIdentityDoesNotGrantAccessToTheSecondSiteOrDestroyTheFirstSession() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val ex = ExhentaiSitePlugin(http, store)
        val eh = EhentaiSitePlugin(http, store)
        val grid = """<html><table class="itg"><tr><td class="glname"><a href="/g/123/abcdef1234/">Book</a></td></tr></table></html>"""
        http.onMatch({ it.url.startsWith("https://e-hentai.org/") }) { FakeHttpClientAdapter.htmlResponse(it.url, grid) }
        suspend fun denied() = suspendRunCatching { ex.feedSource.loadFeed(FeedRequest(ex.id)) }.exceptionOrNull()
        assertTrue(denied() is SiteException.AuthRequired)
        assertTrue(http.recordedRequests.isEmpty())
        val cookies = mapOf("ipb_member_id" to "7", "ipb_pass_hash" to "0123456789abcdef0123456789abcdef")
        store.saveCookies(SiteId.EHENTAI, cookies)
        for ((code, message) in listOf(403 to "未放行", 401 to "失效", 200 to "未放行")) {
            http.onMatch({ it.url.startsWith("https://exhentai.org/") }) {
                FakeHttpClientAdapter.htmlResponse(it.url, if (code == 200) "" else grid, code)
            }
            val error = denied()
            assertTrue("Wrong ExHentai status for $code", error is SiteException.AuthRequired && message in error.message)
            assertEquals("123", eh.feedSource.loadFeed(FeedRequest(eh.id)).items.single().id)
        }
        http.onMatch({ it.url.startsWith("https://exhentai.org/") }) { throw SiteException.Network("offline") }
        val networkError = suspendRunCatching { ex.authProvider.importCookies(cookies) }.exceptionOrNull()
        assertTrue(networkError is SiteException.Network)
        assertTrue(eh.authProvider.currentAuthState().isAuthenticated)
        ex.authProvider.logout()
        assertFalse(eh.authProvider.currentAuthState().isAuthenticated)
        assertFalse(ex.authProvider.currentAuthState().isAuthenticated)
    }

    @Test
    fun hitomiExplainsTheYearFallbackAndRetainsTheRequestedLanguageOnRetry() = runTest {
        val http = FakeHttpClientAdapter()
        val cdn = HitomiSitePlugin.CDN_BASE
        http.onUrlText("$cdn/gg.js", sampleGgJs)
        http.onBinaryWithRange("$cdn/index-chinese.nozomi", packBigEndianInts(listOf(101)))
        for (id in 101..103) http.onUrlText("$cdn/galleries/$id.js", galleryJs(id))
        val today = "$cdn/popular/today-chinese.nozomi"
        http.onUrlText(today, "", code = 503)
        http.onBinaryWithRange("$cdn/popular/year-chinese.nozomi", packBigEndianInts(listOf(102)))
        val source = HitomiSitePlugin(http).feedSource
        suspend fun ranking() = source.loadHome(ComicLanguage.CHINESE).sections.single()
        val year = ranking()
        assertEquals("popular", year.seeAllRequest?.section)
        assertEquals(ComicLanguage.CHINESE, year.seeAllRequest?.language)
        assertEquals("年度热门", year.title)
        assertTrue("日榜暂不可用" in year.subtitle)
        http.onUrlText(today, "", code = 416)
        assertTrue("日榜暂无" in ranking().subtitle)
        http.onBinaryWithRange(today, packBigEndianInts(listOf(103)))
        val recovered = ranking()
        assertEquals("popular_today", recovered.seeAllRequest?.section)
        assertEquals("103", recovered.items.single().id)
        assertTrue(recovered.subtitle.isEmpty())
    }

    @Test
    fun wnacgRetriesOnlyTheMissingLanguageAndKeepsDifferentEditionsWithTheSameTitle() = runTest {
        val http = FakeHttpClientAdapter()
        val base = "https://www.wnacg.com/albums-index-page-"
        http.onUrlText("${base}1-cate-1.html", wnacgFeedHtml(listOf(33 to "Shared", 31 to "Title")))
        http.onUrlText(
            "${base}1-cate-12.html",
            wnacgFeedHtml(listOf(33 to "Shared", 32 to "Title"), "/albums-index-page-2-cate-12.html"),
        )
        val second = "${base}2-cate-12.html"
        http.onUrlText(second, "", code = 504)
        val request = FeedRequest(SiteId.WNACG, category = "5", language = ComicLanguage.CHINESE_AND_JAPANESE)
        val source = WnacgSitePlugin(http).feedSource
        val partial = source.loadFeed(request)
        assertEquals(listOf("33", "32", "31"), partial.items.map { it.id })
        assertTrue("日语" in partial.title.orEmpty())
        assertTrue(partial.hasMore)
        assertEquals(setOf("中文", "日语"), partial.items.map { it.language }.toSet())
        http.onUrlText(second, wnacgFeedHtml(listOf(31 to "Title", 30 to "Retry")))
        val before = http.recordedRequests.size
        val recovered = source.loadFeed(request.copy(cursor = requireNotNull(partial.nextCursor), page = 2))
        assertEquals(listOf("30"), recovered.items.map { it.id })
        assertEquals(listOf(second), http.recordedRequests.drop(before).map { it.url })
        assertFalse(recovered.hasMore)
    }

    @Test
    fun jmResolvesTheNativeChapterAcrossMirrorsAndReturnsTheDirectoryIfItDisappears() = runTest {
        val http = FakeHttpClientAdapter()
        val host = "https://jmcomic-zzz.one"
        val book = "$host/album/500001"
        val chapter = "$host/photo/500011#album=500001"
        http.onUrlText(book, jmAlbumHtml())
        http.onUrlText("$host/photo/500011", jmChapterHtml(500011))
        val plugin = JmcomicSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail(chapter.replace("jmcomic-zzz.one", "18comic.ink"))
        assertEquals("chapter-500011", detail.item.id)
        assertEquals("500001", detail.item.extra["comicId"])
        assertEquals(MediaKind.SERIAL_COMIC, detail.item.kind)
        assertEquals(chapter, detail.item.url)
        assertEquals("$book#chapters", detail.chaptersUrl)
        http.onUrlText(book, jmAlbumHtml().replace("500011", "500010"))
        val missing = plugin.gallerySource.loadGalleryDetail(chapter)
        assertEquals("500001", missing.item.id)
        assertEquals("chapter-500011", missing.item.extra["missingChapterId"])
        assertTrue(missing.pages.isEmpty())
        assertFalse(http.recordedRequests.any { it.allowCookies || '#' in it.url || it.url.endsWith("photo/500010") })
    }

    @Test
    fun gatedListingRequiresLiveAccessAndDropsResponsesCompletedAfterLogout() = runTest {
        val store = InMemorySiteSessionStore()
        store.saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "7", "ipb_pass_hash" to "0123456789abcdef0123"))
        val http = FakeHttpClientAdapter { request ->
            store.clearSite(SiteId.EHENTAI)
            FakeHttpClientAdapter.htmlResponse(
                request.url,
                """<html><table class="itg"><tr><td class="glname"><a href="/g/123/abcdef1234/">Private</a></td></tr></table></html>""",
            )
        }
        val ex = ExhentaiSitePlugin(http, store)
        val failure = suspendRunCatching { ex.feedSource.loadHome() }.exceptionOrNull()
        assertFalse(http.recordedRequests.single().allowCache)
        assertTrue(failure is SiteException.Cancelled)
    }

    @Test
    fun accountSwitchDuringCookieVerificationCannotRestoreAnOlderLoginOrReusePreviews() = runTest {
        val store = InMemorySiteSessionStore()
        val candidate = mapOf("ipb_member_id" to "7", "ipb_pass_hash" to "0123456789abcdef0123")
        val newer = candidate + ("ipb_member_id" to "8")
        val http = FakeHttpClientAdapter { request ->
            store.replaceCookies(SiteId.EHENTAI, newer)
            FakeHttpClientAdapter.htmlResponse(
                request.url,
                """<html><table class="itg"><tr><td class="glname"><a href="/g/123/abcdef1234/">Private</a></td></tr></table></html>""",
            )
        }
        val ex = EhSharedEngine(ExhentaiSitePlugin(http, store).descriptor, http, store, requiresAuthGate = true)
        val gallery = "https://exhentai.org/g/123/abcdef1234/"
        val key = ex.previewCacheKey(gallery, 1)
        val failure = suspendRunCatching { ex.importCookies(candidate) }.exceptionOrNull()
        assertTrue(failure is SiteException.Cancelled)
        assertEquals(newer, store.getCookies(SiteId.EHENTAI))
        assertFalse(key == ex.previewCacheKey(gallery, 1))
    }
}
