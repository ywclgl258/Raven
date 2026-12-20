package com.raven.app.core.media.reader

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryImageCounts
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.UnlockedGallery
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDetailFreshnessTest {

    private val site = SiteId.BUONDUA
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

    @Test fun unknownAndMismatchedCountsDoNotPopulatePermanentDetailCache() = runBlocking {
        val dir = Files.createTempDirectory("raven-detail-counts").toFile()
        val item = detail(5).item
        val counts = GalleryImageCounts(site)
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(site, "Gallery", primaryKind = item.kind, defaultHost = "example.test")
            override val gallerySource = object : GallerySource {
                override val imageCounts = counts
                override val cachedDetailTtlMs = Long.MAX_VALUE
                override suspend fun loadGalleryDetail(url: String) = detail(GalleryUnlockCache.take(site, item.id)?.imageUrls?.size ?: 5)
                override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean) = error("Unused")
                override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean) = error("Unused")
            }
        }
        try {
            val dispatchers = DefaultAppDispatchers()
            val storage = StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = dir,
                sharedRootOverride = null, dispatchers = dispatchers)
            val local = LocalLibraryImporter(context = null, rootDir = dir, dispatchers = dispatchers, requireAndroidImageDecoder = false)
            val cache = GalleryPageCache(dir, null, json, requireAndroidDecoder = false, isIncognito = { false })
            val loader = GalleryDetailLoader({ SiteRegistry(listOf(plugin)) }, GalleryOfflineBooks(storage, local, json, false), cache)
            suspend fun load() = loader.load(site, item.id, item.url, offlineOnly = false, sourceRoot = "")
            assertEquals(5, load().detail.pages.size)
            assertNull(cache.readDetail(site, item.url, false))
            counts.remember(listOf(item.copy(pageCount = 20)))
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.ParseError)
            assertNull(cache.readDetail(site, item.url, false))
            counts.remember(listOf(item))
            assertEquals(5, load().detail.pages.size)
            assertEquals(5, cache.readDetail(site, item.url, false)?.pageCount)
            GalleryUnlockCache.put(UnlockedGallery(site, item.id, imageUrls = listOf("partial")))
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.ParseError)
            assertNull(GalleryUnlockCache.peek(site, item.id))
            counts.remember(listOf(item.copy(pageCount = 20)))
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.ParseError)
        } finally {
            GalleryUnlockCache.clear()
            dir.deleteRecursively()
        }
    }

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

    @Test
    fun `peekCached distinguishes fresh window from stale SWR window and honours allowsSharedDetailCache`() = runBlocking {
        val dir = Files.createTempDirectory("raven-detail-peek").toFile()
        var allowShared = true
        val item = detail(3).item
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(site, "Gallery", primaryKind = item.kind, defaultHost = "example.test")
            override val gallerySource = object : GallerySource {
                override val allowsSharedDetailCache: Boolean get() = allowShared
                override suspend fun loadGalleryDetail(url: String) = detail(3)
                override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean) = error("Unused")
                override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean) = error("Unused")
            }
        }
        try {
            val dispatchers = DefaultAppDispatchers()
            val storage = StorageRootManager(
                context = null, settingsDataStore = null, privateRootOverride = dir,
                sharedRootOverride = null, dispatchers = dispatchers,
            )
            val local = LocalLibraryImporter(context = null, rootDir = dir, dispatchers = dispatchers, requireAndroidImageDecoder = false)
            val cache = GalleryPageCache(dir, null, json, requireAndroidDecoder = false, isIncognito = { false })
            val loader = GalleryDetailLoader({ SiteRegistry(listOf(plugin)) }, GalleryOfflineBooks(storage, local, json, false), cache)
            loader.load(site, item.id, item.url, offlineOnly = false, sourceRoot = "")

            val now = System.currentTimeMillis()
            val fresh = loader.peekCached(site, item.id, item.url, nowMs = now + 60_000L)
            assertNotNull(fresh)
            assertTrue(fresh?.isFresh == true)
            assertEquals(3, fresh?.snapshot?.detail?.pageCount)

            val stale = loader.peekCached(site, item.id, item.url, nowMs = now + 10L * 60_000L)
            assertNotNull(stale)
            assertTrue(stale?.isFresh == false)

            val expired = loader.peekCached(site, item.id, item.url, nowMs = now + 8L * 24L * 3600_000L)
            assertNull(expired)

            allowShared = false
            assertNull(loader.peekCached(site, item.id, item.url, nowMs = now + 10_000L))
        } finally {
            dir.deleteRecursively()
        }
    }
}
