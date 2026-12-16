package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDiscussionTest {
    private val http = FakeHttpClientAdapter()
    private val sessions = InMemorySiteSessionStore()

    @Test
    fun nhentaiFollowsServerPagesAndKeepsOnlyTheCurrentGallery() = runTest {
        val url = "https://nhentai.net/g/456/"
        val api = "https://nhentai.net/api/v2/galleries/456/comments"
        val row = """{"id":123,"gallery_id":456,"poster":{"username":"River"},"body":"First","post_date":1704067200}"""
        val other = row.replace("456", "789").replace("123", "999")
        http.onUrlText("$api?page=1", """{"result":[$row,$row,$other],"num_pages":2,"total":4}""")
        http.onUrlText("$api?page=2", """{"result":[{"id":124,"gallery_id":456,"body":"Last"}],"num_pages":2,"total":4}""")
        val features = NhentaiSitePlugin(http).workFeatures()
        val source = requireNotNull(features.comments)
        val first = source.loadComments("${url}2/", 0)
        assertEquals("456", first.targets?.subjectId)
        assertEquals(setOf("123"), first.targets?.replyCounts?.keys)
        assertEquals("River", first.comments.single().author)
        assertEquals("2024-01-01", first.comments.single().timestampLabel)
        assertEquals(4, first.total)
        assertTrue(requireNotNull(features.interactions).options.localLikes)
        val second = source.loadComments(url, requireNotNull(first.nextOffset))
        assertEquals("124", second.comments.single().id)
        assertEquals(null, second.nextOffset)
        assertTrue(http.recordedRequests.all { it.kind == SiteRequestKind.API && !it.allowCache })
    }

    @Test
    fun nhentaiDoesNotConfuseBrokenOrForeignCommentsWithAnEmptyDiscussion() = runTest {
        val source = NhentaiSitePlugin(http).commentSource
        val url = "https://nhentai.net/g/456/"
        val api = "https://nhentai.net/api/v2/galleries/456/comments?page=1"
        val foreign = suspendRunCatching { source.loadComments("https://other.example/g/456/", 0) }
        assertTrue(foreign.exceptionOrNull() is SiteException.Unsupported)
        assertTrue(http.recordedRequests.isEmpty())
        http.onUrlText(api, """{"result":[],"num_pages":0,"total":0}""")
        assertTrue(source.loadComments(url, 0).comments.isEmpty())
        http.onUrlText(api, """{"result":[{"gallery_id":99,"id":23,"body":"Foreign"}],"num_pages":1}""")
        val broken = suspendRunCatching { source.loadComments(url, 0) }
        assertTrue(broken.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun ehExpandsOnlySameGalleryAndTargetsRealIds() = runTest {
        val url = "https://e-hentai.org/g/12345/abcdef1234/"
        http.onUrlText(url, """<div id="cdiv">
            <a href="https://example.org/g/12345/abcdef1234/?hc=1">elsewhere</a>
            <a href="/g/44444/abcdef1234/?hc=1">different</a>
            <a href="$url?hc=1#comments">more</a></div>""")
        http.onUrlText("$url?hc=1", """<div id="cdiv">
            <div class="c1"><div class="c6" id="comment_42">one</div></div>
            <div class="c1"><div class="c6" id="comment_42">repeated</div></div>
            <div class="c1"><div class="c6">two</div></div></div>""")
        val features = EhentaiSitePlugin(http, sessions).workFeatures()
        val page = requireNotNull(features.comments).loadComments(url, 0)
        assertEquals(listOf("one", "two"), page.comments.map { it.body })
        assertEquals("12345", page.targets?.subjectId)
        assertEquals(setOf("42"), page.targets?.replyCounts?.keys)
        assertEquals(listOf(url, "$url?hc=1"), http.recordedRequests.map { it.url })
        val actions = requireNotNull(features.interactions)
        assertTrue(actions.options.localLikes && actions.work.isEmpty() && actions.chapter.isEmpty())
    }

    @Test
    fun exRequiresAccountEvenForReading() = runTest {
        val source = requireNotNull(ExhentaiSitePlugin(http, sessions).commentSource)
        val failure = runCatching { source.loadComments("https://exhentai.org/g/12345/abcdef1234/", 0) }
        assertTrue(failure.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(http.recordedRequests.isEmpty())
    }

    @Test
    fun jmChapterCommentsUseAlbumAndNeverDownloadPages() = runTest {
        http.onMatch({ "/album/420001" in it.url }) {
            FakeHttpClientAdapter.htmlResponse(it.url, """<h1 id="book-name">Test</h1>
                <a class="reading" href="/photo/420001">Read</a>
                <div id="comment-block"><div class="timeline-item" data-cid="c-1">
                  <div class="timeline-content">first</div></div>
                  <div class="timeline-item"><div class="timeline-content">second</div></div></div>""")
        }
        val page = JmcomicSitePlugin(http).commentSource.loadComments("https://18comic.vip/photo/420002#album=420001", 0)
        assertEquals("420001", page.targets?.subjectId)
        assertEquals(setOf("c-1"), page.targets?.replyCounts?.keys)
        assertEquals(2, page.total)
        val request = http.recordedRequests.single()
        assertEquals(SiteRequestKind.PAGE, request.kind)
        assertTrue(request.url.endsWith("/album/420001"))
    }

    @Test
    fun hotUsesDailyRankWhenDiscoveryOnlySuppliesRecommendations() = runTest {
        val item = """{"name":"Title","path_word":"work","cover":"https://img.example/work.jpg"}"""
        http.onMatch({ "/discoverIndex/" in it.url }) {
            FakeHttpClientAdapter.htmlResponse(it.url, """{"code":200,"results":{"recs":[$item]}}""")
        }
        http.onMatch({ "/comics?" in it.url }) {
            FakeHttpClientAdapter.htmlResponse(it.url, """{"code":200,"results":{"list":[$item],"total":1}}""")
        }
        http.onMatch({ "/ranks?" in it.url && "date_type=day" in it.url }) {
            FakeHttpClientAdapter.htmlResponse(it.url,
                """{"code":200,"results":{"list":[{"sort":2,"sort_last":6,"comic":$item}],"total":1}}""")
        }
        val home = RelamanhuaSitePlugin(http).feedSource.loadHome()
        assertEquals("work", home.sections.single { it.id == "recs" }.items.single().id)
        val rank = home.sections.single { it.id == "rank_day" }
        assertTrue(rank.isRanked)
        val ranked = rank.items.single()
        assertEquals("↑ 4 位", ranked.extra["badge"])
        assertEquals("上升", ranked.extra["filter.榜单变化"])
        assertEquals("阅读权限未知", ranked.extra["accessLabel"])
    }
}
