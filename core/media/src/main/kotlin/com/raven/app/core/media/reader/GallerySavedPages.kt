package com.raven.app.core.media.reader

import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_BOOK_JSON_BYTES
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_GALLERY_IMAGE_BYTES
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_PAGE_NUMBER
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.readJsonFile
import com.raven.app.core.media.reader.GalleryPageRepository.KnownPageLinks
import com.raven.app.core.media.reader.GalleryPageRepository.SavedPageFile
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryPage
import java.io.File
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

/** The page index distinguishes pages whose URLs differ only in the query string. */
internal fun downloadPageFileKey(pageUrl: String, pageIndex: Int): String =
    StorageRootManager.sha256Hex("${pageUrl.substringBefore('?')}#$pageIndex")

private fun legacyReadingCacheKey(pageUrl: String, preferOriginal: Boolean): String =
    StorageRootManager.sha256Hex("${pageUrl.substringBefore('?')}|orig=$preferOriginal")

private fun legacyPageFileKey(pageUrl: String): String =
    StorageRootManager.sha256Hex(pageUrl.substringBefore('?'))

internal fun writeSavedPage(folder: File, key: String, page: GalleryPage, bytes: ByteArray, json: Json) {
    writeBytesAtomic(File(folder, "$key.image"), bytes)
    val meta = SavedPageMeta(page, bytes.size.toLong())
    writeBytesAtomic(File(folder, "$key.page.json"), json.encodeToString(SavedPageMeta.serializer(), meta).toByteArray())
}

internal fun readSavedPage(
    folder: File,
    pageUrl: String,
    expectedIndex: Int,
    json: Json,
    preferOriginal: Boolean? = null,
): SavedPageFile? = runCatching {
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
    for (key in candidates) {
        readSavedPageAt(folder, pageUrl, expectedIndex, json, key)?.let { return it }
    }
    null
}.getOrNull()

private fun readSavedPageAt(
    folder: File,
    pageUrl: String,
    expectedIndex: Int,
    json: Json,
    key: String,
): SavedPageFile? = runCatching {
    val metaFile = File(folder, "$key.page.json")
    val meta = readJsonFile(metaFile, SavedPageMeta.serializer(), MAX_PAGE_JSON_BYTES, json) ?: return null
    if (meta.page.pageUrl != pageUrl ||
        meta.page.index !in 1..MAX_PAGE_NUMBER ||
        meta.page.index != expectedIndex ||
        meta.encodedBytes !in 1L..MAX_GALLERY_IMAGE_BYTES
    ) {
        return null
    }
    val imageFile = File(folder, "$key.image")
    if (!StorageRootManager.directChild(folder, imageFile)) return null
    SavedPageFile(meta.page, imageFile, meta.encodedBytes)
}.getOrNull()

internal fun SavedPageFile.readOriginal(requireAndroidDecoder: Boolean): OriginalGalleryPage? {
    if (!isValid(requireAndroidDecoder)) return null
    val bytes = readBoundedBytes(file, MAX_GALLERY_IMAGE_BYTES) ?: return null
    return OriginalGalleryPage(page, bytes, fromCache = true)
}

internal fun readStoredThumbnailPage(
    bookDir: File,
    cacheDir: File?,
    knownPageUrl: String,
    pageIndex: Int,
    json: Json,
    preferOriginal: Boolean,
    requireAndroidDecoder: Boolean,
): OriginalGalleryPage? {
    val downloadUrl = readKnownLinks(bookDir, json)[pageIndex] ?: knownPageUrl
    val downloaded = readSavedPage(bookDir, downloadUrl, pageIndex, json)?.readOriginal(requireAndroidDecoder)
    if (downloaded != null || cacheDir == null) return downloaded
    return readSavedPage(cacheDir, knownPageUrl, pageIndex, json, preferOriginal)?.readOriginal(requireAndroidDecoder)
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
