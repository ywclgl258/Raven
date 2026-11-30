package com.raven.app.core.media.reader

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteId

/**
 * In-memory bounded LRU cache used for incognito gallery reading so incognito sessions write
 * zero metadata, page links, or image bytes into the persistent `gallery-cache` directory.
 *
 * Call [clear] when leaving incognito mode or clearing all reading caches.
 */
internal class GalleryIncognitoCache(
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxGalleries: Int = DEFAULT_MAX_GALLERIES,
) {
    private val lock = Any()
    private val details = LinkedHashMap<String, GalleryDetail>(16, 0.75f, true)
    private val links = LinkedHashMap<String, MutableMap<Int, String>>(16, 0.75f, true)
    private val pages = LinkedHashMap<String, OriginalGalleryPage>(32, 0.75f, true)
    private var totalBytes: Long = 0L

    fun getDetail(siteId: SiteId, galleryUrl: String): GalleryDetail? = synchronized(lock) {
        details[galleryKey(siteId, galleryUrl)]
    }

    fun putDetail(siteId: SiteId, galleryUrl: String, detail: GalleryDetail) = synchronized(lock) {
        if (galleryUrl.isBlank()) return@synchronized
        details[galleryKey(siteId, galleryUrl)] = detail
        trimMapToCapacity(details, maxGalleries)
    }

    fun getLink(siteId: SiteId, galleryUrl: String, pageIndex: Int): String? = synchronized(lock) {
        links[galleryKey(siteId, galleryUrl)]?.get(pageIndex)?.takeIf { it.isNotBlank() }
    }

    fun putLink(siteId: SiteId, galleryUrl: String, page: GalleryPage) = synchronized(lock) {
        if (galleryUrl.isBlank() || page.pageUrl.isBlank()) return@synchronized
        val key = galleryKey(siteId, galleryUrl)
        val map = links.getOrPut(key) { LinkedHashMap() }
        map[page.index] = page.pageUrl
        trimMapToCapacity(links, maxGalleries)
    }

    fun forgetLink(siteId: SiteId, galleryUrl: String, pageIndex: Int, staleUrl: String) = synchronized(lock) {
        val map = links[galleryKey(siteId, galleryUrl)] ?: return@synchronized
        if (map[pageIndex] == staleUrl) map.remove(pageIndex)
    }

    fun getPage(siteId: SiteId, pageKey: String): OriginalGalleryPage? = synchronized(lock) {
        pages[entryKey(siteId, pageKey)]
    }

    fun putPage(siteId: SiteId, pageKey: String, page: OriginalGalleryPage) = synchronized(lock) {
        val size = page.bytes.size.toLong()
        if (size <= 0L || size > maxBytes) return@synchronized
        val key = entryKey(siteId, pageKey)
        val previous = pages.remove(key)
        if (previous != null) {
            totalBytes = (totalBytes - previous.bytes.size.toLong()).coerceAtLeast(0L)
        }
        pages[key] = page.copy(fromCache = true)
        totalBytes += size
        val iterator = pages.entries.iterator()
        while (totalBytes > maxBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            if (eldest.key == key) continue
            totalBytes = (totalBytes - eldest.value.bytes.size.toLong()).coerceAtLeast(0L)
            iterator.remove()
        }
    }

    fun totalBytes(): Long = synchronized(lock) { totalBytes }

    fun clear() = synchronized(lock) {
        details.clear()
        links.clear()
        pages.clear()
        totalBytes = 0L
    }

    private fun galleryKey(siteId: SiteId, galleryUrl: String): String = "${siteId.value}|$galleryUrl"

    private fun entryKey(siteId: SiteId, pageKey: String): String = "${siteId.value}|$pageKey"

    private fun <K, V> trimMapToCapacity(map: LinkedHashMap<K, V>, maxSize: Int) {
        val iterator = map.entries.iterator()
        while (map.size > maxSize && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 24L * 1024L * 1024L
        const val DEFAULT_MAX_GALLERIES: Int = 32
    }
}
