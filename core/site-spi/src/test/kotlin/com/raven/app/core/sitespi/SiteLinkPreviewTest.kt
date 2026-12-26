package com.raven.app.core.sitespi

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SiteLinkPreviewTest {

    private fun fakePlugin(
        id: SiteId,
        displayName: String,
        host: String,
        primaryKind: MediaKind,
        resolve: (String) -> ResolvedLink?,
    ): SitePlugin = object : SitePlugin {
        override val descriptor: SiteDescriptor = SiteDescriptor(
            id = id,
            displayName = displayName,
            primaryKind = primaryKind,
            defaultHost = host,
        )
        override val linkResolver: LinkResolver = object : LinkResolver {
            override fun canHandle(url: String): Boolean = url.contains(host)
            override fun canonicalize(url: String): String = url
            override fun resolve(url: String): ResolvedLink? = resolve(url)
        }
    }

    @Test
    fun `displayKindLabel covers all ResolvedLink subtypes for detailed mode`() {
        val site = SiteId.IWARA
        assertEquals("视频", ResolvedLink.Video(site, "v1", "https://example.test/v/1").displayKindLabel())
        assertEquals("音声", ResolvedLink.Audio(site, "a1", "https://example.test/a/1").displayKindLabel())
        assertEquals("漫画 / 图集", ResolvedLink.Gallery(site, "g1", "https://example.test/g/1").displayKindLabel())
        assertEquals(
            "图集 · 第 3 页",
            ResolvedLink.Gallery(site, "g1", "https://example.test/g/1", pageIndex = 3).displayKindLabel(),
        )
        assertEquals("站点列表 / 标签", ResolvedLink.Feed(FeedRequest(siteId = site)).displayKindLabel())
        assertEquals(
            "站点目录",
            ResolvedLink.Directory(site, "tags", "https://example.test/tags").displayKindLabel(),
        )
        assertEquals("轻小说", ResolvedLink.Novel(site, "n1", "https://example.test/n/1").displayKindLabel())
        assertEquals(
            "轻小说 · 章节",
            ResolvedLink.Novel(site, "n1", "https://example.test/n/1", chapterId = "c1").displayKindLabel(),
        )
    }

    @Test
    fun `displayKindLabel covers all ResolvedLink subtypes for compact mode`() {
        val site = SiteId.NHENTAI
        assertEquals("视频", ResolvedLink.Video(site, "v1", "https://example.test/v/1").displayKindLabel(detailed = false))
        assertEquals("音声", ResolvedLink.Audio(site, "a1", "https://example.test/a/1").displayKindLabel(detailed = false))
        assertEquals(
            "图集",
            ResolvedLink.Gallery(site, "g1", "https://example.test/g/1").displayKindLabel(detailed = false),
        )
        assertEquals(
            "图集",
            ResolvedLink.Gallery(site, "g1", "https://example.test/g/1", pageIndex = 5).displayKindLabel(detailed = false),
        )
        assertEquals(
            "站点列表",
            ResolvedLink.Feed(FeedRequest(siteId = site)).displayKindLabel(detailed = false),
        )
        assertEquals(
            "站点目录",
            ResolvedLink.Directory(site, "artists", "https://example.test/artists").displayKindLabel(detailed = false),
        )
        assertEquals(
            "轻小说",
            ResolvedLink.Novel(site, "n1", "https://example.test/n/1").displayKindLabel(detailed = false),
        )
        assertEquals(
            "轻小说",
            ResolvedLink.Novel(site, "n1", "https://example.test/n/1", chapterId = "c2").displayKindLabel(detailed = false),
        )
    }

    @Test
    fun `resolveLinkPreview maps matched links using detailed labels and returns null otherwise`() {
        val galleryPlugin = fakePlugin(
            id = SiteId.NHENTAI,
            displayName = "nhentai",
            host = "nhentai.net",
            primaryKind = MediaKind.COMIC,
        ) { url -> ResolvedLink.Gallery(SiteId.NHENTAI, "177013", url, pageIndex = 2) }
        val novelPlugin = fakePlugin(
            id = SiteId.LINOVELIB,
            displayName = "Linovelib",
            host = "linovelib.com",
            primaryKind = MediaKind.NOVEL,
        ) { url -> ResolvedLink.Novel(SiteId.LINOVELIB, "100", url, chapterId = "ch-1") }

        val registry = SiteRegistry(listOf(galleryPlugin, novelPlugin))

        val galleryPreview = registry.resolveLinkPreview("推荐看 https://nhentai.net/g/177013/2/")
        assertNotNull(galleryPreview)
        assertEquals(SiteId.NHENTAI, galleryPreview?.siteId)
        assertEquals("nhentai", galleryPreview?.siteLabel)
        assertEquals("图集 · 第 2 页", galleryPreview?.kindLabel)
        assertEquals(ResolvedLink.Gallery(SiteId.NHENTAI, "177013", "https://nhentai.net/g/177013/2/", pageIndex = 2), galleryPreview?.link)

        val novelPreview = registry.resolveLinkPreview("https://linovelib.com/novel/100/1.html")
        assertNotNull(novelPreview)
        assertEquals(SiteId.LINOVELIB, novelPreview?.siteId)
        assertEquals("Linovelib", novelPreview?.siteLabel)
        assertEquals("轻小说 · 章节", novelPreview?.kindLabel)

        assertNull(registry.resolveLinkPreview("https://unknown.example/item/1"))
        assertNull(registry.resolveLinkPreview("没有链接的纯文本"))
    }
}
