package com.raven.app.sites.video

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.ResolvedLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PornhubLinkResolverTest {
    private val resolver = buildPornhubLinkResolver()

    @Test
    fun handlesCanHandleAndCanonicalize() {
        assertTrue(resolver.canHandle("https://www.pornhub.com/view_video.php?viewkey=ph12345678"))
        assertFalse(resolver.canHandle("https://other.example/video"))
        assertNull(resolver.canonicalize("https://other.example/video"))
        assertEquals(
            "https://www.pornhub.com/view_video.php?viewkey=ph12345678",
            resolver.canonicalize("https://www.pornhub.com/embed/ph12345678"),
        )
        assertNotNull(resolver.canonicalize("https://www.pornhub.com/categories"))
    }

    @Test
    fun resolvesVideoSearchDirectoryAuthorCategoryAndFeedLinks() {
        assertTrue(resolver.resolve("https://other.example/") == null)

        val video = resolver.resolve("https://www.pornhub.com/view_video.php?viewkey=ph12345678") as ResolvedLink.Video
        assertEquals("ph12345678", video.id)

        val searchTag = resolver.resolve("https://www.pornhub.com/video/search?search=sci+fi&t=tag&o=tr&page=2") as ResolvedLink.Feed
        assertEquals(SearchScope.TAG, searchTag.request.scope)
        assertEquals(FeedSort.RATING, searchTag.request.sort)
        assertEquals(2, searchTag.request.page)
        assertNull(resolver.resolve("https://www.pornhub.com/video/search?o=mv"))

        assertEquals("channels", (resolver.resolve("https://www.pornhub.com/channels") as ResolvedLink.Directory).section)
        val chFeed = resolver.resolve("https://www.pornhub.com/channels/studio-a") as ResolvedLink.Feed
        assertEquals("studio-a", chFeed.request.query)
        assertEquals(SearchScope.AUTHOR, chFeed.request.scope)

        val model = resolver.resolve("https://www.pornhub.com/model/alice") as ResolvedLink.Feed
        assertEquals("model", model.request.section)
        assertEquals("pornstars", (resolver.resolve("https://www.pornhub.com/pornstars") as ResolvedLink.Directory).section)

        assertEquals("categories", (resolver.resolve("https://www.pornhub.com/categories") as ResolvedLink.Directory).section)
        val cat = resolver.resolve("https://www.pornhub.com/categories/3d?o=mv") as ResolvedLink.Feed
        assertEquals("3d", cat.request.category)
        assertEquals(FeedSort.VIEWS, cat.request.sort)

        val videoCat = resolver.resolve("https://www.pornhub.com/video?c=10&o=lg") as ResolvedLink.Feed
        assertEquals("10", videoCat.request.category)
        assertEquals(FeedSort.DURATION, videoCat.request.sort)

        assertEquals("featured", (resolver.resolve("https://www.pornhub.com/video?o=ht") as ResolvedLink.Feed).request.section)
        assertEquals("mostviewed", (resolver.resolve("https://www.pornhub.com/video?o=mv") as ResolvedLink.Feed).request.section)
        assertEquals("toprated", (resolver.resolve("https://www.pornhub.com/video?o=tr") as ResolvedLink.Feed).request.section)
        assertEquals("longest", (resolver.resolve("https://www.pornhub.com/video?o=lg") as ResolvedLink.Feed).request.section)
        assertEquals("newest", (resolver.resolve("https://www.pornhub.com/video") as ResolvedLink.Feed).request.section)
        assertNull(resolver.resolve("https://www.pornhub.com/unknown/path"))
    }
}
