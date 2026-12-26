package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeakGallerySitePluginTest {
    @Test
    fun tagDirectoryValidatesOriginsAndUsesExistingTagFeeds() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = LeakGallerySitePlugin(http)
        http.onGet("$SITE/tags", body = """
            <app-tags>
                <a class="tag-card" href="/tag/sample"><img src="https://cdn.leakgallery.com/cover.jpg">
                    <span class="tag-card__name">Sample</span><span class="tag-card__count">123</span></a>
                <a class="tag-card" href="https://other.invalid/tag/bad"><span class="tag-card__name">Bad</span></a>
            </app-tags><script id="ng-state" type="application/json">{}</script>
        """)
        val entry = plugin.loadDirectory("tags").single()
        assertEquals(123, entry.itemCount)
        assertEquals("https://cdn.leakgallery.com/cover.jpg", entry.coverUrl)
        val request = (plugin.resolve(entry.url) as ResolvedLink.Feed).request
        assertEquals(SearchScope.TAG, request.scope)
        assertEquals("sample", request.query)
    }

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

    @Test
    fun coldChallengeRequiresTheSamePublicCardAndItsOwnFile() = runTest {
        val http = challenged()
        val detail = LeakGallerySitePlugin(http).loadVideoDetail("$DETAIL_URL?ref=share")
        assertEquals("101", detail.item.id)
        assertEquals(DETAIL_URL, detail.item.url)
        assertEquals("Example & Clip", detail.item.title)
        assertEquals(STREAM, detail.streams.single().url)
        assertEquals("video/mp4", detail.streams.single().mimeTypeHint)
        assertTrue(detail.tags.isEmpty() && detail.related.isEmpty())
        assertEquals(listOf(DETAIL_URL, "$SITE/"), http.requests.map { it.url })
        assertTrue(http.requests.none { it.allowCookies })
    }

    @Test
    fun searchAndTagCardsWorkWithoutMixingWorksAndNormalDetailsKeepTags() = runTest {
        val http = challenged()
        val plugin = LeakGallerySitePlugin(http)
        val routes = mapOf(SearchScope.TAG to "tag", SearchScope.ALL to "search")
        for ((scope, path) in routes) {
            val url = "$SITE/$path/sample"
            http.onGet(url, body = publicAlbum())
            val item = plugin.search(FeedRequest(SiteId.LEAKGALLERY, query = "sample", scope = scope)).items.single()
            assertEquals(STREAM, plugin.loadVideoDetail(item.url).streams.single().url)
        }
        assertFalse(http.requests.any { it.url == "$SITE/" })
        http.onGet(DETAIL_URL, body = videoPage(STREAM, DETAIL_URL))
        assertEquals("$SITE/tag/sample", plugin.loadVideoDetail(DETAIL_URL).tags.single().url)
    }

    @Test
    fun aPlainDenialOrMismatchedDetailDoesNotUseThePublicListing() = runTest {
        val http = challenged()
        val plugin = LeakGallerySitePlugin(http)
        plugin.loadHome()
        http.onGet(DETAIL_URL, code = 403, body = "Access denied")
        val denied = suspendRunCatching { plugin.loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
        assertTrue(denied is SiteException.Forbidden && !denied.isChallenge)
        http.onGet(DETAIL_URL, body = videoPage(STREAM, DETAIL_URL), finalUrl = "$SITE/creator/other-202")
        val mismatch = suspendRunCatching { plugin.loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
        assertTrue(mismatch is SiteException.ParseError)
        assertEquals(3, http.requests.size)
    }

    @Test
    fun challengeSurvivesUntrustedFilesUnrelatedCardsAndUnavailableListings() = runTest {
        val rejected = listOf("https://outside.invalid/f.mp4", "//outside.invalid/f.mp4", "/../f.mp4",
            "samples/%2e%2e/f.mp4", "samples/a.mp4?key=bad", "samples/image.jpg", "")
        val invalid = rejected.map { publicAlbum(it) } + listOf(
            publicAlbum().replace("/creator/demo-101", "/other/demo-101"),
            publicAlbum().replace("demo-101", "demo-201"),
            publicAlbum().replace("true", "false"),
            publicAlbum().replace("101,", "201,"),
            publicAlbum().replace("]}", """,{"id":101,"is_video":true,"file_path":"other.mp4"}]}"""),
            "No media",
        )
        invalid.forEach { html ->
            val http = challenged().apply { onGet("$SITE/", body = html) }
            val error = suspendRunCatching { LeakGallerySitePlugin(http).loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
            assertTrue(error is SiteException.Forbidden && error.isChallenge)
            assertTrue(http.requests.all { it.url == DETAIL_URL || it.url == "$SITE/" })
        }
    }

    @Test
    fun cancellationDuringPublicCardLookupPropagates() = runTest {
        val http = challenged().apply { onGetDynamic("$SITE/") { throw CancellationException("cancel") } }
        val failure = runCatching { LeakGallerySitePlugin(http).loadVideoDetail(DETAIL_URL) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    private fun challenged() = FakeHttpClientAdapter().apply {
        onGet(DETAIL_URL, code = 403, body = "<title>Checking your browser</title>")
        onGet("$SITE/", body = publicAlbum())
    }

    private fun publicAlbum(path: String = "samples/demo.mp4"): String {
        val record = RECORD.dropLast(1) + ""","file_path":"$path","has_preview":true}"""
        return album(CARD, """{"home":[$record]}""")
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
