package com.raven.app.sites.video

import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HanimeDetailTagsTest {
    @Test
    fun `decoded tag wins over captions and duplicates collapse in page order`() {
        val tags = parseTags(
            """
            <a href="../search?tags%5B%5D=&amp;tags%5B%5D=Series+%282024%29#list">别名 (12)</a>
            <a>3D（2）</a>
            <a href="?tags[]=Series%20(2024)">另一个别名（3）</a>
            <a href="?tags[]=3D">3D (8)</a>
            """,
        )
        assertEquals(listOf("Series (2024)", "3D"), tags.map { it.label })
        assertEquals(listOf("Series (2024)", "3D"), tags.map { it.slug })
    }

    @Test
    fun `missing tag parameter strips only the final parenthesized count`() {
        val tags = parseTags(
            """
            <a>第2部 (重制版)（1,234）</a>
            <a href="?tags[]=#ignored">Series (2024) (2,345)</a>
            <a href="#?tags[]=wrong">2.5D（导演版）</a>
            <a>(12)</a>
            """,
        )
        assertEquals(listOf("第2部 (重制版)", "Series (2024)", "2.5D（导演版）"), tags.map { it.label })
    }

    @Test
    fun `rebuilt tag link round trips through resolver and search request`() = runTest {
        val tag = parseTags(
            """<a href="https://other.invalid/search?query=ignore&amp;tags%5B%5D=C%2B%2B+%26+3D">别名 (321)</a>""",
        ).single()
        assertEquals("C++ & 3D", tag.label)
        val http = FakeHttpClientAdapter()
        val plugin = HanimeSitePlugin(http, InMemorySiteSessionStore())
        val request = (plugin.linkResolver.resolve(tag.url) as ResolvedLink.Feed).request
        assertEquals(SearchScope.TAG, request.scope)
        assertEquals(tag.label, request.query)

        val searchUrl = "${HanimeSitePlugin.BASE_URL}/search?tags%5B%5D=C%2B%2B+%26+3D"
        http.onGet(searchUrl, body = "<html><h1>Search</h1></html>")
        plugin.searchSource.search(request)
        assertEquals(searchUrl, http.requests.single().url)
    }

    @Test
    fun `site action links are filtered and leading hash markers are stripped from labels only`() {
        val tags = parseTags(
            """
            <a href="?tags[]=add">add</a>
            <a href="?tags[]=remove">Remove</a>
            <a href="?tags[]=%23+%E7%BB%9D%E5%8C%BA%E9%9B%B6"># 绝区零 (12)</a>
            <a href="?tags[]=%23+%E7%BB%9D%E5%8C%BA%E9%9B%B6">重复标签</a>
            """,
        )
        assertEquals(listOf("绝区零"), tags.map { it.label })
        assertEquals(listOf("# 绝区零"), tags.map { it.slug })
        assertTrue(tags.single().url.endsWith("/search?tags%5B%5D=%23+%E7%BB%9D%E5%8C%BA%E9%9B%B6"))
        assertEquals("https", java.net.URI.create(tags.single().url).scheme)
    }

    private fun parseTags(anchors: String) = HanimeSitePlugin.parseDetail(
        Jsoup.parse("""<video src="/clip.mp4"></video><div class="single-video-tag">$anchors</div>"""),
        "${HanimeSitePlugin.BASE_URL}/watch?v=1",
    ).tags
}
