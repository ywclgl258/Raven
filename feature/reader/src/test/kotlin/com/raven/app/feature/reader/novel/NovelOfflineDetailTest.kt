package com.raven.app.feature.reader.novel

import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.download.file.OfflineFileManifest
import com.raven.app.core.media.download.file.OfflineFileUnit
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NovelOfflineDetailTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fullBookRequiresDurableFilesForReadChaptersAndRetainsCatalogOrder() {
        val chapters = (1..3).map { NovelChapterRef("c$it", "第${it}章", "https://example/ch/$it") }
        val folder = tempFolder.newFolder()
        val units = chapters.map { OfflineFileUnit(it.id, "ch_${it.id}.json") }
        val manifest = OfflineFileManifest("copynovel", "book", "NOVEL", "书", units = units)
        val offline = OfflineMediaHandle.OfflineNovel(folder.path, folder.path, manifest)
        units.drop(1).forEach { File(folder, it.fileName).writeText("downloaded") }

        assertEquals(chapters, chaptersForDownload(chapters, null))
        assertEquals(chapters, chaptersForDownload(chapters, offline))
        File(folder, units.first().fileName).writeText("downloaded")
        assertEquals(chapters, chaptersForDownload(chapters, offline.copy(manifest = manifest.copy(units = units.drop(1)))))
        assertTrue(chaptersForDownload(chapters, offline).isEmpty())
    }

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
