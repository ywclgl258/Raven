package com.raven.app.core.media.reader

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.StripSlice
import java.util.zip.ZipFile
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GalleryImageCoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `image structure validator verifies container completeness and 4MP power-of-2 inSampleSize`() {
        assertTrue(ImageStructureValidator.isCompleteImageBytes(TestMediaFixtures.validPng()))
        assertFalse(ImageStructureValidator.isCompleteImageBytes(TestMediaFixtures.truncatedPng()))
        assertTrue(ImageStructureValidator.isCompleteImageBytes(TestMediaFixtures.validJpeg()))
        assertFalse(ImageStructureValidator.isCompleteImageBytes(TestMediaFixtures.truncatedJpeg()))
        assertTrue(ImageStructureValidator.isCompleteImageBytes(TestMediaFixtures.validGif()))
        assertTrue(ImageStructureValidator.isCompleteImageBytes(TestMediaFixtures.validWebp()))

        // 4000x4000 = 16MP -> sample 2 gives 2000x2000 = 4MP <= 4_000_000
        assertEquals(2, ImageStructureValidator.computeInSampleSize(4000, 4000, 4_000_000L))
        // 8000x8000 = 64MP -> sample 4 gives 2000x2000 = 4MP
        assertEquals(4, ImageStructureValidator.computeInSampleSize(8000, 8000, 4_000_000L))
        // 1200x1800 = 2.16MP -> sample 1
        assertEquals(1, ImageStructureValidator.computeInSampleSize(1200, 1800, 4_000_000L))
    }

    @Test
    fun `strip renderer passes persisted seed fields to the supplied geometry hook`() {
        val renderer = JmcomicBitmapUnscrambler()
        val page = GalleryPage(
            index = 1,
            pageUrl = "https://gallery.example.test/page",
            imageUrl = "https://gallery.example.test/image",
            unscrambleSeed = "42:11:page:001",
        )
        val hook = object : ImageUnscrambler {
            override fun computeStripCount(chapterId: Long, scrambleId: Long, filenameStem: String): Int {
                assertEquals(42L, chapterId)
                assertEquals(11L, scrambleId)
                assertEquals("page:001", filenameStem)
                return 4
            }

            override fun computeSlicePlan(imageHeight: Int, stripCount: Int): List<StripSlice> =
                error("Strip count resolution does not need a slice plan")
        }
        assertEquals(4, renderer.resolveStripCount(page, hook))
        assertTrue(renderer.needsUnscramble(page, hook))
        assertEquals(6, renderer.resolveStripCount(page.copy(stripCount = 6, unscrambleSeed = "invalid"), hook))
        assertEquals(0, renderer.resolveStripCount(page.copy(unscrambleSeed = "invalid"), hook))
        assertFalse(renderer.needsUnscramble(page, ImageUnscrambler.None))
    }

    @Test
    fun `strip renderer rejects invalid dimensions and excessive pixel counts`() {
        val renderer = JmcomicBitmapUnscrambler()
        assertTrue(renderer.validateDimensions(1080, 1920, 4))
        assertTrue(renderer.validateDimensions(1080, 1920, 0))
        assertFalse(renderer.validateDimensions(0, 1920, 4))
        assertFalse(renderer.validateDimensions(1080, 0, 4))
        assertFalse(renderer.validateDimensions(1080, 2, 4))
        assertFalse(renderer.validateDimensions(Int.MAX_VALUE, Int.MAX_VALUE, 4))
    }

    // ---- GalleryExporter ----

    @Test
    fun `gallery exporter builds cbz archive, enforces 100 share cap, and cleans staging on failure`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val stagingRoot = tempFolder.newFolder("exports")
            val exporter = GalleryExporter(
                stagingRoot = stagingRoot,
                dispatchers = CustomAppDispatchers(dispatcher),
                requireAndroidImageDecoder = false,
            )

            // CBZ export with selected pages
            val prepared = exporter.prepare(
                title = "My/Comic:Vol*1",
                pages = listOf(3, 1, 2),
                mode = ExportMode.CBZ,
                loadPageBytes = { idx -> TestMediaFixtures.validPng("p$idx") },
            )
            assertEquals(1, prepared.files.size)
            val cbzFile = prepared.files.single().file
            assertTrue(cbzFile.name.endsWith(".cbz"))
            assertFalse(cbzFile.name.contains('/'))
            ZipFile(cbzFile).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("000001.png", "000002.png", "000003.png"), names)
            }
            exporter.removeStagingFolder(prepared.folder)
            assertFalse(prepared.folder.exists())

            // Share mode strictly rejects > 100 pages
            var shareRejected = false
            try {
                exporter.prepare(
                    title = "TooMany",
                    pages = (1..101).toList(),
                    mode = ExportMode.SHARE_IMAGES,
                    loadPageBytes = { TestMediaFixtures.validPng() },
                )
            } catch (_: IllegalArgumentException) {
                shareRejected = true
            }
            assertTrue(shareRejected)

            // Failure during load cleans up temporary staging directory automatically
            var exportFailed = false
            try {
                exporter.prepare(
                    title = "Failing",
                    pages = listOf(1, 2),
                    mode = ExportMode.CBZ,
                    loadPageBytes = { page ->
                        if (page == 2) throw IllegalStateException("page 2 missing")
                        TestMediaFixtures.validPng("p1")
                    },
                )
            } catch (_: IllegalStateException) {
                exportFailed = true
            }
            assertTrue(exportFailed)
            assertEquals(0, stagingRoot.listFiles().orEmpty().size)
        }
}
