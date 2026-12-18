package com.raven.app.core.media.reader

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A favourite of a frozen site (retired, yet its last implementation still ships in the base
 * package) must keep rendering from the cached detail even though the site may not be fetched.
 */
class FrozenSiteGalleryRecordTest {

    private val site = SiteId.RETIRED_COSERSLOVE
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun detail(): GalleryDetail = GalleryDetail(
        item = MediaItem(
            siteId = site,
            id = "album-1",
            url = "https://coserslove.com/album/album-1",
            kind = MediaKind.PHOTO,
            title = "Album One",
            pageCount = 2,
        ),
        pageCount = 2,
        pages = (1..2).map { index ->
            GalleryPage(
                index = index,
                pageUrl = "https://coserslove.com/album/album-1#$index",
                imageUrl = "https://img.coserslove.com/pic/album-1/img-$index.avif",
            )
        },
    )

    @Test fun `cached favourite of a frozen site renders without touching the retired site`() = runBlocking {
        val dir = Files.createTempDirectory("raven-frozen-record").toFile()
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = site,
                displayName = "CosersLove",
                shortName = "Coser",
                primaryKind = MediaKind.PHOTO,
                defaultHost = "coserslove.com",
            )
            override val gallerySource = object : GallerySource {
                override val cachedDetailTtlMs = Long.MAX_VALUE
                override val keepsReadingCacheForever = true
                override suspend fun loadGalleryDetail(url: String): GalleryDetail =
                    error("A frozen site must not be fetched")
                override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean) =
                    error("Unused")
                override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean) =
                    error("Unused")
            }
        }
        try {
            val dispatchers = DefaultAppDispatchers()
            val storage = StorageRootManager(
                context = null,
                settingsDataStore = null,
                privateRootOverride = dir,
                sharedRootOverride = null,
                dispatchers = dispatchers,
            )
            val local = LocalLibraryImporter(
                context = null,
                rootDir = dir,
                dispatchers = dispatchers,
                requireAndroidImageDecoder = false,
            )
            val cache = GalleryPageCache(dir, null, json, requireAndroidDecoder = false, isIncognito = { false })
            val registry = SiteRegistry(listOf(plugin))
            val loader = GalleryDetailLoader(
                { registry },
                GalleryOfflineBooks(storage, local, json, false),
                cache,
            )
            val stored = detail()
            cache.storeDetail(site, stored.item.url, stored, incognitoAtStart = false)

            val snapshot = loader.load(site, stored.item.id, stored.item.url, offlineOnly = false, sourceRoot = "")

            assertEquals(2, snapshot.detail.pages.size)
            assertEquals("Album One", snapshot.detail.item.title)
            assertNull(registry.get(site))
            assertNotNull(registry.record(site))
        } finally {
            dir.deleteRecursively()
        }
    }
}
