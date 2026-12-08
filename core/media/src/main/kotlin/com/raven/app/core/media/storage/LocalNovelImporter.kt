package com.raven.app.core.media.storage

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.novel.EpubNovelParser
import com.raven.app.core.media.novel.NovelImportBook
import com.raven.app.core.media.novel.NovelTextDecoding
import com.raven.app.core.media.novel.TxtNovelParser
import com.raven.app.core.model.MediaKind
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Writes an imported EPUB/TXT novel into the shared local-library layout:
 *
 * ```
 * <bookId>/book.json                 LocalBook(kind = NOVEL, files = chapter file names)
 * <bookId>/chapter_0.json            one [LocalNovelChapter] per spine entry / TXT chapter
 * <bookId>/cover.jpg                 optional cover copied from the EPUB
 * ```
 *
 * Readers go through [LocalNovelStore], which uses the same `NovelSource` abstraction as site
 * novels. No filesystem extraction of the EPUB archive happens, so zip-slip is impossible.
 */
class LocalNovelImporter(
    private val catalog: LocalLibraryCatalog,
    private val clockMs: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val epub = EpubNovelParser()

    suspend fun importEpub(title: String, input: InputStream, onProgress: (String) -> Unit): LocalBook {
        onProgress("正在解析 EPUB 结构…")
        val parsed = epub.parse(input)
        return write(parsed, title.ifBlank { parsed.title }, onProgress)
    }

    suspend fun importTxt(title: String, input: InputStream, onProgress: (String) -> Unit): LocalBook {
        onProgress("正在识别 TXT 编码…")
        val raw = input.use { it.readBytes() }
        check(raw.size <= MAX_TXT_BYTES) { "TXT 文件超过 64 MiB 上限" }
        val parsed = TxtNovelParser.parse(NovelTextDecoding.decode(raw), fallbackTitle = title.ifBlank { "本地小说" })
        return write(parsed, title.ifBlank { parsed.title }, onProgress)
    }

    private fun write(book: NovelImportBook, title: String, onProgress: (String) -> Unit): LocalBook {
        val id = bookId(book, title)
        val staging = File(catalog.root, "${OrphanedImportStaging.PREFIX}novel_${java.util.UUID.randomUUID()}")
        check(staging.mkdirs()) { "无法创建小说导入临时目录" }
        try {
            val chapterFiles = book.chapters.mapIndexed { index, chapter ->
                val file = File(staging, "chapter_$index.json")
                file.writeText(
                    json.encodeToString(
                        LocalNovelChapter.serializer(),
                        LocalNovelChapter(index, chapter.title.take(80), chapter.paragraphs),
                    ),
                )
                file.name
            }
            val coverName = book.coverBytes?.let { bytes ->
                val ext = book.coverExtension.takeIf { it.isNotBlank() && it.length <= 5 } ?: "jpg"
                File(staging, "cover.$ext").also { it.writeBytes(bytes) }.name
            }.orEmpty()
            val bytes = staging.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val manifest = LocalBook(
                id = id,
                title = title.take(LOCAL_IMPORT_TITLE_LIMIT),
                files = chapterFiles,
                bytes = bytes,
                importedAt = clockMs(),
                kind = MediaKind.NOVEL,
                thumbFileName = coverName,
            )
            catalog.writeManifest(staging, manifest)
            synchronized(this) {
                val existing = catalog.getBook(id)
                if (existing != null && existing.kind != MediaKind.NOVEL) error("同名本地内容已存在")
                if (existing != null && catalog.isNovelComplete(id)) return existing
                val destination = catalog.bookFolder(id)
                check(StorageRootManager.directChild(catalog.root, destination)) { "无法保存本地小说" }
                AtomicFiles.publishDirectory(staging, destination, "无法保存本地小说")
                catalog.refresh()
                return manifest
            }
        } finally {
            runCatching { if (staging.exists()) catalog.deleteFolder(staging) }
                .onFailure { RavenLog.w("LocalNovelImporter", "Unable to remove novel import staging", it) }
        }
    }

    /** Stable id so re-importing the same title+size does not duplicate the library entry. */
    private fun bookId(book: NovelImportBook, title: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(title.trim().lowercase(Locale.ROOT).toByteArray())
        digest.update(book.chapters.size.toString().toByteArray())
        digest.update(book.chapters.sumOf { it.paragraphs.sumOf(String::length) }.toString().toByteArray())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_TXT_BYTES: Int = 64 * 1024 * 1024
    }
}

/** One imported novel chapter as persisted under the local-library book folder. */
@Serializable
data class LocalNovelChapter(
    val index: Int,
    val title: String,
    val paragraphs: List<String>,
)
