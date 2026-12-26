package com.raven.app.core.media.storage

import com.raven.app.core.common.sortedByNaturalName
import com.raven.app.core.common.formatByteSize
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.reader.ImageStructureValidator
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.MIN_FREE_SPACE_BOOK_BYTES
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.THUMB_FILE_NAME
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.THUMB_JPEG_FILE_NAME
import com.raven.app.core.media.storage.LocalLibraryImporter.Companion.VIDEO_EXTENSIONS
import com.raven.app.core.model.MediaKind
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val LOCAL_IMPORT_TITLE_LIMIT = 160
internal typealias LocalPageConsumer = suspend (label: String, input: InputStream) -> Unit
private typealias StagePage = suspend (label: String, write: suspend (File) -> Unit) -> Unit

/** Copies private staging files and publishes a verified book under its existing content ID scheme. */
internal class LocalImportWriter(
    private val catalog: LocalLibraryCatalog,
    private val freeSpaceProvider: (File) -> Long,
    private val requireAndroidImageDecoder: Boolean,
    private val videoThumbExtractor: ((File, File) -> Boolean)?,
    private val clockMs: () -> Long,
) {
    private val publishLock = Any()

    suspend fun writeComic(
        title: String,
        maxPages: Int,
        maxPageBytes: Long,
        maxBookBytes: Long,
        onProgress: (String) -> Unit,
        produce: suspend (LocalPageConsumer) -> Unit,
    ): LocalBook = writePages(title, maxPages, maxPageBytes, onProgress) { stage ->
        var total = 0L
        produce { label, input ->
            stage(label) { target ->
                copyInto(input, target, buffer = ByteArray(64 * 1024)) { pageBytes, chunkSize ->
                    total += chunkSize
                    check(pageBytes <= maxPageBytes && total <= maxBookBytes && hasFreeSpace(MIN_FREE_SPACE_BOOK_BYTES)) {
                        "导入空间不足或文件超过上限（单页 50 MiB，整本 1 GiB）"
                    }
                }
            }
        }
    }

    suspend fun writeArchive(
        title: String,
        archive: File,
        pages: List<IndexedEntry>,
        maxPages: Int,
        maxPageBytes: Long,
        onProgress: (String) -> Unit,
    ): LocalBook = writePages(title, maxPages, maxPageBytes, onProgress) { stage ->
        check(pages.size <= maxPages) { "单本最多导入 $maxPages 页" }
        for (page in pages) {
            stage(page.name) { target ->
                check(hasFreeSpace(MIN_FREE_SPACE_BOOK_BYTES + page.size)) { "导入空间不足" }
                page.extract(archive, target)
            }
        }
    }

    private suspend fun writePages(
        title: String,
        maxPages: Int,
        maxPageBytes: Long,
        onProgress: (String) -> Unit,
        produce: suspend (StagePage) -> Unit,
    ): LocalBook = withStaging("无法创建导入临时目录") { staging ->
        val files = mutableListOf<Pair<String, File>>()
        var totalBytes = 0L
        produce { label, write ->
            currentCoroutineContext().ensureActive()
            check(files.size < maxPages) { "单本最多导入 $maxPages 页" }
            val target = File(staging, "${files.size}.image")
            write(target)
            totalBytes += target.length()
            check(ImageStructureValidator.isValidImageFile(target, maxPageBytes, requireAndroidImageDecoder)) {
                "$label 不是有效的完整图片"
            }
            files += label to target
            onProgress("已导入 ${files.size} 页")
        }
        check(files.isNotEmpty()) { "没有找到支持的图片（JPG、PNG、WebP、GIF、BMP、AVIF、HEIF、HEIC）" }
        val sorted = files.sortedByNaturalName { it.first }.map { it.second }
        val id = comicId(sorted)
        catalog.getBook(id)?.takeIf { catalog.isComicComplete(id) }?.let { return@withStaging it }
        val finalNames = arrangePages(staging, sorted)
        val book = LocalBook(id, cleanTitle(title, "本地漫画"), finalNames, totalBytes, clockMs(), MediaKind.COMIC)
        publish(staging, book, "无法保存本地导入")
    }

    suspend fun writeVideo(
        title: String,
        extension: String,
        input: InputStream,
        maxVideoBytes: Long,
        minFreeSpaceBytes: Long,
        onProgress: (String) -> Unit,
    ): LocalBook {
        val ext = extension.trim().lowercase(Locale.ROOT).removePrefix(".")
        check(ext in VIDEO_EXTENSIONS) { "暂不支持该视频格式（.$ext）" }
        return withStaging("无法创建视频导入临时目录") { staging ->
            onProgress("正在复制视频文件…")
            val target = File(staging, "video.$ext")
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1024 * 1024)
            val bytes = copyInto(input, target, buffer, digest) { copied, _ ->
                check(copied <= maxVideoBytes && hasFreeSpace(minFreeSpaceBytes)) {
                    "视频超过 8 GiB 上限或应用剩余存储空间不足（需 >1 GiB）"
                }
                if (copied % (64L * 1024L * 1024L) < buffer.size) onProgress("已复制 ${formatByteSize(copied)}")
            }
            check(bytes > 0L) { "所选视频没有内容" }
            val id = digest.digest().toDigestHex()
            catalog.getBook(id)?.takeIf { catalog.isVideoComplete(id, null) }?.let { return@withStaging it }
            val thumbnail = writeVideoThumbnail(staging, target, onProgress)
            val book = LocalBook(id, cleanTitle(title, "本地视频"), listOf(target.name), bytes, clockMs(), MediaKind.VIDEO, thumbnail)
            publish(staging, book, "无法保存本地视频")
        }
    }

    private fun writeVideoThumbnail(staging: File, video: File, onProgress: (String) -> Unit): String {
        onProgress("正在生成首帧缩略图…")
        val name = if (videoThumbExtractor != null) THUMB_FILE_NAME else THUMB_JPEG_FILE_NAME
        val target = File(staging, name)
        val extract = videoThumbExtractor ?: ::extractLocalVideoThumbnail
        val saved = suspendRunCatching { extract(video, target) }
            .onFailure { RavenLog.w("LocalImportWriter", "Unable to generate local video thumbnail", it) }
            .getOrDefault(false)
        if (saved) return name
        if (!target.delete() && target.exists()) RavenLog.w("LocalImportWriter", "Unable to remove partial video thumbnail")
        return ""
    }

    private suspend fun publish(staging: File, book: LocalBook, message: String): LocalBook {
        catalog.writeManifest(staging, book)
        val context = currentCoroutineContext()
        synchronized(publishLock) {
            context.ensureActive()
            val existing = catalog.getBook(book.id)
            if (existing != null && existing.kind != book.kind) error("同名本地内容已存在")
            if (existing != null && complete(existing)) return existing
            context.ensureActive()
            val destination = catalog.bookFolder(book.id)
            check(StorageRootManager.directChild(catalog.root, destination)) { message }
            AtomicFiles.publishDirectory(staging, destination, message)
            catalog.refresh()
            return book
        }
    }

    private fun complete(book: LocalBook): Boolean = if (book.kind == MediaKind.VIDEO) {
        catalog.isVideoComplete(book.id, null)
    } else {
        catalog.isComicComplete(book.id)
    }

    private suspend inline fun withStaging(message: String, build: (File) -> LocalBook): LocalBook {
        currentCoroutineContext().ensureActive()
        val staging = File(catalog.root, "${OrphanedImportStaging.PREFIX}${UUID.randomUUID()}")
        check(staging.mkdirs()) { message }
        try {
            return build(staging)
        } finally {
            suspendRunCatching { if (staging.exists()) catalog.deleteFolder(staging) }
                .onFailure { RavenLog.w("LocalImportWriter", "Unable to remove local import staging", it) }
        }
    }

    private suspend fun copyInto(
        input: InputStream,
        target: File,
        buffer: ByteArray,
        digest: MessageDigest? = null,
        onChunk: (copied: Long, count: Int) -> Unit,
    ): Long {
        var bytes = 0L
        target.outputStream().buffered().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                onChunk(bytes, count)
                digest?.update(buffer, 0, count)
                output.write(buffer, 0, count)
            }
        }
        return bytes
    }

    private suspend fun comicId(pages: List<File>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        val length = ByteBuffer.allocate(Long.SIZE_BYTES)
        for (file in pages) {
            digest.update(length.putLong(0, file.length()).array())
            file.inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return digest.digest().toDigestHex()
    }

    private fun arrangePages(staging: File, pages: List<File>): List<String> {
        // Two passes avoid conflicts between the input order and the display order.
        pages.forEachIndexed { index, file ->
            check(file.renameTo(File(staging, "$index.sorted"))) { "无法整理导入图页顺序" }
        }
        return pages.indices.map { index ->
            val name = "$index.image"
            check(File(staging, "$index.sorted").renameTo(File(staging, name))) { "无法写入整理后的图页" }
            name
        }
    }

    private fun hasFreeSpace(minBytes: Long): Boolean = freeSpaceProvider(catalog.root) > minBytes
    private fun cleanTitle(title: String, fallback: String): String = title.trim().take(LOCAL_IMPORT_TITLE_LIMIT).ifBlank { fallback }
}
