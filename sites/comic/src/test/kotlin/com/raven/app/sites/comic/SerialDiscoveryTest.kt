package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialDiscoveryTest {
    @Test
    fun onlyBilingualWnacgCategoriesAndTheFourExclusiveGuaziDimensionsAreGrouped() {
        val bilingual = WnacgSitePlugin.DESCRIPTOR.sections.filter { it.groupTitle == "双语分类" }
        assertEquals(setOf("5", "6", "7"), bilingual.map { it.id }.toSet())
        val dimensions = mapOf("cid" to "题材", "city" to "地区", "aud" to "受众", "end" to "连载状态")
        val guazi = GuazimanhuaSitePlugin.DESCRIPTOR.sections.filter { it.category.isNotBlank() }
        assertEquals(dimensions.values.toSet(), guazi.map { it.groupTitle }.toSet())
        guazi.forEach {
            assertEquals(it.id, it.category)
            assertEquals(dimensions[it.id.substringBefore('_')], it.groupTitle)
        }
    }

    @Test
    fun sharedRankPeriodsDeclareTheirFixedAudienceAndKeepTheFinishedSection() = runTest {
        val http = FakeHttpClientAdapter { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, """{"code":200,"results":{"total":0,"list":[]}}""")
        }
        val copy = MangacopySitePlugin(http)
        val rela = RelamanhuaSitePlugin(http)
        for ((descriptor, source) in listOf(copy.descriptor to copy.feedSource, rela.descriptor to rela.feedSource)) {
            assertTrue(descriptor.sections.any { it.id == "finish" })
            for (period in listOf("day", "week", "month", "total")) {
                val section = descriptor.sections.single { it.id == "rank_$period" }
                val feed = source.loadFeed(FeedRequest(siteId = descriptor.id, section = section.id))
                val url = requireNotNull(ComicUrl.parse(http.recordedRequests.last { "/ranks" in it.url }.url))
                assertEquals(period, url.queryParameter("date_type"))
                assertEquals("male", url.queryParameter("audience_type"))
                assertTrue(section.title.contains("男频"))
                assertEquals(section.title, feed.title)
            }
        }
    }

    @Test
    fun relaDiscoveryDoesNotPromiseFreeChaptersAndOnlyMarksActualImagesReadable() = runTest {
        val plugin = relaSite(locked = false)
        val home = plugin.feedSource.loadHome()
        val rank = plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.RELAMANHUA, section = "rank_day"))
        val latest = plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.RELAMANHUA, section = "latest"))
        val recs = home.sections.single { it.id == "recs" }
        assertFalse(recs.title.contains("免费"))
        for (item in listOf(recs.items.single(), rank.items.single(), latest.items.single())) {
            assertEquals("work", item.id)
            assertEquals("阅读权限未知", item.extra["accessLabel"])
        }
        val detail = plugin.gallerySource.loadGalleryDetail(recs.items.single().url)
        assertEquals("本章可读", detail.item.extra["accessLabel"])
        assertEquals(1, detail.pages.size)
    }

    @Test
    fun relaLockedPreviewIsNeitherACompleteChapterNorALoginPromise() = runTest {
        val plugin = relaSite(locked = true)
        val detail = plugin.gallerySource.loadGalleryDetail("https://www.hotmangasd.com/comic/work/chapter/first")
        assertEquals("本章受限", detail.item.extra["accessLabel"])
        assertEquals("true", detail.item.extra["chapterRestricted"])
        assertEquals(0, detail.pageCount)
        assertTrue(detail.pages.isEmpty())
        val failure = suspendRunCatching { plugin.loadChapterImages("work", "first", false) }.exceptionOrNull()
        assertTrue(failure is SiteException.Forbidden)
        assertFalse(failure?.message.orEmpty().contains("登录"))
    }

    private fun relaSite(locked: Boolean): RelamanhuaSitePlugin {
        val comic = """{"name":"Work","path_word":"work","free_type":1}"""
        val list = """{"total":1,"list":[$comic]}"""
        val http = FakeHttpClientAdapter { request ->
            val result = when {
                "/discoverIndex/" in request.url -> """{"recs":$list}"""
                "/comic2/" in request.url -> """{"comic":$comic}"""
                "/group/" in request.url -> """{"total":1,"list":[{"uuid":"first","name":"第一章"}]}"""
                "/chapter/" in request.url ->
                    """{"is_lock":$locked,"chapter":{"contents":[{"url":"https://cdn.example/page.webp"}]}}"""
                else -> list
            }
            FakeHttpClientAdapter.htmlResponse(request.url, """{"code":200,"results":$result}""")
        }
        return RelamanhuaSitePlugin(http)
    }

    @Test
    fun baozimhFollowsCanonicalChapterRedirectAndKeepsStablePageIds() = runTest {
        val http = FakeHttpClientAdapter()
        val redirected = CHAPTER.replace("/work/", "/work_ab12cd/")
        val second = redirected.replace("0_1.html", "0_1_2.html")
        val firstImage = """<amp-img class="comic-contain__item" src="https://s1.baozimh.com/1.jpg"></amp-img>"""
        val secondImage = firstImage.replace("1.jpg", "2.jpg")
        http.onUrlText(
            CHAPTER, """$firstImage<div class="next_chapter"><a href="$second">下一頁</a></div>""",
            finalUrl = redirected,
        )
        http.onUrlText(second, secondImage)
        val pages = BaozimhSitePlugin(http).loadChapterPages("work", "0_1", 0)
        assertEquals(listOf(CHAPTER, second), http.recordedRequests.map { it.url })
        assertEquals(2, pages.size)
        val originalSecond = CHAPTER.replace("0_1.html", "0_1_2.html")
        assertEquals("$originalSecond?offset=0#2", pages.last().pageUrl)
        http.onUrlText(originalSecond, secondImage, finalUrl = second)
        val reopened = BaozimhSitePlugin(http).resolveChapterPage(pages.last().pageUrl, forceReload = true)
        assertEquals(pages.last(), reopened)
    }

    @Test
    fun baozimhRejectsUntrustedRedirectsAndUnrelatedChapterAliases() = runTest {
        val image = """<amp-img class="comic-contain__item" src="https://s1.baozimh.com/1.jpg"></amp-img>"""
        for (target in listOf(
            CHAPTER.replace("tw.webmota.com", "example.org"),
            CHAPTER.replace("work", "other_abc123"),
            CHAPTER.replace("0_1.html", "0_2.html"),
        )) {
            val http = FakeHttpClientAdapter { FakeHttpClientAdapter.htmlResponse(target, image) }
            val error = suspendRunCatching { BaozimhSitePlugin(http).loadChapterPages("work", "0_1", 0) }.exceptionOrNull()
            assertTrue(error is SiteException.ParseError)
        }
    }

    @Test
    fun wnacgUsesCurrentCgCategoryAndKoreanTagIncludingSavedSectionIds() {
        val plugin = WnacgSitePlugin(FakeHttpClientAdapter())
        val cg = plugin.descriptor.sections.single { it.title == "CG画集" }
        assertEquals("2", cg.category)
        assertTrue(plugin.resolveFeedUrl(FeedRequest(SiteId.WNACG, section = cg.id)).endsWith("-cate-2.html"))
        val legacyCg = FeedRequest(SiteId.WNACG, section = "16", category = "16")
        assertEquals("CG画集", plugin.feedHeading(legacyCg))
        assertTrue(plugin.resolveFeedUrl(legacyCg).endsWith("-cate-2.html"))
        assertTrue(plugin.resolveFeedUrl(legacyCg.copy(section = null)).endsWith("-cate-16.html"))
        for (section in listOf("19", "20")) {
            val url = plugin.resolveFeedUrl(FeedRequest(SiteId.WNACG, section = section, page = 2))
            assertEquals("韓漫", plugin.parseFeedLink(url)?.query)
            assertEquals(2, plugin.parseFeedLink(url)?.page)
        }
    }

    @Test
    fun baozimhDeduplicatesTheSeamAndCanReloadOnlyTheMatchingSubpage() = runTest {
        val http = baoSite(emptyLast = false)
        val detail = BaozimhSitePlugin(http).gallerySource.loadGalleryDetail(CHAPTER)
        assertEquals(listOf(1, 2, 3), detail.pages.map { it.index })
        val reopened = baoSite(emptyLast = false)
        val page = BaozimhSitePlugin(reopened).gallerySource.resolvePageImage(
            detail.pages.last().pageUrl, preferOriginal = false, forceReload = true,
        )
        assertEquals(3, page.index)
        assertTrue(page.imageUrl.endsWith("/3.jpg"))
        assertTrue(reopened.recordedRequests.single().url.endsWith("/0_1_2.html"))
    }

    @Test
    fun baozimhEmptyLastPartCannotProduceACompletedChapter() = runTest {
        val source = BaozimhSitePlugin(baoSite(emptyLast = true)).gallerySource
        val error = suspendRunCatching { source.loadGalleryDetail(CHAPTER) }.exceptionOrNull()
        assertTrue(error is SiteException.ParseError && error.message.orEmpty().contains("不完整"))
    }

    private fun baoSite(emptyLast: Boolean) = FakeHttpClientAdapter { request ->
        val first = request.url.endsWith("/0_1.html")
        val link = if (first) {
            """<div class="next_chapter"><a href="/comic/chapter/work/0_1_2.html">下一頁</a></div>"""
        } else ""
        val ids = if (first) listOf(1, 2) else if (emptyLast) emptyList() else listOf(2, 3)
        val images = ids.joinToString("") {
            """<img class="comic-contain__item" src="https://s1.baozimh.com/scomic/work/0/1/$it.jpg">"""
        }
        FakeHttpClientAdapter.htmlResponse(request.url, """<div class="chapter-img">$images</div>$link""")
    }

    private companion object {
        const val CHAPTER = "https://tw.webmota.com/comic/chapter/work/0_1.html"
    }
}
