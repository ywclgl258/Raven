package com.raven.app.core.media.reader

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenHttpClient
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GalleryPageIndexReadTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun originalsAndPreviewsResolveEachIndexOnceAndSeeReplacementOnNextRequest() = runTest {
        val dispatchers = DefaultAppDispatchers()
        val storage = StorageRootManager(
            context = null, settingsDataStore = null, privateRootOverride = temp.newFolder(),
            sharedRootOverride = null, dispatchers = dispatchers,
        )
        val local = LocalLibraryImporter(null, temp.newFolder(), dispatchers, requireAndroidImageDecoder = false)
        val reads = mutableListOf<File>()
        val offline = GalleryOfflineBooks(storage, local, Json, requireAndroidDecoder = false) { folder, json ->
            reads += folder
            readPageIndex(folder, json)
        }
        val cache = GalleryPageCache(temp.newFolder(), null, Json, requireAndroidDecoder = false, isIncognito = { false })
        val fetcher = GalleryImageFetcher(
            RavenHttpClient(), { error("Unexpected online lookup") }, JmcomicBitmapUnscrambler(),
            requireAndroidImageDecoder = false, hostPacer = null, errorReporter = null,
        )
        val loader = GalleryPageLoader({ error("Unexpected site lookup") }, offline, cache, fetcher)
        val item = MediaItem(SiteId.NHENTAI, "album", "https://example.test/album", MediaKind.COMIC, "Album")
        val detail = GalleryDetail(item, pageCount = 1200, pages = listOf(GalleryPage(601, "stale")))
        val layout = storage.layout()
        val folder = offline.bookFolder(item.siteId, item.id, layout)
        folder.mkdirs()
        File(folder, "book.json").writeText(Json.encodeToString(GalleryDetail.serializer(), detail))
        fun save(quality: GalleryDownloadQuality): ByteArray {
            val urls = (1..detail.pageCount).associateWith { "https://example.test/${quality.value}/$it" }
            val page = GalleryPage(601, urls.getValue(601))
            val bytes = TestMediaFixtures.validPng(quality.value)
            writeSavedPage(folder, downloadPageFileKey(page.pageUrl, page.index, quality), page, bytes, Json)
            writePageIndex(folder, KnownPageLinks(urls, quality.value), Json)
            return bytes
        }

        for (quality in listOf(GalleryDownloadQuality.STANDARD, GalleryDownloadQuality.ORIGINAL)) {
            val expected = save(quality)
            for (sourceRoot in listOf(layout.root.absolutePath, "")) {
                reads.clear()
                val original = loader.loadOriginal(detail, 601, false, false, true, sourceRoot, null)
                assertArrayEquals(expected, original.bytes)
                assertEquals(listOf(folder), reads)

                reads.clear()
                val cached = loader.readCachedOriginal(detail, 601, false, true, sourceRoot)
                assertArrayEquals(expected, cached?.bytes)
                assertEquals(listOf(folder), reads)

                reads.clear()
                val preview = loader.fetchForThumbnail(detail, 601, sourceRoot, preferOriginal = false)
                assertArrayEquals(expected, preview.bytes)
                assertEquals(listOf(folder), reads)
            }
        }
        reads.clear()
        assertNull(loader.readCachedOriginal(detail, 602, false, true, ""))
        assertEquals(listOf(folder), reads)
    }
}
