package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDirectoryJourneysTest {
    private val http = FakeHttpClientAdapter()

    @Test
    fun artistAndCharacterKeepTheirOwnScopeAndRecommendationsDoNotRepeat() = runTest {
        val plugin = R34vSitePlugin(http, InMemorySiteSessionStore(), rateLimitBackoffMs = 0)
        val base = plugin.descriptor.baseUrl
        fun page(id: String) = """
            <div class="thumbs"><div class="item thumb"><a href="/video/$id/"></a></div></div>
            <button class="page-of">Page 1 of 9</button>
        """
        val character = (plugin.linkResolver.resolve("$base/characters/leaf/") as ResolvedLink.Feed).request
        val artist = (plugin.linkResolver.resolve("$base/models/leaf/") as ResolvedLink.Feed).request
        assertEquals(SearchScope.CHARACTER, character.scope)
        assertEquals(SearchScope.AUTHOR, artist.scope)
        http.onGet("$base/tags/leaf/", body = page("1001"))
        http.onGet("$base/models/leaf/", body = page("1002"))
        assertEquals("1001", plugin.feedSource.loadFeed(character).items.single().id)
        assertEquals("1002", plugin.feedSource.loadFeed(artist).items.single().id)
        assertTrue("字母" in plugin.descriptor.sections.single { it.id == "artists" }.title)
        assertNull(R34vSitePlugin.directoryUrl("artists", page = 2))
        http.onGet("$base/for-you/", body = page("1003"))
        val recommended = FeedRequest(plugin.id, "foryou")
        assertFalse(plugin.feedSource.loadFeed(recommended).hasMore)
        assertTrue(plugin.feedSource.loadFeed(recommended.copy(page = 2)).items.isEmpty())
        assertEquals(3, http.requests.size)
    }

    @Test
    fun missavRelatedLinksKeepTheirKindAndIgnoreMissingOrExternalTargets() {
        val plugin = MissavSitePlugin(http, rateLimitBackoffMs = 0)
        val base = plugin.descriptor.baseUrl
        val mirror = "https://missav.media"
        val html = """
            <a href="/series/blue%20moon">Moon</a>
            <a href="$mirror/dm2/en/labels/blue%20moon">Moon</a>
            <a href="$base/makers/blue%20moon">Moon</a>
            <a href="https://other.example/series/unknown">Unknown</a>
            <a href="/series/">Missing</a><a>Missing</a>
        """
        val tags = MissavSitePlugin.parseDetail(Jsoup.parse(html, mirror), "$base/ab-123", mirror, emptyList()).categories
        assertEquals(listOf("series", "label", "maker"), tags.map { it.namespace })
        assertEquals(listOf("series", "labels", "makers").map { "$base/$it/blue%20moon" }, tags.map { it.url })
        for (tag in tags) {
            val request = (plugin.linkResolver.resolve(tag.url.replace(base, mirror)) as ResolvedLink.Feed).request
            assertEquals(tag.url, MissavSitePlugin.resolveFeedUrl(request))
        }
    }

    @Test
    fun rouVideoDoesNotBorrowPaginationFromAnotherSeriesOrCategory() = runTest {
        val plugin = RouvideoSitePlugin(http, rateLimitBackoffMs = 0)
        val base = plugin.descriptor.baseUrl
        val series = "$base/s/series1234567890abcd"
        val category = "$base/v?tag=cloud"
        val first = "clip1234567890aaaa"
        val second = "clip1234567890bbbb"
        val cards = listOf(first, second, first).joinToString("") { """<a href="/v/$it"><h3>Sample</h3></a>""" }
        val pager = """<a href="$series?page=2">2</a><a href="$category&amp;page=4">4</a>"""
        http.onGet("$base/cat", body = """<a href="$series">Series</a>""")
        val entry = plugin.directorySource.loadDirectory("series", 1, null).single()
        assertEquals(series, entry.url)
        for ((url, total) in mapOf(series to 2, category to 4)) {
            http.onGet(url, body = cards + pager)
            val request = (plugin.linkResolver.resolve(url) as ResolvedLink.Feed).request
            val page = plugin.feedSource.loadFeed(request)
            assertEquals(total, page.totalPages)
            assertEquals(listOf(first, second), page.items.map { it.id })
        }
        assertTrue(plugin.directorySource.loadDirectory("series", 2, null).isEmpty())
        assertTrue(plugin.directorySource.loadDirectory("category", 2, null).isEmpty())
        assertEquals(3, http.requests.size)
    }

    @Test
    fun loadedOnlyDirectoriesKeepTheirOwnTypeAndExcludeThe401stEntry() = runTest {
        val plugin = PornhubSitePlugin(http, rateLimitBackoffMs = 0)
        val base = plugin.descriptor.baseUrl
        val directory = plugin.directorySource
        assertTrue(directory.loadedOnly("pornstars"))
        for ((section, segment, label) in listOf(
            Triple("pornstars", "pornstar", "演员"),
            Triple("channels", "channels", "频道"),
            Triple("categories", "categories", "分类"),
        )) {
            val cards = (1..401).joinToString("") { """<a href="/$segment/name-$it">Same $it</a>""" }
            http.onGet("$base/$section", body = cards)
            val entries = directory.loadDirectory(section, 1, null)
            assertEquals(400, entries.size)
            assertEquals(label, entries.first().subtitle)
            assertEquals("$base/$segment/name-1", entries.first().url)
            assertTrue(entries.none { it.id == "name-401" })
            assertTrue(directory.loadDirectory(section, 2, null).isEmpty())
        }
        assertEquals(3, http.requests.size)
    }
}
