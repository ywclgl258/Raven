package com.raven.app.core.media.reader

import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_BOOK_JSON_BYTES
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_GALLERY_IMAGE_BYTES
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_PAGE_NUMBER
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.readJsonFile
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryPage
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MAX_PAGE_JSON_BYTES = 128L * 1024L
private val READING_PAGE_CACHE_SUFFIXES = listOf("image", "strips", "page.json")

@Serializable
private data class SavedPageMeta(
    val page: GalleryPage,
    val encodedBytes: Long,
)

internal fun readingCacheKey(pageUrl: String, pageIndex: Int, preferOriginal: Boolean): String =
    StorageRootManager.sha256Hex("${pageUrl.substringBefore('?')}#$pageIndex|orig=$preferOriginal")

/** The index distinguishes query-only page URLs, and explicit downloads use a quality-specific key. */
internal fun downloadPageFileKey(pageUrl: String, pageIndex: Int, quality: GalleryDownloadQuality? = null): String {
    val base = "${pageUrl.substringBefore('?')}#$pageIndex"
    return StorageRootManager.sha256Hex(if (quality == null) base else "$base|${quality.value}")
}

private fun legacyReadingCacheKey(pageUrl: String, preferOriginal: Boolean): String =
    StorageRootManager.sha256Hex("${pageUrl.substringBefore('?')}|orig=$preferOriginal")

private fun legacyPageFileKey(pageUrl: String): String =
    StorageRootManager.sha256Hex(pageUrl.substringBefore('?'))

internal fun writeSavedPage(folder: File, key: String, page: GalleryPage, bytes: ByteArray, json: Json) {
    writeBytesAtomic(File(folder, "$key.image"), bytes)
    writePageMeta(folder, key, page, bytes.size.toLong(), json)
}

internal fun stageGalleryPage(folder: File): File = try {
    if (!folder.mkdirs() && !folder.isDirectory) throw IOException("无法创建下载目录")
    File.createTempFile("raven-page-", ".part", folder)
} catch (error: IOException) {
    throw GalleryStorageException("无法创建图页临时文件", error)
}

internal suspend fun publishSavedPage(
    folder: File,
    key: String,
    page: GalleryPage,
    staged: GalleryImageResponse.Staged,
    json: Json,
) {
    if (!StorageRootManager.directChild(folder, staged.file) || !staged.file.isFile) {
        throw GalleryStorageException("图页临时文件无效")
    }
    try {
        RandomAccessFile(staged.file, "rw").use {
            if (it.length() != staged.length) throw IOException("图页临时文件长度发生变化")
            it.fd.sync()
        }
        currentCoroutineContext().ensureActive()
        AtomicFiles.publish(staged.file, File(folder, "$key.image"))
    } catch (error: IOException) {
        throw GalleryStorageException("无法保存图页文件", error)
    }
    writePageMeta(folder, key, page, staged.length, json)
}

private fun writePageMeta(folder: File, key: String, page: GalleryPage, length: Long, json: Json) {
    val meta = SavedPageMeta(page, length)
    writeBytesAtomic(File(folder, "$key.page.json"), json.encodeToString(SavedPageMeta.serializer(), meta).toByteArray())
}

internal fun readSavedPage(
    folder: File,
    pageUrl: String,
    expectedIndex: Int,
    json: Json,
    preferOriginal: Boolean? = null,
): SavedPageFile? {
    if (pageUrl.isBlank()) return null
    val candidates = if (preferOriginal == null) {
        listOf(downloadPageFileKey(pageUrl, expectedIndex), legacyPageFileKey(pageUrl))
    } else {
        listOf(
            readingCacheKey(pageUrl, expectedIndex, preferOriginal),
            legacyReadingCacheKey(pageUrl, preferOriginal),
            legacyPageFileKey(pageUrl),
        )
    }
    return candidates.firstNotNullOfOrNull { key -> readSavedPageAt(folder, pageUrl, expectedIndex, json, key) }
}

internal fun readDownloadedPage(
    folder: File, url: String, index: Int, json: Json, quality: GalleryDownloadQuality?,
): SavedPageFile? = if (quality == null) {
    readSavedPage(folder, url, index, json)
} else {
    readSavedPageAt(folder, url, index, json, downloadPageFileKey(url, index, quality))
}

private fun readSavedPageAt(
    folder: File, pageUrl: String, expectedIndex: Int, json: Json, key: String,
): SavedPageFile? {
    val metaFile = File(folder, "$key.page.json")
    val meta = readJsonFile(metaFile, SavedPageMeta.serializer(), MAX_PAGE_JSON_BYTES, json) ?: return null
    if (meta.page.pageUrl != pageUrl ||
        meta.page.index !in 1..MAX_PAGE_NUMBER ||
        meta.page.index != expectedIndex ||
        meta.encodedBytes !in 1L..MAX_GALLERY_IMAGE_BYTES
    ) return null
    val imageFile = File(folder, "$key.image")
    if (!StorageRootManager.directChild(folder, imageFile)) return null
    return SavedPageFile(meta.page, imageFile, meta.encodedBytes)
}

internal fun SavedPageFile.readOriginal(requireAndroidDecoder: Boolean): OriginalGalleryPage? {
    if (!isValid(requireAndroidDecoder)) return null
    val bytes = readBoundedBytes(file, MAX_GALLERY_IMAGE_BYTES) ?: return null
    return OriginalGalleryPage(page, bytes, fromCache = true)
}

internal fun finishedReadingCacheEntries(dir: File, urls: Set<String>, cutoffMs: Long, json: Json): Sequence<File> = sequence {
    for (url in urls) {
        val galleryKey = StorageRootManager.sha256Hex(url)
        val linksFile = File(dir, "$galleryKey.links.json")
        val links = readJsonFile(linksFile, KnownPageLinks.serializer(), MAX_BOOK_JSON_BYTES, json)
        var hasRecentPages = false
        for ((index, pageUrl) in links?.links.orEmpty()) {
            val keys = setOf(
                readingCacheKey(pageUrl, index, preferOriginal = true),
                readingCacheKey(pageUrl, index, preferOriginal = false),
                legacyReadingCacheKey(pageUrl, preferOriginal = true),
                legacyReadingCacheKey(pageUrl, preferOriginal = false),
                legacyPageFileKey(pageUrl),
            )
            for (key in keys) {
                for (suffix in READING_PAGE_CACHE_SUFFIXES) {
                    val file = File(dir, "$key.$suffix")
                    if (file.lastModified() >= cutoffMs) hasRecentPages = true
                    yield(file)
                }
            }
        }
        yield(File(dir, "$galleryKey.gallery.json"))
        if (!hasRecentPages) yield(linksFile)
    }
}
