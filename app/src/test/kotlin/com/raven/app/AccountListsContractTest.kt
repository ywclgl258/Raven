package com.raven.app

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.AccountReadPlugin
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.sites.audio.Asmr100SitePlugin
import com.raven.app.sites.comic.MangacopySitePlugin
import com.raven.app.sites.comic.RelamanhuaSitePlugin
import com.raven.app.sites.novel.CopynovelSitePlugin
import com.raven.app.sites.video.IwaraSitePlugin
import com.raven.app.sites.video.R34vSitePlugin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountListsContractTest {
    private val store = InMemorySiteSessionStore()
    private val calls = mutableListOf<SiteHttpRequest>()
    private var response: (SiteHttpRequest) -> SiteHttpResponse = { error("No request expected") }
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            calls += request
            assertEquals(SiteHttpMethod.GET, request.method)
            assertFalse(request.allowCache)
            assertEquals(store.authEpoch(requireNotNull(request.siteId)), request.authEpoch)
            return response(request)
        }
    }

    private fun reply(body: String, code: Int = 200) {
        response = { SiteHttpResponse(code, it.url, body = body.toByteArray()) }
    }

    private suspend fun SitePlugin.page(section: String, page: Int = 1) =
        requireNotNull(feedSource).loadFeed(FeedRequest(id, section = section, page = page))

    @Test fun delayedLoginAndLogoutCannotReplaceASharedAccount() = runTest {
        val transport = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                store.saveBearerToken(requireNotNull(request.siteId), "new", "New")
                val body = """{"code":200,"results":{"token":"stale","nickname":"Old"}}"""
                return SiteHttpResponse(200, request.url, body = body.toByteArray())
            }
        }
        val plugins = listOf(
            MangacopySitePlugin(transport, store), CopynovelSitePlugin(transport, store), RelamanhuaSitePlugin(transport, store),
        )
        for (plugin in plugins) {
            val provider = plugin.authProvider
            val login = runCatching { provider.loginWithCredentials("old", "fixture") }
            assertTrue(login.exceptionOrNull() is SiteException.Cancelled)
            assertEquals("New", provider.currentAuthState().username)
            store.saveBearerToken(plugin.id, "old", "Old")
            assertTrue(runCatching { provider.logout() }.exceptionOrNull() is SiteException.Cancelled)
            assertEquals("New", provider.currentAuthState().username)
        }
    }

    @Test fun privateReadsRejectRedirectsAndCachedOrChallengedErrors() = runTest {
        val plugin = MangacopySitePlugin(http, store)
        store.saveBearerToken(plugin.id, "active")
        val invalid = listOf<(SiteHttpRequest) -> SiteHttpResponse>(
            { SiteHttpResponse(401, "https://example.org/") },
            { SiteHttpResponse(401, it.url, fromCache = true) },
            { SiteHttpResponse(401, it.url, headers = mapOf("cf-mitigated" to listOf("challenge"))) },
        )
        for (reply in invalid) {
            response = reply
            val failure = runCatching { plugin.page("reading-history") }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError || failure is SiteException.Forbidden)
            assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        }
        assertEquals(invalid.size, calls.size)
    }

    @Test fun memberListsNeverFallBackToGuestOrAnotherSite() = runTest {
        val cases = listOf(
            MangacopySitePlugin(http, store) to "comics",
            RelamanhuaSitePlugin(http, store) to "comics",
            CopynovelSitePlugin(http, store) to "books",
        )
        for ((plugin, kind) in cases) {
            store.clearSite(plugin.id)
            calls.clear()
            assertTrue(runCatching { plugin.page("bookshelf") }.exceptionOrNull() is SiteException.AuthRequired)
            assertTrue(calls.isEmpty())
            store.saveBearerToken(plugin.id, "fixture", "reader")
            for ((section, action) in listOf("bookshelf" to "collect", "reading-history" to "browse")) {
                val row = """{"${kind.dropLast(1)}":{"name":"Saved","path_word":"saved"}}"""
                reply("""{"code":200,"results":{"total":22,"offset":21,"list":[$row]}}""")
                val page = plugin.page(section, 2)
                assertEquals("Saved", page.items.single().title)
                assertFalse(page.hasMore)
                val call = calls.last()
                assertTrue(call.url.endsWith("/member/$action/$kind?limit=21&offset=21"))
                assertFalse(call.followRedirects)
                assertFalse(call.allowCookies)
                assertFalse(call.allowRetry)
                assertEquals(plugin.id, call.siteId)
                assertTrue(call.headers.values.contains("Token fixture"))
            }
            reply("""{"code":200,"results":{"total":0,"list":[]}}""")
            assertTrue(plugin.page("bookshelf").items.isEmpty())
            reply("""{"code":200,"results":{"total":1,"list":[{}]}}""")
            assertTrue(runCatching { plugin.page("bookshelf") }.exceptionOrNull() is SiteException.ParseError)
            reply("""{"code":401}""")
            assertTrue(runCatching { plugin.page("bookshelf") }.exceptionOrNull() is SiteException.AuthRequired)
            assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
            assertEquals(5, calls.size)
        }
    }

    @Test fun listeningListsRespectStatusPaginationAndStaleRejections() = runTest {
        val plugin = Asmr100SitePlugin(http, store)
        store.saveBearerToken(plugin.id, "first", "A")
        reply("""{"works":[{"id":2,"title":"Review"}],"pagination":{"currentPage":1,"pageSize":12,"totalCount":1}}""")
        assertEquals("Review", plugin.page("favourites").items.single().title)
        assertTrue(calls.last().url.endsWith("/api/review?order=updated_at&sort=desc&page=1"))
        for (tag in listOf("marked", "listening", "listened", "replay", "postponed")) {
            reply("""{"works":[{"id":1,"title":"Audio"}],"pagination":{"currentPage":1,"pageSize":12,"totalCount":13}}""")
            val result = plugin.page("progress-$tag")
            assertEquals("Audio", result.items.single().title)
            assertEquals(2, result.nextPage)
            assertTrue(calls.last().url.endsWith("page=1&filter=$tag"))
        }
        reply("""{"works":[],"pagination":{"currentPage":1,"pageSize":12,"totalCount":0}}""")
        assertTrue(plugin.page("progress-listened").items.isEmpty())
        reply("", 429)
        assertTrue(runCatching { plugin.page("progress-listening") }.exceptionOrNull() is SiteException.RateLimited)
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        response = {
            store.saveBearerToken(plugin.id, "second", "B")
            SiteHttpResponse(401, it.url)
        }
        assertTrue(runCatching { plugin.page("progress-listened") }.exceptionOrNull() is SiteException.Cancelled)
        assertEquals("B", plugin.authProvider.currentAuthState().username)
    }

    @Test fun r34vFavoritesRequireSignedInMarkupAndStopAtTheLoginPage() = runTest {
        val plugin = R34vSitePlugin(http, store)
        store.saveCookies(plugin.id, mapOf("PHPSESSID" to "session"))
        store.saveUsername(plugin.id, "reader")
        reply("""<a href="/logout/">Log out</a><div class="thumbs">
            <div data-video-card-id="44"><a href="/video/44/" title="Saved">Saved</a></div></div>""")
        assertEquals("44", plugin.page("favorites").items.single().id)
        assertTrue(calls.single().url.endsWith("/my/favourites/videos/"))
        assertEquals("44", plugin.page("watch-later").items.single().id)
        assertTrue(calls.last().url.endsWith("/my/favourites/videos-watch-later/"))
        reply("""<form><input id="login_username"></form>""")
        assertTrue(runCatching { plugin.page("favorites") }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
    }

    @Test fun r34vOnlyExpiresOnAConfirmedGuestHome() = runTest {
        val plugin = R34vSitePlugin(http, store)
        store.saveCookies(plugin.id, mapOf("PHPSESSID" to "session"))
        store.saveUsername(plugin.id, "reader")
        val home = R34vSitePlugin.BASE_URL + "/"
        response = { SiteHttpResponse(200, home, body = "Just a moment".toByteArray()) }
        assertTrue(runCatching { plugin.page("favorites") }.exceptionOrNull() is SiteException.Forbidden)
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        response = { SiteHttpResponse(200, home, body = """<a id="login" href="/login/">Login</a>""".toByteArray()) }
        assertTrue(runCatching { plugin.page("favorites") }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
    }

    @Test fun ownedPlaylistsRequireTheSameAccountForEveryPage() = runTest {
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(plugin.id, "first")
        val groups = plugin.accountFolders
        response = {
            val json = if (it.url.endsWith("/user")) """{"user":{"id":"me"}}""" else
                """{"count":21,"page":0,"limit":20,"results":[{"id":"private","title":"Music","user":{"id":"me"}}]}"""
            SiteHttpResponse(200, it.url, body = json.toByteArray())
        }
        val index = groups.list(1)
        assertTrue(index.more)
        assertTrue(calls.last().url.contains("playlists?user=me&page=0"))
        val folder = index.folders.single()
        assertEquals("Music", folder.title)
        assertFalse(folder.id.contains("private"))
        val request = FeedRequest(plugin.id, section = groups.section.id, category = folder.id)
        reply("""{"count":1,"limit":20,"page":0,"results":[{"video":{"id":"item","title":"Track"}}]}""")
        assertEquals("item", groups.load(request).items.single().id)
        assertTrue(calls.last().url.contains("/playlist/private?page=0"))
        store.saveBearerToken(plugin.id, "second")
        assertTrue(runCatching { groups.load(request) }.exceptionOrNull() is SiteException.ParseError)
        assertEquals(3, calls.size)
    }

    @Test fun signedFiltersReusePrivateRoutesAndDoNotChangeOtherReads() = runTest {
        val builtIn = Asmr100SitePlugin(http, store)
        val host = AccountReadPlugin(builtIn, builtIn.accountReads)
        val menu = host.accountReads.defaults
        val extra = menu.lists.first().copy(id = "new-filter", title = "New", filter = "later")
        val adjusted = host.withMenu(menu.copy(lists = menu.lists + extra, folderFilter = "owned"))
        val updated = PublicSitePlugin(adjusted, needsHost = { false }) { _, _ -> error("No private data in worker") }
        assertTrue(updated.descriptor.sections.single { it.id == extra.id }.requiresAuth)
        assertTrue(runCatching { updated.page(extra.id) }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(calls.isEmpty())
        store.saveBearerToken(host.id, "fixture")
        reply("""{"works":[{"id":2,"title":"Saved"}],"pagination":{"currentPage":2,"pageSize":12,"totalCount":13}}""")
        updated.page(extra.id, 2)
        assertTrue(calls.last().url.endsWith("/api/review?order=updated_at&sort=desc&page=2&filter=later"))
        host.page("favourites", 2)
        assertTrue(calls.last().url.endsWith("desc&page=2"))
        reply("""{"playlists":[],"pagination":{"pageSize":12,"currentPage":1,"totalCount":0}}""")
        requireNotNull(updated.accountFolders).list(1)
        assertTrue(calls.last().url.endsWith("filterBy=owned"))
        requireNotNull(host.accountFolders).list(1)
        assertTrue(calls.last().url.endsWith("filterBy=all"))
        assertTrue(calls.all { !it.allowCookies && !it.followRedirects && it.headers["Authorization"] == "Bearer fixture" })
    }

    @Test fun accountFilterDeclarationsCannotInjectUrlsOrReplacePublicChannels() {
        val builtIn = Asmr100SitePlugin(http, store)
        val host = AccountReadPlugin(builtIn, builtIn.accountReads)
        val menu = host.accountReads.defaults
        val original = menu.lists.first()
        val publicId = host.descriptor.sections.first { !it.requiresAuth }.id
        for (invalid in listOf(
            menu.copy(folderFilter = "all&page=42"),
            menu.copy(lists = listOf(original.copy(filter = "x%26y"))),
            menu.copy(lists = listOf(original.copy(id = publicId))),
            menu.copy(lists = listOf(original.copy(id = "account-folder"))),
            menu.copy(lists = listOf(original, original)),
        )) {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { host.withMenu(invalid) }
        }
        assertTrue(calls.isEmpty())
    }

    @Test fun listeningFoldersOnlyFailOverOnTransportErrors() = runTest {
        val plugin = Asmr100SitePlugin(http, store)
        store.saveBearerToken(plugin.id, "first")
        val groups = plugin.accountFolders
        response = {
            if (calls.size == 1) throw SiteException.Network("offline")
            val body = """{"playlists":[{"id":8,"name":"My list"}],"pagination":{"pageSize":12,"currentPage":2,"totalCount":13}}"""
            SiteHttpResponse(200, it.url, body = body.toByteArray())
        }
        val page = groups.list(2)
        assertFalse(page.more)
        assertEquals("My list", page.folders.single().title)
        assertEquals(2, calls.map { it.url }.distinct().size)
        assertTrue(calls.all { it.url.endsWith("get-playlists?page=2&pageSize=12&filterBy=all") })
        val request = FeedRequest(plugin.id, section = groups.section.id, category = page.folders.single().id)
        reply("""{"works":[{"id":1,"title":"Audio"}],"pagination":{"currentPage":1,"pageSize":12,"totalCount":1}}""")
        assertEquals("Audio", groups.load(request).items.single().title)
        assertTrue(calls.last().url.endsWith("get-playlist-works?id=8&page=1&pageSize=12"))
        reply("", 403)
        assertTrue(runCatching { groups.list(1) }.exceptionOrNull() is SiteException.Forbidden)
        assertTrue(store.hasSession(plugin.id))
        reply("", 401)
        assertTrue(runCatching { groups.list(1) }.exceptionOrNull() is SiteException.AuthRequired)
        assertEquals(5, calls.size)
    }

    @Test fun iwaraFavoriteWrappersResolveToTheVideo() = runTest {
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(plugin.id, "first")
        reply("""{"count":1,"limit":20,"page":0,"results":[{"video":{"id":"video1","title":"Selected"}}]}""")
        assertEquals("video1", plugin.page("favorites").items.single().id)
    }
}
