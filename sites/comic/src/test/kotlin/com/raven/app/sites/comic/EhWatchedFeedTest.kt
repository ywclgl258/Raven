package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EhWatchedFeedTest {
    private val sessions = InMemorySiteSessionStore().apply {
        saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "42", "ipb_pass_hash" to "fixture_cookie_value"))
    }
    private val watched = FeedRequest(SiteId.EHENTAI, section = "watched")
    private var body = "<p>No hits found</p>"
    private var finalUrl: String? = null
    private var headers = emptyMap<String, List<String>>()
    private val http = FakeHttpClientAdapter { FakeHttpClientAdapter.htmlResponse(finalUrl ?: it.url, body, headers = headers) }
    private val plugin = EhentaiSitePlugin(http, sessions)

    private suspend fun feedFailure(request: FeedRequest = watched): Throwable? =
        suspendRunCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull()

    @Test
    fun favoritesRequireLoginAndNeverAcceptPublicOrWatchedCursors() = runTest {
        val favorites = watched.copy(section = "favorites")
        body = listing("Saved") + """<a id="unext" href="/favorites.php?next=711">next</a>"""
        val page = plugin.feedSource.loadFeed(favorites)
        assertEquals("Saved", page.items.single().title)
        assertEquals("https://e-hentai.org/favorites.php?next=711", page.nextCursor)
        assertFalse(http.recordedRequests.single().allowCache)
        assertTrue(feedFailure(watched.copy(cursor = page.nextCursor)) is SiteException.ParseError)
        body = "<p>No hits found</p>"
        assertTrue(plugin.feedSource.loadFeed(favorites.copy(cursor = page.nextCursor, page = 2)).items.isEmpty())
        plugin.authProvider.logout()
        assertTrue(feedFailure(favorites) is SiteException.AuthRequired)
        assertEquals(2, http.recordedRequests.size)
    }

    @Test
    fun favoriteFoldersBindCursorsAndNeverReuseAnOldSelection() = runTest {
        val groups = plugin.accountFolders
        body = """<div class="fp" onclick="document.location='/favorites.php?favcat=2'"><span>5</span><span>Art</span></div>
            <a href="/favorites.php?favcat=0">Books</a><a href="/favorites.php?favcat=all">All</a>"""
        val folders = groups.list(1).folders
        assertEquals(listOf("Art", "Books"), folders.map { it.title })
        val request = watched.copy(section = groups.section.id, category = folders.first().id)
        body = listing("Private") + """<a id="unext" href="/favorites.php?favcat=2&amp;next=711">next</a>"""
        val page = groups.load(request)
        assertEquals("Private", page.items.single().title)
        assertTrue(http.recordedRequests.last().url.contains("favcat=2"))
        assertTrue(groups.load(request.copy(page = 2, cursor = page.nextCursor)).items.isNotEmpty())
        val wrong = request.copy(page = 2, cursor = "https://e-hentai.org/favorites.php?favcat=3")
        assertTrue(suspendRunCatching { groups.load(wrong) }.exceptionOrNull() is SiteException.ParseError)
        sessions.saveCookies(plugin.id, mapOf("ipb_member_id" to "77", "ipb_pass_hash" to "next"))
        assertTrue(suspendRunCatching { groups.load(request) }.exceptionOrNull() is SiteException.ParseError)
        assertEquals(3, http.recordedRequests.size)
    }

    @Test
    fun dedicatedLoginRedirectOnlyExpiresTheOriginatingLogin() = runTest {
        finalUrl = "https://exhentai.org/bounce_login.php"
        val ex = ExhentaiSitePlugin(http, sessions)
        val denied = suspendRunCatching { ex.feedSource.loadFeed(watched.copy(siteId = ex.id)) }
        assertTrue(denied.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        finalUrl = "https://e-hentai.org/bounce_login.php?b=d"
        assertTrue(feedFailure() is SiteException.AuthRequired)
        assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
        assertFalse(ex.authProvider.currentAuthState().isAuthenticated)
    }

    private fun listing(title: String) =
        """<table class="itg"><tr><td><a href="/g/711/abc123/">$title</a></td></tr></table>"""

    @Test
    fun watchedTitlesAreNotBrowserChallenges() = runTest {
        for (title in listOf("Checking your browser", "DDoS-Guard")) {
            body = listing(title)
            assertEquals(title, plugin.feedSource.loadFeed(watched).items.single().title)
        }
        body += "<form id='challenge-form'></form>"
        val failure = feedFailure()
        assertTrue(failure is SiteException.Forbidden && failure.isChallenge)
    }

    @Test
    fun accessWarningsInTitlesDoNotMaskValidCardsOrOverrideRealErrors() = runTest {
        val messages = listOf("temporarily banned", "Image View Limit Exceeded", "This gallery has been removed")
        for (title in messages) {
            body = listing(title)
            assertEquals(title, plugin.feedSource.loadFeed(watched).items.single().title)
            assertEquals(title, plugin.feedSource.loadHome().primaryFeedPage?.items?.single()?.title)
        }
        body += "<p>Your IP address has been temporarily banned</p>"
        assertTrue(feedFailure() is SiteException.RateLimited)
    }

    @Test
    fun publicListsRejectNonFeedRedirectsEvenWhenThePageContainsCards() = runTest {
        body = listing("private")
        for (path in listOf("/mytags", "/favorites.php", "/%77atched", "/g/711/abc123/")) {
            finalUrl = "https://e-hentai.org$path"
            val error = feedFailure(FeedRequest(plugin.id))
            assertTrue("Unexpected public list at $path", error is SiteException.ParseError)
        }
    }

    @Test
    fun longEncodedSearchAcceptsItsOwnUrlButStillRejectsRedirectsToWatched() = runTest {
        val search = FeedRequest(
            plugin.id, query = "山".repeat(450), language = ComicLanguage.JAPANESE,
            advancedFilters = AdvancedSearchFilters(excludeTags = listOf("water", "cloud")),
        )
        body = listing("山间小路")
        assertEquals("山间小路", plugin.searchSource.search(search).items.single().title)
        val url = http.recordedRequests.single().url
        assertTrue(url.length > 4096)
        finalUrl = url.replace("/?", "/watched?")
        val failure = suspendRunCatching { plugin.searchSource.search(search) }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)
    }

    @Test
    fun explicitEmptyAccountListDoesNotInvalidateSession() = runTest {
        assertTrue(plugin.descriptor.sections.single { it.id == watched.section }.requiresAuth)
        for (html in listOf("<p>No hits found</p>", "<p>No <b>unfiltered</b> results.</p>")) {
            body = html
            val page = plugin.feedSource.loadFeed(watched)
            assertEquals("我的关注", page.title)
            assertTrue(page.items.isEmpty())
            assertFalse(page.hasMore)
            assertNull(page.nextCursor)
            assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        }
        assertEquals(2, http.recordedRequests.size)
        assertTrue(http.recordedRequests.all { it.url.startsWith("https://e-hentai.org/watched?") && !it.allowCache })
    }

    @Test
    fun guestCannotRequestWatchedButCanSearchPublicly() = runTest {
        plugin.authProvider.logout()
        assertTrue(feedFailure() is SiteException.AuthRequired)
        assertTrue(http.recordedRequests.isEmpty())
        plugin.searchSource.search(FeedRequest(plugin.id, query = "landscape"))
        val request = http.recordedRequests.single()
        assertTrue(request.url.startsWith("https://e-hentai.org/?"))
        assertTrue(request.allowCache)
    }

    @Test
    fun cursorCannotSwitchBetweenPublicAndAccountLists() = runTest {
        val cursor = "https://e-hentai.org/watched/?next=12"
        assertTrue(feedFailure(watched.copy(cursor = "https://e-hentai.org/?next=12")) is SiteException.ParseError)
        assertTrue(feedFailure(FeedRequest(plugin.id, cursor = cursor)) is SiteException.ParseError)
        assertTrue(http.recordedRequests.isEmpty())
        plugin.feedSource.loadFeed(watched.copy(cursor = cursor))
        assertTrue(http.recordedRequests.single().url.startsWith(cursor))
    }

    @Test
    fun nonEmptyWatchedRedirectCannotPopulateSearchOrHome() = runTest {
        val search = FeedRequest(plugin.id, query = "landscape")
        body = listing("山间小路")
        assertEquals("山间小路", plugin.searchSource.search(search).items.single().title)
        assertEquals("山间小路", plugin.feedSource.loadHome().primaryFeedPage?.items?.single()?.title)
        for (path in listOf("/watched", "/watched/")) {
            finalUrl = "https://e-hentai.org$path?next=12"
            assertEquals("山间小路", plugin.feedSource.loadFeed(watched).items.single().title)
            val searchFailure = suspendRunCatching { plugin.searchSource.search(search) }.exceptionOrNull()
            val homeFailure = suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
            assertTrue("search redirected to $path", searchFailure is SiteException.ParseError)
            assertTrue("home redirected to $path", homeFailure is SiteException.ParseError)
        }
    }

    @Test
    fun redirectCannotMasqueradeAsEmptyAccountList() = runTest {
        finalUrl = "https://forums.e-hentai.org/index.php?act=Login"
        assertTrue(feedFailure() is SiteException.AuthRequired)
        finalUrl = "https://e-hentai.org/"
        assertTrue(feedFailure() is SiteException.ParseError)
        finalUrl = "https://example.invalid/watched"
        assertTrue(feedFailure() is SiteException.ParseError)
    }

    @Test
    fun loginPromptTakesPrecedenceOverEmptyMessage() = runTest {
        body += "<form action='/index.php?act=Login'><input type='password'></form>"
        val failure = feedFailure()
        assertTrue(failure is SiteException.AuthRequired)
    }

    @Test
    fun challengeCannotMasqueradeAsEmptyAccountList() = runTest {
        for (marker in listOf("<title>Just a moment...</title>", "<div id='cf-challenge'></div>", "<p>Checking your browser</p>")) {
            body = marker + "<p>No hits found</p>"
            val failure = feedFailure()
            assertTrue(failure is SiteException.Forbidden && failure.isChallenge)
        }
        body = "<p>No hits found</p>"
        headers = mapOf("cf-mitigated" to listOf("challenge"))
        val headerFailure = feedFailure()
        assertTrue(headerFailure is SiteException.Forbidden && headerFailure.isChallenge)
    }

    @Test
    fun missingListOrEmptyMarkerInScriptIsNotAnEmptyResult() = runTest {
        for (html in listOf("<p>Unrecognized</p>", "<script>var message = 'No hits found'</script>")) {
            body = html
            val failure = feedFailure()
            assertTrue(failure is SiteException.ParseError)
        }
    }
}
