package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.novel.NovelImportLimits
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import kotlinx.serialization.json.Json

/**
 * Reads a locally imported novel through the same [NovelSource] abstraction as site novels, so
 * `NovelDetailViewModel` / `NovelReaderViewModel` render it with zero new reader UI.
 *
 * Chapter URLs use `ravenlocal://<bookId>/<chapterIndex>`; the book id maps to a library folder.
 */
class LocalNovelStore(
    private val catalog: LocalLibraryCatalog,
    private val bookIdOf: (String) -> String? = { LocalLibraryImporter.parseLocalBookId(it) },
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun chapterUrl(bookId: String, chapterIndex: Int): String = "ravenlocal://$bookId/$chapterIndex"

    fun asSource(bookId: String): NovelSource? {
        val book = catalog.getBook(bookId)?.takeIf { it.kind.isNovel } ?: return null
        val item = catalog.toMediaItem(book)
        return LocalNovelSource(book, item)
    }

    fun resolveSource(url: String): NovelSource? {
        val id = bookIdOf(url) ?: return null
        return asSource(id)
    }

    fun readChapter(bookId: String, chapterIndex: Int): LocalNovelChapter? {
        val book = catalog.getBook(bookId)?.takeIf { it.kind.isNovel } ?: return null
        val name = book.files.getOrNull(chapterIndex) ?: return null
        val dir = catalog.bookFolder(bookId)
        val file = File(dir, name)
        if (!StorageRootManager.directChild(dir, file) || !file.isFile) return null
        return suspendRunCatching { json.decodeFromString(LocalNovelChapter.serializer(), file.readText()) }
            .onFailure { RavenLog.w("LocalNovelStore", "Unable to read local novel chapter", it) }
            .getOrNull()
    }

    private inner class LocalNovelSource(
        private val book: LocalBook,
        private val item: MediaItem,
    ) : NovelSource {
        override suspend fun loadNovelDetail(url: String): NovelDetail {
            val chapters = book.files.mapIndexed { index, _ ->
                val title = readChapter(book.id, index)?.title ?: "第 ${index + 1} 章"
                NovelChapterRef(id = index.toString(), title = title, url = chapterUrl(book.id, index))
            }
            return NovelDetail(
                item = item,
                authors = item.author?.let { listOf(it) }.orEmpty(),
                volumes = listOf(NovelVolume(title = book.title, chapters = chapters)),
            )
        }

        override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
            val index = chapterUrl.substringAfterLast('/').toIntOrNull() ?: error("无效的本地章节地址")
            val chapter = readChapter(book.id, index) ?: error("本地章节不存在，请重新导入")
            return NovelChapterContent(
                siteId = SiteId.LOCAL,
                novelId = book.id,
                chapterId = index.toString(),
                title = chapter.title,
                url = chapterUrl,
                blocks = chapter.paragraphs.take(NovelImportLimits.MAX_CHAPTER_CHARS).map(NovelContentBlock::Paragraph),
                prevChapterUrl = if (index > 0) chapterUrl(book.id, index - 1) else null,
                nextChapterUrl = if (index < book.files.lastIndex) chapterUrl(book.id, index + 1) else null,
            )
        }
    }
}
