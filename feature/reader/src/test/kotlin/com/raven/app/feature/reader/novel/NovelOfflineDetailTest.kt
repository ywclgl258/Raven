package com.raven.app.feature.reader.novel

import com.raven.app.core.media.download.file.OfflineFileManifest
import com.raven.app.core.media.download.file.OfflineFileUnit
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelOfflineDetailTest {
    @Test
    fun `rebuilds novel detail and chapter titles from the offline manifest`() {
        val manifest = OfflineFileManifest(
            siteId = "copynovel",
            mediaId = "book-1",
            kind = "NOVEL",
            title = "离线小说",
            coverUrl = "https://example/cover.jpg",
            url = "https://example/book/1",
            description = "作品简介",
            authors = listOf(AuthorRef("a1", "作者")),
            tags = listOf(TagRef("romance", "Romance", "tag")),
            units = listOf(
                OfflineFileUnit("c1", "ch_c1.json", url = "https://example/ch/1", label = "第一章"),
                OfflineFileUnit("c2", "ch_c2.json", url = "https://example/ch/2", label = ""),
            ),
        )

        val detail = buildOfflineNovelDetail(
            RavenRoute.NovelDetail("copynovel", "book-1", "https://example/book/1", "路由标题", ""),
            SiteId.of("copynovel"),
            manifest,
            cachedChapterIds = emptyList(),
        )

        assertEquals("离线小说", detail.item.title)
        assertEquals("作品简介", detail.description)
        assertEquals(listOf(AuthorRef("a1", "作者")), detail.authors)
        assertEquals(listOf(TagRef("romance", "Romance", "tag")), detail.tags)
        assertEquals(listOf("已下载章节"), detail.volumes.map { it.title })
        assertEquals(listOf("c1", "c2"), detail.allChapters.map { it.id })
        assertEquals(listOf("第一章", "ch_c2.json"), detail.allChapters.map { it.title })
    }

    @Test
    fun `falls back to cached chapter ids when the manifest has no units`() {
        val detail = buildOfflineNovelDetail(
            RavenRoute.NovelDetail("copynovel", "book-2", "https://example/book/2", "旧书", ""),
            SiteId.of("copynovel"),
            manifest = null,
            cachedChapterIds = listOf("ch1", "ch2"),
        )

        assertEquals("旧书", detail.item.title)
        assertEquals(listOf("ch1", "ch2"), detail.allChapters.map { it.id })
        assertTrue(detail.allChapters.all { it.url.isEmpty() })
    }
}
