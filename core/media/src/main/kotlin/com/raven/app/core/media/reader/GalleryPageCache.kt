package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.MAX_BOOK_JSON_BYTES
import com.raven.app.core.media.reader.GalleryPageRepository.Companion.readJsonFile
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import kotlinx.serialization.json.Json

/** Owns reading-cache persistence and routes incognito entries to memory. */
internal class GalleryPageCache(
    val baseDir: File,
    legacyBaseDir: File?,
    private val json: Json,
    private val requireAndroidDecoder: Boolean,
    private val isIncognito: (SiteId?) -> Boolean,
    keepsReadingCache: (String) -> Boolean = { false },
) {
    private val memory = GalleryIncognitoCache()
    private val disk = GalleryReadingCacheStore(baseDir, legacyBaseDir, ::siteDir, keepsReadingCache)

    fun isPrivate(siteId: SiteId): Boolean = isIncognito(siteId)

    fun readDetail(siteId: SiteId, url: String, incognitoAtStart: Boolean): GalleryDetail? =
        if (incognitoAtStart || isIncognito(siteId)) memory.getDetail(siteId, url)
        else readJsonFile(detailFile(siteId, url), GalleryDetail.serializer(), MAX_BOOK_JSON_BYTES, json)

    /**
     * Reads a saved detail only while it is younger than [ttlMs]. Incognito sites never touch disk,
     * so their in-memory entry is always usable within the process.
     */
    fun readDetailIfFresh(
        siteId: SiteId,
        url: String,
        incognitoAtStart: Boolean,
        ttlMs: Long,
    ): GalleryDetail? {
        if (ttlMs <= 0L) return null
        if (incognitoAtStart || isIncognito(siteId)) return memory.getDetail(siteId, url)
        val file = detailFile(siteId, url)
        val modified = if (file.isFile) file.lastModified() else 0L
        if (!isCachedDetailFresh(modified, System.currentTimeMillis(), ttlMs)) return null
        return readJsonFile(file, GalleryDetail.serializer(), MAX_BOOK_JSON_BYTES, json)
    }

    fun storeDetail(siteId: SiteId, url: String, detail: GalleryDetail, incognitoAtStart: Boolean) {
        if (incognitoAtStart || isIncognito(siteId)) {
            memory.putDetail(siteId, url, detail)
            return
        }
        cacheWrite("Unable to write gallery detail cache") {
            val bytes = json.encodeToString(GalleryDetail.serializer(), detail).toByteArray()
            if (isIncognito(siteId)) memory.putDetail(siteId, url, detail)
            else writeBytesAtomic(detailFile(siteId, url), bytes)
        }
    }

    fun cachedLink(siteId: SiteId, galleryUrl: String, pageIndex: Int): String? {
        if (isIncognito(siteId)) return memory.getLink(siteId, galleryUrl, pageIndex)
        return readLinks(siteId, galleryUrl)[pageIndex]?.takeIf(String::isNotBlank)
    }

    @Synchronized
    fun forgetLink(siteId: SiteId, galleryUrl: String, pageIndex: Int, staleUrl: String, privateRead: Boolean = false) {
        if (siteId.isLocal || galleryUrl.isBlank()) return
        if (privateRead || isIncognito(siteId)) {
            memory.forgetLink(siteId, galleryUrl, pageIndex, staleUrl)
            return
        }
        val existing = readLinks(siteId, galleryUrl)
        if (existing[pageIndex] != staleUrl) return
        cacheWrite("Unable to invalidate stale gallery link") {
            val links = KnownPageLinks(existing - pageIndex)
            val bytes = json.encodeToString(KnownPageLinks.serializer(), links).toByteArray()
            if (isIncognito(siteId)) memory.forgetLink(siteId, galleryUrl, pageIndex, staleUrl)
            else writeBytesAtomic(linksFile(siteId, galleryUrl), bytes)
        }
    }

    fun readPage(
        siteId: SiteId,
        pageUrl: String,
        pageIndex: Int,
        preferOriginal: Boolean,
        incognitoAtStart: Boolean,
        galleryUrl: String? = null,
    ): OriginalGalleryPage? {
        if (incognitoAtStart || isIncognito(siteId)) {
            val page = memory.getPage(siteId, readingCacheKey(pageUrl, pageIndex, preferOriginal)) ?: return null
            if (galleryUrl != null) memory.putLink(siteId, galleryUrl, page.page)
            return page
        }
        val saved = readSavedPage(File(baseDir, siteId.value), pageUrl, pageIndex, json, preferOriginal) ?: return null
        val original = saved.readOriginal(requireAndroidDecoder) ?: return null
        if (galleryUrl != null && !isIncognito(siteId)) {
            cacheWrite("Unable to refresh gallery cache entry") {
                if (!saved.file.setLastModified(System.currentTimeMillis()) && saved.file.exists()) {
                    RavenLog.w("GalleryPageCache", "Unable to touch reading cache entry")
                }
                rememberLink(siteId, galleryUrl, original.page)
            }
        }
        return original
    }

    fun previousPage(siteId: SiteId, pageUrl: String, index: Int, preferOriginal: Boolean, privateRead: Boolean): GalleryPage? =
        if (privateRead || isIncognito(siteId)) {
            memory.getPage(siteId, readingCacheKey(pageUrl, index, preferOriginal))?.page
        } else {
            readSavedPage(File(baseDir, siteId.value), pageUrl, index, json, preferOriginal)?.page
        }

    fun storePage(
        siteId: SiteId, galleryUrl: String, page: GalleryPage, bytes: ByteArray, preferOriginal: Boolean,
        incognitoAtStart: Boolean,
    ) {
        val key = readingCacheKey(page.pageUrl, page.index, preferOriginal)
        if (incognitoAtStart || isIncognito(siteId)) {
            memory.putPage(siteId, key, OriginalGalleryPage(page, bytes, fromCache = true))
            memory.putLink(siteId, galleryUrl, page)
            return
        }
        cacheWrite("Unable to write reading cache entry") {
            writeSavedPage(siteDir(siteId), key, page, bytes, json)
            rememberLink(siteId, galleryUrl, page)
            disk.trim()
        }
    }

    fun stats(siteId: SiteId): Pair<Int, Long> = disk.stats(siteId)
    fun totalBytes(): Long = disk.totalBytes()
    fun clearSite(siteId: SiteId) = disk.clearSite(siteId)
    fun clearIncognito() = memory.clear()

    fun clearAll() {
        memory.clear()
        disk.clearAll()
    }

    fun clearFinished(galleryUrls: Map<SiteId, Set<String>>, cutoffMs: Long) {
        for ((siteId, urls) in galleryUrls) {
            disk.clearBefore(siteId, cutoffMs) { dir -> finishedReadingCacheEntries(dir, urls, cutoffMs, json) }
        }
    }

    @Synchronized
    private fun rememberLink(siteId: SiteId, galleryUrl: String, page: GalleryPage) {
        if (galleryUrl.isBlank()) return
        if (isIncognito(siteId)) memory.putLink(siteId, galleryUrl, page)
        else appendCacheLink(linksFile(siteId, galleryUrl), page, json)
    }

    private fun readLinks(siteId: SiteId, galleryUrl: String): Map<Int, String> =
        readJsonFile(linksFile(siteId, galleryUrl), KnownPageLinks.serializer(), MAX_BOOK_JSON_BYTES, json)?.links.orEmpty()

    private fun linksFile(siteId: SiteId, url: String): File = File(siteDir(siteId), "${StorageRootManager.sha256Hex(url)}.links.json")
    private fun detailFile(siteId: SiteId, url: String): File = File(siteDir(siteId), "${StorageRootManager.sha256Hex(url)}.gallery.json")
    private fun siteDir(siteId: SiteId): File = File(baseDir, siteId.value).apply { mkdirs() }

    private inline fun cacheWrite(message: String, write: () -> Unit) {
        suspendRunCatching(write).onFailure { RavenLog.w("GalleryPageCache", message, it) }
    }
}

/**
 * A saved gallery detail is reusable only inside its TTL window. A zero/future timestamp is
 * treated as stale so a clock rollback never pins an old page table forever.
 */
internal fun isCachedDetailFresh(modifiedAtMs: Long, nowMs: Long, ttlMs: Long): Boolean =
    ttlMs > 0L && modifiedAtMs > 0L && modifiedAtMs <= nowMs && nowMs - modifiedAtMs <= ttlMs
