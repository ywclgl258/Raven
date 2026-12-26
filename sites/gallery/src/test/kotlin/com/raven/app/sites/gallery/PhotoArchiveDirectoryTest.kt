package com.raven.app.sites.gallery

import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoArchiveDirectoryTest {
    @Test
    fun profilesFollowTheirOwnPagerAndExcludeForeignLinks() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = CoswivesSitePlugin(http)
        val root = "https://coswives.com/cosplayer"
        val doc = """
            <article class=post-card>
                <a class=card-title href="/cosplayer/mint">Mint</a>
                <a class=card-title href="https://outside.example/cosplayer/mint">Other</a>
                <a class=card-title href="/character/mint">Character</a>
            </article><nav><button>2</button></nav>
        """
        http.stubHtml(root, doc)
        http.stubHtml("$root?page=2", doc.replace("mint", "leaf"))
        val first = plugin.directorySource.loadDirectory("cosplayer").single()
        assertEquals("Mint", first.title)
        val request = (plugin.resolve(first.url) as ResolvedLink.Feed).request
        assertEquals(SearchScope.AUTHOR, request.scope)
        assertEquals("$root/mint", plugin.resolveFeedUrl(request))
        assertEquals("leaf", plugin.directorySource.loadDirectory("cosplayer", 2).single().id)
        assertTrue(plugin.directorySource.loadDirectory("cosplayer", 3).isEmpty())
    }

    @Test
    fun modelDirectorySearchCoversTheWholeSnapshotAndPreservesModelPagination() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = FourKupSitePlugin(http)
        val url = "https://4kup.net/models/"
        http.stubHtml(url, (1..101).joinToString("", "<main><ul>", "</ul></main>") {
            """<li><a href="/models/name-$it/">Model $it</a></li>"""
        })
        assertEquals(100, plugin.directorySource.loadDirectory("models").size)
        val model = plugin.directorySource.loadDirectory("models", query = "101").single()
        assertEquals(model, plugin.directorySource.loadDirectory("models", 2).single())
        val request = (plugin.linkResolver.resolve(model.url) as ResolvedLink.Feed).request
        assertEquals("${url}name-101/page/2/", plugin.engine.resolveFeedUrl(request.copy(page = 2)))
        assertEquals(1, http.recordedRequests.size)
    }

    @Test
    fun cosplayteleDirectoryRoutesToTheMatchingTagAndCategory() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = CosplayteleSitePlugin(http)
        val root = "https://cosplaytele.com"
        for ((section, folder) in mapOf("best-cosplayer" to "category", "explore-categories" to "tag", "top-search" to "tag")) {
            val path = "/$folder/mint/"
            http.stubHtml("$root/$section/", """<main><p><strong><a href="$path">Mint</a></strong></p></main>""")
            val row = plugin.directorySource.loadDirectory(section).single()
            val request = (plugin.linkResolver.resolve(row.url) as ResolvedLink.Feed).request
            assertEquals(root + path, plugin.engine.resolveFeedUrl(request))
        }
    }
}
