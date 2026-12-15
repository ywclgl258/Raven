package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeakGallerySitePluginTest {
    @Test
    fun creatorOnlySearchHasNoVideoHitsAndAChallengeHeaderStillWins() = runTest {
        val http = FakeHttpClientAdapter()
        val body = """<!-- DDoS-Guard --><app-search><app-models-album></app-models-album></app-search>
            <script id="ng-state" type="application/json">{"models":[]}</script>"""
        http.onGet("$SITE/search/a", body = body)
        http.onGet("$SITE/search/b", body = body, headers = mapOf("cf-mitigated" to listOf("challenge")))
        val plugin = LeakGallerySitePlugin(http)
        val request = FeedRequest(SiteId.LEAKGALLERY, query = "a")
        assertTrue(plugin.search(request).items.isEmpty())
        val error = runCatching { plugin.search(request.copy(query = "b")) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
    }

    @Test
    fun homeOnlyListsSiteVideosWithMatchingState() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(
            "$SITE/",
            body = "<!-- DDoS-Guard reference in a successful page -->" + album(
                CARD + card("/example/sample-202", "Photo") + card("https://example.test/item/101", "Foreign") + CARD,
                """{"home":[$RECORD,{"id":202,"is_video":false}]}""",
            ),
        )
        val page = requireNotNull(LeakGallerySitePlugin(http).feedSource.loadHome().primaryFeedPage)
        val item = page.items.single()

        assertEquals("101", item.id)
        assertEquals(DETAIL_URL, item.url)
        assertEquals("https://cdn.leakgallery.com/samples/cover.jpg", item.coverUrl)
        assertEquals(67, item.durationSeconds)
        assertFalse(page.hasMore)
    }

    @Test
    fun searchUsesPublicPathsAndScopesCardsToMediaAlbums() = runTest {
        val http = FakeHttpClientAdapter()
        val searchUrl = "$SITE/search/example%20%2B%20sample"
        http.onGet(
            searchUrl,
            body = """
                <app-models-album><div id="scroller">${card("/example/profile-202", "Profile")}</div></app-models-album>
                ${album(CARD, """{"search":[$RECORD,{"id":202,"is_video":true}]}""")}
            """.trimIndent(),
        )
        val tagUrl = "$SITE/tag/sample"
        http.onGet(tagUrl, body = album(CARD, """{"tag":{"items":[$RECORD]}}"""))
        val plugin = LeakGallerySitePlugin(http)

        assertEquals("101", plugin.searchSource.search(FeedRequest(SiteId.LEAKGALLERY, query = "example + sample")).items.single().id)
        val request = FeedRequest(SiteId.LEAKGALLERY, query = "sample", scope = SearchScope.TAG)
        assertEquals(ResolvedLink.Feed(request), plugin.linkResolver.resolve(tagUrl))
        assertEquals("101", plugin.searchSource.search(request).items.single().id)
        val sameTerm = "$SITE/search/sample"
        http.onGet(sameTerm, body = album(CARD, """{"search":[$RECORD]}"""))
        val keyword = plugin.searchSource.search(request.copy(scope = SearchScope.ALL))
        assertEquals("关键词 · sample · 当前公开结果", keyword.title)
        assertFalse(keyword.hasMore)
        assertTrue(plugin.searchSource.search(request.copy(page = 2)).items.isEmpty())
        assertEquals(listOf(searchUrl, tagUrl, sameTerm), http.requests.map { it.url })
    }

    @Test
    fun detailProvidesOnlyTheMp4ThatMatchesTheVideoRecord() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(DETAIL_URL, body = videoPage(stream = STREAM, canonical = DETAIL_URL))
        val plugin = LeakGallerySitePlugin(http)
        val detail = plugin.videoSource.loadVideoDetail("$DETAIL_URL?ref=example#player")
        val stream = detail.streams.single()

        assertEquals(ResolvedLink.Video(SiteId.LEAKGALLERY, "101", DETAIL_URL), plugin.linkResolver.resolve(DETAIL_URL))
        assertEquals("Example & Clip", detail.item.title)
        assertEquals(STREAM, stream.url)
        assertEquals("video/mp4", stream.mimeTypeHint)
        assertEquals("$SITE/tag/sample", detail.tags.single().url)
        assertTrue(detail.externalPlayers.isEmpty())
        assertEquals(listOf(DETAIL_URL), http.requests.map { it.url })
    }

    @Test
    fun foreignOrMismatchedSourcesAreRejectedAndForbiddenStaysTyped() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = LeakGallerySitePlugin(http)
        assertNull(plugin.linkResolver.resolve("https://leakgallery.com.example.test/creator/demo-101"))
        assertNull(plugin.linkResolver.resolve("$SITE/creator/album"))
        for (stream in listOf("https://example.test/samples/demo.mp4", "https://cdn.leakgallery.com/samples/other.mp4")) {
            http.onGet(DETAIL_URL, body = videoPage(stream, DETAIL_URL))
            val error = suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
            assertTrue(error is SiteException.ParseError)
        }
        http.onGet(DETAIL_URL, code = 403)
        val forbidden = suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
        assertTrue(forbidden is SiteException.Forbidden)
        http.onGet(
            DETAIL_URL,
            body = videoPage(STREAM, DETAIL_URL),
            headers = mapOf("cf-mitigated" to listOf("challenge")),
        )
        val challenge = suspendRunCatching { plugin.videoSource.loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
        assertTrue(challenge is SiteException.Forbidden && challenge.isChallenge)
    }

    private companion object {
        const val SITE = "https://leakgallery.com"
        const val DETAIL_URL = "$SITE/creator/demo-101"
        const val STREAM = "https://cdn.leakgallery.com/samples/demo.mp4"
        val CARD = card("/creator/demo-101", "Example &amp; Clip")
        const val RECORD = """{"id":101,"is_video":true,"duration":67,"caption_title":"Example & Clip","thumbnail_path":"samples/cover.jpg"}"""

        fun card(path: String, title: String) = """
            <a class="media-content" href="$path">
                <div class="thumbnail-container"><img src="https://cdn.leakgallery.com/samples/cover.jpg"></div>
                <p class="media-title">$title</p>
            </a>
        """.trimIndent()

        fun album(cards: String, transferState: String) = """
            <app-medias-album><div id="scroller">$cards</div></app-medias-album>
            <script id="ng-state" type="application/json">$transferState</script>
        """.trimIndent()

        fun videoPage(stream: String, canonical: String) = """
            <link rel="canonical" href="$canonical">
            <video><source src="$stream" type="video/mp4"></video>
            <script id="ng-state" type="application/json">
                {"detail":{"id":101,"is_video":true,"duration":67,"caption_title":"Example & Clip",
                "file_path":"samples/demo.mp4","tags":[{"slug":"sample","family":"category"}]}}
            </script>
        """.trimIndent()
    }
}
