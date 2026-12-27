package com.raven.app

import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.feature.settings.lansync.LanMediaCatalog
import java.io.File
import java.util.UUID
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import com.raven.app.core.media.reader.commitDownload

@RunWith(AndroidJUnit4::class)
class LanGalleryImportAndroidTest {
    @Test
    fun selectedPagesSurviveExportInstallAndRepeatImport() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "lan-gallery-${UUID.randomUUID()}").apply { mkdirs() }
        val db = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            val downloads = DownloadStateRepository(db.downloadItemDao(), transactionRunner = TestRoomTransactionRunner(db))
            val item = MediaItem(SiteId.NHENTAI, "package", "https://example.test/book", MediaKind.COMIC, "Source")
            val pages = (1..5).map { GalleryPage(it, "${item.url}/$it") }
            val detail = GalleryDetail(item, pageCount = 5, pages = pages)
            val storage = listOf("sender", "receiver").map {
                StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = File(root, it))
            }
            val repos = storage.map {
                GalleryPageRepository(
                    context, RavenHttpClient(), it, LocalLibraryImporter(null, File(it.privateRoot, "library")),
                    siteRegistryProvider = { error("Import must work offline") },
                )
            }
            val catalogs = storage.mapIndexed { i, store ->
                LanMediaCatalog(downloads, store, GlobalContext.get().get(), repos[i], File(store.privateRoot, "temp"))
            }
            val source = repos[0].bookFolder(item.siteId, item.id, storage[0].ensure()).apply { mkdirs() }
            writeGalleryFixture(source, detail, setOf(1, 3))
            repos[0].commitDownload(item.siteId, item.id, storage[0].layout(), setOf(1, 3))
            val offer = catalogs[0].listOffers().single()
            val id = "${item.siteId.value}:${item.id}"
            downloads.upsert(DownloadItem(
                id, item.siteId, item.id, item.url, "Local title", "local cover", DownloadKind.COMIC,
                status = DownloadStatus.PAUSED, selectedPages = listOf(1, 3), groupName = "Keep",
                priority = 9, pinnedKeep = true, createdAt = 42,
            ))
            catalogs[0].export(offer).use { exported ->
                coroutineScope { repeat(2) { launch { catalogs[1].install(offer, exported.file) } } }
            }
            val saved = requireNotNull(downloads.getById(id))
            assertEquals(DownloadStatus.COMPLETED, saved.status)
            assertEquals(listOf(1, 3), saved.selectedPages)
            assertEquals(2, saved.completedUnits)
            assertEquals(2, saved.totalUnits)
            assertEquals("Local title", saved.title)
            assertEquals("local cover", saved.coverUrl)
            assertEquals("Keep", saved.groupName)
            assertEquals(9, saved.priority)
            assertTrue(saved.pinnedKeep)
            assertEquals(42L, saved.createdAt)
            val snapshot = repos[1].loadDetail(item.siteId, item.id, item.url, offlineOnly = true)
            assertFalse(snapshot.isComplete)
            assertEquals(listOf(1, 3), snapshot.downloadedPages)
            assertTrue(repos[1].loadOriginalPage(detail, 3, offlineOnly = true).bytes.isNotEmpty())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}

internal fun writeGalleryFixture(source: File, detail: GalleryDetail, selected: Set<Int>) {
    File(source, "book.json").writeText(Json.encodeToString(GalleryDetail.serializer(), detail))
    val links = JSONObject()
    val bitmap = Bitmap.createBitmap(96, 128, Bitmap.Config.ARGB_8888)
    try {
        for (index in selected) {
            val page = detail.pages.single { it.index == index }
            bitmap.eraseColor(android.graphics.Color.rgb(70 + index % 120, 95, 150))
            val key = StorageRootManager.sha256Hex("${page.pageUrl}#$index")
            val image = File(source, "$key.image")
            image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val meta = JSONObject().put("page", JSONObject(Json.encodeToString(GalleryPage.serializer(), page)))
                .put("encodedBytes", image.length())
            File(source, "$key.page.json").writeText(meta.toString())
            links.put(index.toString(), page.pageUrl)
        }
    } finally {
        bitmap.recycle()
    }
    File(source, "links.json").writeText(JSONObject().put("links", links).toString())
}
