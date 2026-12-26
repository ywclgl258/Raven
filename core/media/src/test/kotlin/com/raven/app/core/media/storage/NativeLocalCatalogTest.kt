package com.raven.app.core.media.storage

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.reader.DiskBook
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.KnownPageLinks
import com.raven.app.core.media.reader.downloadPageFileKey
import com.raven.app.core.media.reader.nativeAudit
import com.raven.app.core.media.reader.writeSavedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.sun.management.ThreadMXBean
import java.io.File
import java.lang.management.ManagementFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeLocalCatalogTest {
    @get:Rule val temp = TemporaryFolder()

    private fun catalog() = LocalLibraryCatalog(temp.root, { 123L }, false, null)

    private fun book(
        number: Int,
        files: List<String>,
        kind: MediaKind = MediaKind.COMIC,
        thumb: String = "",
    ): LocalBook {
        val id = StorageRootManager.sha256Hex(number.toString())
        val dir = temp.newFolder(id)
        files.forEach { File(dir, it).writeText("x") }
        return LocalBook(id, "书 $number", files, files.size.toLong(), number.toLong(), kind, thumb).also {
            catalog().writeManifest(dir, it)
        }
    }

    @Test
    fun nativeScanMatchesAllBookFieldsAndKeepsRoomMetadataOutOfManifestCache() = runTest {
        val comic = book(1, listOf("10.image", "2.image"))
        val novel = book(2, listOf("chapter_0001.json"), MediaKind.NOVEL, "cover.png")
        val video = book(3, listOf("film.MP4"), MediaKind.VIDEO, "thumb.jpg")
        book(4, listOf("one.image"))
        book(5, listOf("1.image"), thumb = "thumb.png")
        val unsafe = book(6, listOf("video.mp4"), MediaKind.VIDEO)
        val catalog = catalog()
        catalog.writeManifest(catalog.bookFolder(unsafe.id), unsafe.copy(files = listOf("../video.mp4")))
        val expected = listOf(video, novel, comic)
        assertEquals(expected, catalog().listBooksFromDisk())
        val before = RustParsers.operationCounts()?.get(748)?.first ?: 0
        assertEquals(expected, catalog.refresh())
        RustParsers.operationCounts()?.let { assertEquals(before + 1, it.getValue(748).first) }
        val metadata = LocalMediaMetadata(comic.id, title = "编辑", customCoverPage = 2)
        assertEquals(comic.copy(title = "编辑", metadata = metadata.copy(updatedAt = 123L)), catalog.updateMetadata(metadata).last())
        assertEquals(catalog.getBook(comic.id), catalog.books.value.last())
        assertEquals(comic, catalog().listBooks().last())
    }

    @Test
    fun bulkScanAndIndividualLookupsShareCacheStampsAndInvalidation() {
        val book = book(1, listOf("1.image"))
        val catalog = catalog()
        val folder = catalog.bookFolder(book.id)
        val manifest = File(folder, "book.json")
        val fixed = 1_700_000_000_000L
        assertTrue(manifest.setLastModified(fixed))
        assertEquals(book, catalog.listBooks().single())
        manifest.writeText(manifest.readText().replace("书 1", "书 2"))
        assertTrue(manifest.setLastModified(fixed))
        assertEquals(book, catalog.getBook(book.id))
        assertEquals(book, catalog.listBooks().single())
        assertTrue(manifest.setLastModified(fixed + 2000))
        assertEquals("书 2", catalog.listBooks().single().title)
        manifest.writeText(manifest.readText().replace("书 2", "书 200"))
        assertTrue(manifest.setLastModified(fixed + 2000))
        assertEquals("书 200", catalog.listBooks().single().title)
        assertTrue(File(folder, "1.image").delete())
        assertEquals("书 200", catalog.listBooks().single().title)
        catalog.writeManifest(folder, book)
        assertTrue(catalog.listBooks().isEmpty())
    }

    @Test
    fun nativeAuditMatchesKotlinForQualityKeysAndCorruptOrAbsentPages() {
        assumeTrue(RustParsers.available)
        val item = MediaItem(SiteId.LOCAL, "id", "book", MediaKind.COMIC, "Gallery")
        val links = mapOf(1 to "a?1", 2 to "a?2", 3 to "b", 4 to "c", 5 to "  ")
        val bytes = TestMediaFixtures.validPng()
        val quality = GalleryDownloadQuality.ORIGINAL
        val disk = DiskBook(temp.root, GalleryDetail(item, pageCount = 6), KnownPageLinks(links, quality.value),
            emptyList(), false, Json, false)
        fun save(index: Int, url: String, data: ByteArray, tier: GalleryDownloadQuality? = quality) {
            writeSavedPage(temp.root, downloadPageFileKey(url, index, tier), GalleryPage(index, url), data, Json)
        }
        save(1, "a?1", bytes)
        save(2, "a?2", TestMediaFixtures.truncatedJpeg())
        save(3, "b", bytes, null)
        save(4, "c?other", bytes)
        val expected = GalleryAudit(6, listOf(1), listOf(5, 6), listOf(2, 3, 4), bytes.size.toLong())
        assertEquals(expected, disk.auditFromDisk {})
        assertEquals(expected, disk.nativeAudit(false) {})
        assertEquals(expected, disk.audit())
        assertThrows(CancellationException::class.java) { disk.audit { throw CancellationException() } }
    }

    @Test
    fun compareColdAndWarmScansOnTenThousandFiles() {
        assumeTrue(System.getenv("RAVEN_CATALOG_BENCHMARK") == "1")
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assumeTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val names = List(200) { "$it.image" }
        val expected = List(50) { book(it, names) }.reversed()
        fun measure(label: String, scan: () -> List<LocalBook>) {
            val allocated = bean.currentThreadAllocatedBytes
            val start = System.nanoTime()
            val result = scan()
            val elapsed = System.nanoTime() - start
            val delta = bean.currentThreadAllocatedBytes - allocated
            assertEquals(expected, result)
            println("catalog $label ns=$elapsed threadBytes=$delta")
        }
        repeat(4) { round ->
            val native = catalog()
            val kotlin = catalog()
            val scans = listOf("native" to native::listBooks, "kotlin" to kotlin::listBooksFromDisk)
            for ((label, scan) in if (round % 2 == 0) scans else scans.reversed()) {
                measure("$round $label cold", scan)
                measure("$round $label warm", scan)
            }
        }
    }
}
