package com.raven.app.core.media.reader

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.media.TestMediaFixtures
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeCbzPackerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `packs source files into store mode cbz with matching crc and payloads`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val stagingRoot = tempFolder.newFolder("exports")
        val sourceDir = tempFolder.newFolder("source")
        val exporter = GalleryExporter(
            stagingRoot = stagingRoot,
            dispatchers = CustomAppDispatchers(dispatcher),
            requireAndroidImageDecoder = false,
        )

        val page1 = TestMediaFixtures.validPng("page-1")
        val page2 = TestMediaFixtures.validJpeg("page-2")
        val page3 = TestMediaFixtures.validPng("page-3")
        val file1 = File(sourceDir, "p1.bin").apply { writeBytes(page1) }
        val file2 = File(sourceDir, "p2.bin").apply { writeBytes(page2) }
        val file3 = File(sourceDir, "p3.bin").apply { writeBytes(page3) }

        val prepared = exporter.prepareCbzFromFiles(
            title = "My/Comic:Vol*1",
            entries = listOf(3 to file3, 1 to file1, 2 to file2),
            validateImages = true,
        )

        assertEquals(ExportMode.CBZ, prepared.mode)
        assertEquals(1, prepared.files.size)
        val cbzFile = prepared.files.single().file
        assertEquals(GalleryExporter.CBZ_MIME_TYPE, prepared.files.single().mimeType)
        assertEquals("My_Comic_Vol_1.cbz", cbzFile.name)
        ZipFile(cbzFile).use { zip ->
            val zipEntries = zip.entries().toList()
            assertEquals(listOf("000001.png", "000002.jpg", "000003.png"), zipEntries.map { it.name })
            zipEntries.zip(listOf(page1, page2, page3)).forEach { (entry, expected) ->
                assertEquals(ZipEntry.STORED, entry.method)
                assertEquals(expected.size.toLong(), entry.size)
                assertEquals(expected.size.toLong(), entry.compressedSize)
                val crc = CRC32().apply { update(expected) }.value
                assertEquals(crc, entry.crc)
                val actual = zip.getInputStream(entry).use { it.readBytes() }
                assertTrue(actual.contentEquals(expected))
            }
        }
        exporter.removeStagingFolder(prepared.folder)
        assertFalse(prepared.folder.exists())
    }

    @Test
    fun `corrupt image fails and removes staging folder and temp file`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val stagingRoot = tempFolder.newFolder("exports")
        val sourceDir = tempFolder.newFolder("source")
        val exporter = GalleryExporter(
            stagingRoot = stagingRoot,
            dispatchers = CustomAppDispatchers(dispatcher),
            requireAndroidImageDecoder = false,
        )
        val corrupt = File(sourceDir, "bad.bin").apply {
            writeBytes(TestMediaFixtures.truncatedPng())
        }

        var failed = false
        try {
            exporter.prepareCbzFromFiles(
                title = "Broken",
                entries = listOf(1 to corrupt),
                validateImages = true,
            )
        } catch (_: IllegalStateException) {
            failed = true
        }

        assertTrue(failed)
        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
        assertFalse(tempFolder.root.walkTopDown().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun `file extension is used when image validation is disabled`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val stagingRoot = tempFolder.newFolder("exports")
        val sourceDir = tempFolder.newFolder("source")
        val exporter = GalleryExporter(
            stagingRoot = stagingRoot,
            dispatchers = CustomAppDispatchers(dispatcher),
            requireAndroidImageDecoder = false,
        )
        val bytes = "raw-bytes-not-an-image".toByteArray()
        val source = File(sourceDir, "raw.JPG").apply { writeBytes(bytes) }

        val prepared = exporter.prepareCbzFromFiles(
            title = "Raw",
            entries = listOf(1 to source),
            validateImages = false,
        )

        ZipFile(prepared.files.single().file).use { zip ->
            val entry = zip.entries().toList().single()
            assertEquals("000001.jpg", entry.name)
            assertEquals(bytes.size.toLong(), entry.size)
            assertTrue(zip.getInputStream(entry).use { it.readBytes() }.contentEquals(bytes))
        }
        exporter.removeStagingFolder(prepared.folder)
    }
}
