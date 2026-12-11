package com.raven.app.core.media.reader

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDetailFreshnessTest {

    private val site = SiteId.COSERSLOVE
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val oneHour = 60L * 60L * 1_000L

    private fun detail(pageCount: Int = 2): GalleryDetail = GalleryDetail(
        item = MediaItem(
            siteId = site,
            id = "album-1",
            url = "https://example.test/album/album-1",
            kind = MediaKind.PHOTO,
            title = "Album One",
            pageCount = pageCount,
        ),
        pageCount = pageCount,
        pages = (1..pageCount).map { index ->
            GalleryPage(
                index = index,
                pageUrl = "https://example.test/album/album-1#$index",
                imageUrl = "https://img.example.test/pic/album-1/img-$index.avif",
            )
        },
    )

    @Test
    fun `zero ttl disables cache reuse entirely`() {
        assertTrue(!isCachedDetailFresh(modifiedAtMs = 1_000L, nowMs = 2_000L, ttlMs = 0L))
    }

    @Test
    fun `fresh timestamps are reusable inside the window`() {
        val now = 10_000_000L
        assertTrue(isCachedDetailFresh(now - 1_000L, now, oneHour))
        assertTrue(isCachedDetailFresh(now - oneHour, now, oneHour))
    }

    @Test
    fun `stale or impossible timestamps are rejected`() {
        val now = 10_000_000L
        assertTrue(!isCachedDetailFresh(now - oneHour - 1L, now, oneHour))
        assertTrue(!isCachedDetailFresh(0L, now, oneHour))
        // Clock rollback: a timestamp from the future must never pin the cache.
        assertTrue(!isCachedDetailFresh(now + 1L, now, oneHour))
    }

    @Test
    fun `permanent ttl keeps a viewed gallery reusable forever`() {
        val now = 1_800_000_000_000L
        val oneYearAgo = now - 365L * 24L * 60L * 60L * 1_000L
        assertTrue(isCachedDetailFresh(oneYearAgo, now, Long.MAX_VALUE))
    }

    @Test
    fun `cache round trip honours ttl and recovers the page table`() {
        val dir = Files.createTempDirectory("raven-detail-freshness").toFile()
        try {
            val cache = GalleryPageCache(dir, null, json, requireAndroidDecoder = false, isIncognito = { false })
            val stored = detail(pageCount = 3)
            cache.storeDetail(site, stored.item.url, stored, incognitoAtStart = false)

            val fresh = cache.readDetailIfFresh(site, stored.item.url, incognitoAtStart = false, ttlMs = oneHour)
            assertNotNull(fresh)
            assertEquals(3, fresh?.pageCount)
            assertEquals(
                listOf("img-1", "img-2", "img-3"),
                fresh?.pages.orEmpty().map { it.imageUrl.substringAfterLast('/').substringBefore('.') },
            )

            assertNull(cache.readDetailIfFresh(site, stored.item.url, incognitoAtStart = false, ttlMs = 0L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stale detail file is not served`() {
        val dir = Files.createTempDirectory("raven-detail-stale").toFile()
        try {
            val cache = GalleryPageCache(dir, null, json, requireAndroidDecoder = false, isIncognito = { false })
            val stored = detail()
            cache.storeDetail(site, stored.item.url, stored, incognitoAtStart = false)
            val file = File(dir, site.value).listFiles()?.firstOrNull { it.name.endsWith(".gallery.json") }
            assertNotNull(file)
            assertTrue(file!!.setLastModified(System.currentTimeMillis() - 2 * oneHour))

            assertNull(cache.readDetailIfFresh(site, stored.item.url, incognitoAtStart = false, ttlMs = oneHour))
        } finally {
            dir.deleteRecursively()
        }
    }
}
