package com.raven.app.core.media.novel

import com.raven.app.core.media.storage.IndexedEntry
import com.raven.app.core.media.storage.archiveEntry
import com.raven.app.core.media.storage.archiveOperation
import com.raven.app.core.media.storage.withIndexedArchive
import java.io.File
import java.io.InputStream

/** EPUB 2/3. Production imports consume one chapter at a time via [read]. */
class EpubNovelParser {
    fun parse(input: InputStream): NovelImportBook {
        val chapters = mutableListOf<NovelImportChapter>()
        var cover: ByteArray? = null
        val metadata = read(input, {}, chapters::add) { archive, entry, _ ->
            cover = entry.read(archive) { it.readBytes() }
        }
        return NovelImportBook(metadata.title, metadata.author, cover, metadata.coverExtension, chapters)
    }

    internal data class Metadata(val title: String, val author: String, val coverExtension: String)

    internal fun read(
        input: InputStream,
        checkActive: () -> Unit,
        onChapter: (NovelImportChapter) -> Unit,
        onCover: (File, IndexedEntry, String) -> Unit,
    ): Metadata = withIndexedArchive(input, NovelImportLimits.MAX_TOTAL_BYTES, checkActive) { archive ->
        val (metadata, cover, chapters) = archive.archiveOperation(745) {
            val title = text().takeNovelText(NovelImportLimits.MAX_TITLE_LENGTH).ifBlank { "未命名书籍" }
            val author = text().takeNovelText(NovelImportLimits.MAX_TITLE_LENGTH)
            val image = if (flag()) archiveEntry() else null
            val ext = image?.name?.substringAfterLast('/')?.substringAfterLast('.', "").orEmpty()
            val spine = List(count(20)) { archiveEntry() }
            Triple(Metadata(title, author, ext), image, spine)
        }
        var count = 0
        for (entry in chapters) {
            checkActive()
            val paragraphs = entry.paragraphs(archive)
            if (paragraphs.isEmpty()) continue
            onChapter(NovelImportChapter(entry.name, paragraphs.first().takeNovelText(80), paragraphs))
            count++
        }
        check(count > 0) { "EPUB 中没有可读的正文" }
        checkActive()
        if (cover != null) onCover(archive, cover, metadata.coverExtension)
        metadata
    }
}
