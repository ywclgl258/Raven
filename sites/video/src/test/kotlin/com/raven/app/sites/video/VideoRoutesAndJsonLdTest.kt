package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRoutesAndJsonLdTest {
    @Test
    fun pornhubRoutesCoverSearchDurationCategorySortAuthorsAndViewKey() {
        val searchUrl = PornhubRoutes.resolveFeedUrl(
            FeedRequest(
                SiteId.PORNHUB,
                query = "alpha test",
                sort = FeedSort.RATING,
                page = 2,
                advancedFilters = AdvancedSearchFilters(minDurationMinutes = 15, maxDurationMinutes = 25),
            ),
        )
        assertTrue(searchUrl.contains("/video/search?search="))
        assertTrue(searchUrl.contains("o=tr"))
        assertTrue(searchUrl.contains("min_duration=10"))
        assertTrue(searchUrl.contains("max_duration=30"))

        val numCat = PornhubRoutes.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, category = "12", sort = FeedSort.DURATION))
        assertEquals("https://www.pornhub.com/video?c=12&o=lg", numCat)
        val slugCat = PornhubRoutes.resolveFeedUrl(FeedRequest(SiteId.PORNHUB, category = "sci-fi"))
        assertEquals("https://www.pornhub.com/categories/sci-fi", slugCat)

        val authors = PornhubRoutes.resolveAuthorCandidateUrls(
            FeedRequest(SiteId.PORNHUB, query = "alice_smith", scope = SearchScope.AUTHOR, section = "model"),
        )
        assertTrue(authors.first().contains("/model/alice_smith/videos"))
        assertTrue(authors.any { it.contains("/pornstar/alice-smith") })
        assertTrue(PornhubRoutes.resolveAuthorCandidateUrls(FeedRequest(SiteId.PORNHUB, query = "!!!")).isEmpty())

        assertEquals(FeedSort.TRENDING, PornhubRoutes.parseOrderSort("ht"))
        assertEquals(FeedSort.VIEWS, PornhubRoutes.parseOrderSort("mv"))
        assertEquals(FeedSort.RATING, PornhubRoutes.parseOrderSort("tr"))
        assertEquals(FeedSort.DURATION, PornhubRoutes.parseOrderSort("lg"))
        assertEquals(FeedSort.NEWEST, PornhubRoutes.parseOrderSort("mr"))
        assertEquals(FeedSort.DEFAULT, PornhubRoutes.parseOrderSort("unknown"))

        assertEquals("标签 · test", PornhubRoutes.feedTitle(FeedRequest(SiteId.PORNHUB, query = "test", scope = SearchScope.TAG)))
        assertEquals("演员 · bob", PornhubRoutes.feedTitle(FeedRequest(SiteId.PORNHUB, query = "bob", scope = SearchScope.AUTHOR)))
        assertEquals("分类", PornhubRoutes.feedTitle(FeedRequest(SiteId.PORNHUB, category = "1")))
        assertEquals("最多播放", PornhubRoutes.feedTitle(FeedRequest(SiteId.PORNHUB, sort = FeedSort.VIEWS)))

        assertEquals("ph12345678", PornhubRoutes.extractViewKey("https://www.pornhub.com/view_video.php?viewkey=ph12345678"))
        assertEquals("ph87654321", PornhubRoutes.extractViewKey("https://www.pornhub.com/embed/ph87654321"))
        assertNull(PornhubRoutes.extractViewKey("https://other.example/view_video.php?viewkey=ph12345678"))
        assertNull(PornhubRoutes.extractViewKey("  "))
    }

    @Test
    fun r34vRoutesCoverAccountIncludeTagsAndSortMappings() {
        assertEquals(
            "https://rule34video.com/my/favourites/videos/2/",
            R34vRoutes.resolveFeedUrl(FeedRequest(SiteId.R34V, section = "favorites", page = 2)),
        )
        val tagWithIncludes = R34vRoutes.resolveFeedUrl(
            FeedRequest(
                SiteId.R34V,
                query = "big_robot",
                scope = SearchScope.TAG,
                sort = FeedSort.NEWEST,
                advancedFilters = AdvancedSearchFilters(includeTags = listOf("sci_fi", "中文忽略")),
            ),
        )
        assertTrue(tagWithIncludes.contains("/search/"))
        assertTrue(tagWithIncludes.contains("sort_by="))

        val filterOnly = R34vRoutes.resolveFeedUrl(
            FeedRequest(
                SiteId.R34V,
                section = "rated",
                advancedFilters = AdvancedSearchFilters(includeTags = listOf("blender")),
            ),
        )
        assertTrue(filterOnly.contains("/search/blender/"))
        assertTrue(filterOnly.contains("sort_by=rating"))

        assertEquals(FeedSort.NEWEST, R34vRoutes.parseSortParam("post_date"))
        assertEquals(FeedSort.VIEWS, R34vRoutes.parseSortParam("video_viewed"))
        assertEquals(FeedSort.VIEWS_TODAY, R34vRoutes.parseSortParam("video_viewed_today"))
        assertEquals(FeedSort.VIEWS_WEEK, R34vRoutes.parseSortParam("video_viewed_week"))
        assertEquals(FeedSort.VIEWS_MONTH, R34vRoutes.parseSortParam("video_viewed_month"))
        assertEquals(FeedSort.LIKES, R34vRoutes.parseSortParam("most_favourited"))
        assertEquals(FeedSort.RATING, R34vRoutes.parseSortParam("rating"))
        assertEquals(FeedSort.DURATION, R34vRoutes.parseSortParam("duration"))
        assertEquals(FeedSort.RANDOM, R34vRoutes.parseSortParam("pseudo_rand"))
        assertEquals(FeedSort.DEFAULT, R34vRoutes.parseSortParam("none"))
    }

    @Test
    fun hanimeRoutesCoverAccountUrlsFiltersAndUserIdExtraction() {
        assertThrows(SiteException.AuthRequired::class.java) {
            HanimeRoutes.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_likes"))
        }
        val likes = HanimeRoutes.resolveFeedUrl(
            FeedRequest(SiteId.HANIME1, section = "my_likes", page = 2),
            accountUserId = "12345",
        )
        assertEquals("${HanimeSitePlugin.BASE_URL}/user/12345/likes?page=2", likes)

        val filtered = HanimeRoutes.resolveFeedUrl(
            FeedRequest(
                SiteId.HANIME1,
                query = "studio",
                scope = SearchScope.AUTHOR,
                sort = FeedSort.VIEWS_MONTH,
                page = 3,
                advancedFilters = AdvancedSearchFilters(
                    category = "3D",
                    year = 2025,
                    month = 6,
                    minDurationMinutes = 5,
                    maxDurationMinutes = 20,
                    includeTags = listOf("短片"),
                ),
            ),
        )
        assertTrue(filtered.contains("brands%5B%5D=studio"))
        assertTrue(filtered.contains("genre=3D"))
        assertTrue(filtered.contains("page=3"))

        assertEquals("9876", HanimeRoutes.videoId("${HanimeSitePlugin.BASE_URL}/watch?v=9876"))
        assertEquals("42", HanimeRoutes.userIdFromHref("${HanimeSitePlugin.BASE_URL}/user/42/"))
        assertNull(HanimeRoutes.userIdFromHref("http://hanime1.me/user/42"))
        val doc = Jsoup.parse("""<a id="user-modal-trigger" href="${HanimeSitePlugin.BASE_URL}/user/777">u</a>""")
        assertEquals("777", HanimeRoutes.extractUserId(doc))
        val store = InMemorySiteSessionStore()
        HanimeRoutes.persistAccountUserId(store, null)
        HanimeRoutes.persistAccountUserId(store, "777")
        assertEquals("777", store.getSecret(SiteId.HANIME1, HanimeAuthProvider.HANIME_USER_ID_KEY))
    }

    @Test
    fun videoJsonLdExtractsMetadataAndWorkBoundContentUrls() {
        val doc = Jsoup.parse(
            """
            <html><head>
              <script type="application/ld+json">not json</script>
              <script type="application/ld+json">
                {
                  "@context": "https://schema.org",
                  "@graph": [
                    { "@type": "WebPage", "name": "Ignore" },
                    {
                      "@type": ["VideoObject", "CreativeWork"],
                      "url": "https://example.test/v/1",
                      "name": "Sample Video",
                      "description": "Desc",
                      "thumbnailUrl": ["https://example.test/t.jpg"],
                      "duration": "PT2M5S",
                      "uploadDate": "2026-01-02T00:00:00Z",
                      "contentUrl": "https://example.test/v/1.mp4",
                      "interactionStatistic": [
                        { "@type": "InteractionCounter", "interactionType": "https://schema.org/WatchAction", "userInteractionCount": "1,234" }
                      ]
                    }
                  ]
                }
              </script>
            </head></html>
            """.trimIndent(),
        )
        val meta = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc) { it.endsWith("/v/1") }
        assertNotNull(meta)
        assertEquals("Sample Video", meta?.title)
        assertEquals("Desc", meta?.description)
        assertEquals("https://example.test/t.jpg", meta?.thumbnailUrl)
        assertEquals(125, meta?.durationSeconds)
        assertEquals(1234L, meta?.views)
        assertEquals(
            listOf("https://example.test/v/1.mp4"),
            VideoJsonLdSupport.workBoundContentUrls(doc) { it.endsWith("/v/1") }.toList(),
        )
        assertTrue(VideoJsonLdSupport.workBoundContentUrls(doc) { it.endsWith("/other") }.toList().isEmpty())
    }
}
