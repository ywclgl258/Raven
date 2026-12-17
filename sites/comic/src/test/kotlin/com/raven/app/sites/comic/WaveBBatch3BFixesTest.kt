package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wave B Batch 3B 回归：拷贝/热辣/漫蛙2/包子/嗨皮/瓜子 的搜索与筛选缺陷修复。
 */
class WaveBBatch3BFixesTest {

    private fun jsonResp(req: SiteHttpRequest, body: String): SiteHttpResponse =
        FakeHttpClientAdapter.htmlResponse(req.url, body)

    // -------------------------------------------------------------------------
    // Mangacopy：作者 slug 探测失败 / 无同名作者时退回作者向检索，绝不传原始显示名
    // -------------------------------------------------------------------------

    @Test
    fun `mangacopy falls back to author search endpoint when probe finds no exact name`() = runTest {
        val http = FakeHttpClientAdapter()
        // 探测结果不含精确同名作者 -> 不允许 author=<显示名>，退回 search/comic?q_type=author 分页。
        http.onMatch({ req -> req.url.contains("/api/v3/search/comic") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":0,"list":[]}}""")
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":0,"list":[]}}""")
        }

        val page = MangacopySitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.MANGACOPY, query = "不存在作者", scope = SearchScope.AUTHOR),
        )

        assertTrue(page.items.isEmpty())
        val comics = http.recordedRequests.filter { it.url.contains("/api/v3/comics") }
        assertTrue(
            "raw display name must never reach comics?author=, got ${comics.map { it.url }}",
            comics.none { it.url.contains("author=") },
        )
        val probe = http.recordedRequests.filter { it.url.contains("/api/v3/search/comic") }
        assertEquals("one probe + one paginated author search", 2, probe.size)
        assertTrue("fallback must stay on the author channel", probe.last().url.contains("q_type=author"))
        assertTrue("fallback must use the full page size", probe.last().url.contains("limit=30"))
    }

    // -------------------------------------------------------------------------
    // Relamanhua：作者 slug 解析与拷贝同源 + 空列表合法空页 + TAG 空页退回全文检索
    // -------------------------------------------------------------------------

    @Test
    fun `relamanhua resolves author slug via search probe and falls back to author channel`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/api/v3/search/comic") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"total":1,"list":[
                  {"name":"合樂之音","path_word":"heyuezhiying","author":[{"name":"伊緒直道","path_word":"yixuzhidao"}]}
                ]}}""",
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"total":1,"offset":0,"list":[{"name":"合樂之音","path_word":"heyuezhiying","author":[{"name":"伊緒直道","path_word":"yixuzhidao"}]}]}}""",
            )
        }

        val page = RelamanhuaSitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.RELAMANHUA, query = "伊緒直道", scope = SearchScope.AUTHOR),
        )

        assertEquals("heyuezhiying", page.items.single().id)
        val authorReq = http.recordedRequests.single { it.url.contains("/api/v3/comics") }
        assertTrue("must use resolved slug, got ${authorReq.url}", authorReq.url.contains("author=yixuzhidao"))
        assertFalse("must not filter by raw display name", authorReq.url.contains("author=%E4%BC%8A"))
    }

    @Test
    fun `relamanhua accepts empty list as a real empty feed page`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":30,"offset":60,"list":[]}}""")
        }
        val page = RelamanhuaSitePlugin(http).feedSource.loadFeed(
            FeedRequest(siteId = SiteId.RELAMANHUA, section = "latest", page = 3),
        )
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test
    fun `relamanhua tag scope falls back to text search when theme route is empty`() = runTest {
        val http = FakeHttpClientAdapter()
        // 「猎奇」不在题材目录里，ASCII 猜测 slug 拿到 0 条 -> 退回 search/comic 全文检索。
        http.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":0,"list":[]}}""")
        }
        http.onMatch({ req -> req.url.contains("/api/v3/search/comic") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"total":1,"offset":0,"list":[{"name":"猎奇Hits","path_word":"lieqi-hits"}]}}""",
            )
        }

        val page = RelamanhuaSitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.RELAMANHUA, query = "猎奇", scope = SearchScope.TAG),
        )

        assertEquals("lieqi-hits", page.items.single().id)
        assertTrue(http.recordedRequests.any { it.url.contains("/api/v3/search/comic") && it.url.contains("q=%E7%8C%8E%E5%A5%87") })
    }

    // -------------------------------------------------------------------------
    // Mangacopy & Relamanhua：空关键词 + CATEGORY 路由到题材列表
    // -------------------------------------------------------------------------

    @Test
    fun `copy and hot route empty query with category filter to the theme listing`() = runTest {
        val copyHttp = FakeHttpClientAdapter()
        copyHttp.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":1,"offset":0,"list":[{"name":"奇幻作","path_word":"qh-1"}]}}""")
        }
        val copyPage = MangacopySitePlugin(copyHttp).searchSource.search(
            FeedRequest(siteId = SiteId.MANGACOPY, advancedFilters = AdvancedSearchFilters(category = "奇幻")),
        )
        assertEquals("qh-1", copyPage.items.single().id)
        assertTrue(copyHttp.recordedRequests.single { it.url.contains("/api/v3/comics") }.url.contains("theme=qihuan"))

        val hotHttp = FakeHttpClientAdapter()
        hotHttp.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":1,"offset":0,"list":[{"name":"奇幻热","path_word":"qh-2"}]}}""")
        }
        val hotPage = RelamanhuaSitePlugin(hotHttp).searchSource.search(
            FeedRequest(siteId = SiteId.RELAMANHUA, advancedFilters = AdvancedSearchFilters(category = "奇幻")),
        )
        assertEquals("qh-2", hotPage.items.single().id)
        assertTrue(hotHttp.recordedRequests.single { it.url.contains("/api/v3/comics") }.url.contains("theme=qihuan"))
    }

    @Test
    fun `copy and hot tag page-one empty theme route falls back to text search on page one`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/api/v3/comics") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":0,"list":[]}}""")
        }
        http.onMatch({ req -> req.url.contains("/api/v3/search/comic") }) { req ->
            jsonResp(req, """{"code":200,"results":{"total":1,"offset":0,"list":[{"name":"AiHits","path_word":"ai-hits"}]}}""")
        }
        val page = MangacopySitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.MANGACOPY, query = "爱情", scope = SearchScope.TAG),
        )
        assertEquals("ai-hits", page.items.single().id)
    }

    // -------------------------------------------------------------------------
    // Manwa2：约束请求绝不静默降级为未过滤 HTML；data:null 是空结果
    // -------------------------------------------------------------------------

    @Test
    fun `manwa2 surfaces the real error instead of unfiltered html fallback for tag section`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://manwauu.cc/cate?page=1", "<html></html>")
        http.onMatch({ req -> req.url == "https://manwauu.cc/api/cate" }) { req ->
            SiteHttpResponse(code = 500, finalUrl = req.url, body = "boom".toByteArray())
        }
        // 未过滤的最新列表仍然允许 HTML 兜底。
        val latestError = runCatching {
            Manwa2SitePlugin(http).feedSource.loadFeed(FeedRequest(siteId = SiteId.MANWA2, section = "latest"))
        }.exceptionOrNull()
        assertTrue("unfiltered latest falls back to html and fails on empty markup", latestError is SiteException.ParseError)

        // 带 tag 约束时必须抛出 API 的真实错误（500），而不是未过滤兜底。
        val tagError = runCatching {
            Manwa2SitePlugin(http).searchSource.search(
                FeedRequest(siteId = SiteId.MANWA2, query = "纯爱", scope = SearchScope.TAG),
            )
        }.exceptionOrNull()
        assertNotNull("constrained request must fail loudly", tagError)
        assertTrue("expected the real API error, got $tagError", tagError?.message?.contains("500") == true)
        assertFalse(
            "must not fall back to unfiltered html parse",
            tagError?.message?.contains("列表结构不可识别") == true,
        )
    }

    @Test
    fun `manwa2 returns empty search page for data null and empty list`() = runTest {
        for (dataJson in listOf("null", "[]")) {
            val http = FakeHttpClientAdapter()
            http.onUrlText("https://manwauu.cc/cate?page=1", "<html></html>")
            http.onMatch({ req -> req.url.startsWith("https://manwauu.cc/api/search") }) { req ->
                jsonResp(req, """{"code":200,"data":$dataJson}""")
            }
            val page = Manwa2SitePlugin(http).searchSource.search(
                FeedRequest(siteId = SiteId.MANWA2, query = "无声", page = 2),
            )
            assertTrue("data=$dataJson must be an empty page", page.items.isEmpty())
            assertFalse(page.hasMore)
        }
    }

    @Test
    fun `manwa2 empty query with category routes to api cate tag filter`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://manwauu.cc/cate?page=1", "<html></html>")
        var payload = ""
        http.onMatch({ req -> req.url == "https://manwauu.cc/api/cate" }) { req ->
            payload = req.body?.toString(Charsets.UTF_8).orEmpty()
            jsonResp(
                req,
                """{"code":200,"data":{"total":1,"list":[{"id":9,"title":"分类命中","pic":"/en_images/cover/9.webp"}]}}""",
            )
        }
        val page = Manwa2SitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.MANWA2, advancedFilters = AdvancedSearchFilters(category = "纯爱")),
        )
        assertEquals("9", page.items.single().id)
        assertTrue("expected tag constraint in payload, got $payload", payload.contains("\"tag\":\"纯爱\""))
    }

    @Test
    fun `manwa2 parser keeps absolute hrefs and prefixes relative ones`() {
        val plugin = Manwa2SitePlugin(FakeHttpClientAdapter())
        val doc = Jsoup.parse(
            """
            <html><body>
              <a href="/comic/111" title="相对路径"></a>
              <a href="https://other.example/comic/222" title="绝对路径"></a>
              <a href="http://legacy.example/comic/333" title="旧绝对路径"></a>
            </body></html>
            """.trimIndent(),
            "https://manwauu.cc",
        )
        val items = plugin.parser.parseCateHtmlCards(doc, "manwauu.cc")
        assertEquals(listOf("111", "222", "333"), items.map { it.id })
    }

    // -------------------------------------------------------------------------
    // Baozimh：空关键词 + CATEGORY 路由到 /list/<value>；绝对链接防护
    // -------------------------------------------------------------------------

    @Test
    fun `baozimh routes empty query category filter to the list page`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.endsWith("/list/dushi") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                """
                <html><body>
                  <div class="comics-card">
                    <a class="comics-card__poster" href="/comic/dushi-1"><amp-img src="/cover/1.jpg"></amp-img></a>
                    <h3 class="comics-card__title">都市命中</h3>
                  </div>
                </body></html>
                """.trimIndent(),
            )
        }
        val page = BaozimhSitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.BAOZIMH, advancedFilters = AdvancedSearchFilters(category = "都市")),
        )
        assertEquals("dushi-1", page.items.single().id)
        assertTrue(http.recordedRequests.single().url.endsWith("/list/dushi"))
    }

    @Test
    fun `baozimh parser keeps absolute hrefs and prefixes relative ones`() {
        val plugin = BaozimhSitePlugin(FakeHttpClientAdapter())
        val doc = Jsoup.parse(
            """
            <html><body>
              <div class="comics-card">
                <a class="comics-card__poster" href="/comic/rel-1"></a>
                <h3 class="comics-card__title">相对卡</h3>
              </div>
              <div class="comics-card">
                <a class="comics-card__poster" href="https://static-tw.baozimh.com/comic/abs-2"></a>
                <h3 class="comics-card__title">绝对卡</h3>
              </div>
            </body></html>
            """.trimIndent(),
            "https://tw.webmota.com",
        )
        val items = plugin.parser.parseCardElements(doc, "tw.webmota.com")
        assertEquals(listOf("rel-1", "abs-2"), items.map { it.id })
    }

    // -------------------------------------------------------------------------
    // Hipmh：slug 允许点号但拒绝 . / ..；空作者档案与超页空列表是合法空页
    // -------------------------------------------------------------------------

    @Test
    fun `hipmh slug accepts dots and dotted titles but rejects traversal`() {
        assertTrue(validHipSlug("Dr.Stone"))
        assertTrue(validHipSlug("A.B"))
        assertFalse(validHipSlug("."))
        assertFalse(validHipSlug(".."))
        assertFalse(validHipSlug("a/b"))
        assertFalse(validHipSlug("a?b"))
    }

    @Test
    fun `hipmh resolves dotted author archive links`() {
        val url = "${HipmhSitePlugin.BASE_URL}/author/Dr.Stone"
        val plugin = HipmhSitePlugin(FakeHttpClientAdapter())
        val link = plugin.linkResolver.resolve(url) as? com.raven.app.core.sitespi.ResolvedLink.Feed
        assertNotNull("dotted slug must resolve, got null for $url", link)
        assertEquals("Dr.Stone", link?.request?.query)
        assertNull(plugin.linkResolver.resolve("${HipmhSitePlugin.BASE_URL}/author/.."))
    }

    @Test
    fun `hipmh empty author archive is an empty page not a parse error`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText(
            "${HipmhSitePlugin.BASE_URL}/author/Dr.Stone",
            "<html><body><div class='work-list-empty'>暫無作品</div></body></html>",
        )
        val page = HipmhSitePlugin(http).feedSource.loadFeed(
            FeedRequest(siteId = SiteId.HIPMH, section = "author", query = "Dr.Stone"),
        )
        assertTrue(page.items.isEmpty())
    }

    @Test
    fun `hipmh empty items beyond page one is an empty page not a parse error`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("/v1/mangas") }) { req ->
            jsonResp(req, """{"code":200,"data":{"page":2,"items":[]}}""")
        }
        val page = HipmhSitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.HIPMH, query = "无结果词", page = 2),
        )
        assertTrue(page.items.isEmpty())
    }

    // -------------------------------------------------------------------------
    // Guazi：宽松分页比较 + 空状态优先于侧栏推荐
    // -------------------------------------------------------------------------

    @Test
    fun `guazi pagination tolerates added or omitted default params`() {
        val routing = GuaziRouting(GuazimanhuaSitePlugin.DESCRIPTOR)
        val base = "https://www.guazimanhua.com/category.php?cid=41&sort=update"
        val doc = Jsoup.parse(
            """
            <html><body>
              <a href="https://www.guazimanhua.com/category.php?cid=41&sort=update&page=2">2</a>
            </body></html>
            """.trimIndent(),
            base,
        )
        assertTrue("exact params must match", routing.hasNextPage(doc, "$base&page=1", 1))
        // 服务端省略 sort=update（第 1 页带默认参数，第 2 页省略）不能截断分页。
        val trimmed = Jsoup.parse(
            """<html><body><a href="https://www.guazimanhua.com/category.php?cid=41&page=2">2</a></body></html>""",
            base,
        )
        assertTrue("omitted default sort must not truncate", routing.hasNextPage(trimmed, "$base&page=1", 1))
        // 默认列表（URL 无 cid）与服务端下一页链接补上默认 cid=0：不能截断分页。
        val uncategorized = "https://www.guazimanhua.com/category.php?sort=update&page=1"
        val decorated = Jsoup.parse(
            """<html><body><a href="https://www.guazimanhua.com/category.php?sort=update&cid=0&page=2">2</a></body></html>""",
            uncategorized,
        )
        assertTrue("added default params must not truncate", routing.hasNextPage(decorated, uncategorized, 1))
        // 真实过滤变化（不同 cid）仍然截断。
        val changed = Jsoup.parse(
            """<html><body><a href="https://www.guazimanhua.com/category.php?cid=99&page=2">2</a></body></html>""",
            base,
        )
        assertFalse(routing.hasNextPage(changed, "$base&page=1", 1))
    }

    @Test
    fun `guazi empty-state page wins over sidebar recommendation cards`() = runTest {
        val http = FakeHttpClientAdapter()
        // 关键词空结果页：正文没有卡片，但侧栏渲染了推荐卡片（老解析器会误报 3 条结果）。
        http.onMatch({ req -> req.url.contains("category.php") && req.url.contains("keyword=") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                """
                <html><body>
                  <div class="empty-state">未找到相关漫画</div>
                  <aside><a href="/comic.php?id=501" title="侧栏推荐">侧栏推荐</a></aside>
                </body></html>
                """.trimIndent(),
            )
        }
        val page = GuazimanhuaSitePlugin(http).searchSource.search(
            FeedRequest(siteId = SiteId.GUAZIMANHUA, query = "不存在的书"),
        )
        assertTrue("sidebar recs must not leak into an empty search, got ${page.items.map { it.id }}", page.items.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test
    fun `guazi keyword page without cards or empty marker still fails loudly`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ req -> req.url.contains("category.php") && req.url.contains("keyword=") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "<html><body><div>什么都没有的页面</div></body></html>")
        }
        val error = runCatching {
            GuazimanhuaSitePlugin(http).searchSource.search(FeedRequest(siteId = SiteId.GUAZIMANHUA, query = "解析失配"))
        }.exceptionOrNull()
        assertTrue("parser drift must surface as ParseError, got $error", error is SiteException.ParseError)
    }

}
