package com.raven.app.core.media.reader

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.TestMediaFixtures
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageProbeTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun probesValidContainersIncludingLargeAvif() {
        assumeTrue(RustParsers.load())
        val largeAvif = buildIso("avif", mdatPayloadSize = 12 * 1024)
        val cases = listOf(
            "jpeg" to TestMediaFixtures.validJpeg(),
            "png" to TestMediaFixtures.validPng(),
            "webp" to TestMediaFixtures.validWebp(),
            "avif" to largeAvif,
        )
        for ((expectedFormat, bytes) in cases) {
            val file = temp.newFile("valid-$expectedFormat.img").apply { writeBytes(bytes) }
            val probe = ImageStructureValidator.probeImageFile(file, 64 * 1024L)
            assertNotNull(probe)
            assertTrue("$expectedFormat should be valid", probe!!.valid)
            assertEquals(expectedFormat, probe.format)
            assertEquals(bytes.size.toLong(), probe.sizeBytes)
        }
    }

    @Test
    fun rejectsTruncatedHtmlOversizedAndMissingFiles() {
        assumeTrue(RustParsers.load())
        val truncatedPng = temp.newFile("trunc.png").apply { writeBytes(TestMediaFixtures.truncatedPng()) }
        val truncPngProbe = ImageStructureValidator.probeImageFile(truncatedPng, 64 * 1024L)
        assertNotNull(truncPngProbe)
        assertFalse(truncPngProbe!!.valid)
        assertEquals("png", truncPngProbe.format)

        val truncatedJpeg = temp.newFile("trunc.jpg").apply { writeBytes(TestMediaFixtures.truncatedJpeg()) }
        val truncJpegProbe = ImageStructureValidator.probeImageFile(truncatedJpeg, 64 * 1024L)
        assertNotNull(truncJpegProbe)
        assertFalse(truncJpegProbe!!.valid)
        assertEquals("jpeg", truncJpegProbe.format)

        val html = temp.newFile("error.html").apply {
            writeBytes("<!DOCTYPE html><html><body>forbidden</body></html>".encodeToByteArray())
        }
        val htmlProbe = ImageStructureValidator.probeImageFile(html, 64 * 1024L)
        assertNotNull(htmlProbe)
        assertFalse(htmlProbe!!.valid)
        assertEquals("unknown", htmlProbe.format)

        val validPng = TestMediaFixtures.validPng()
        val oversized = temp.newFile("oversized.png").apply { writeBytes(validPng) }
        val oversizedProbe = ImageStructureValidator.probeImageFile(oversized, validPng.size.toLong() - 1L)
        assertNotNull(oversizedProbe)
        assertFalse(oversizedProbe!!.valid)
        assertEquals(validPng.size.toLong(), oversizedProbe.sizeBytes)

        val missing = ImageStructureValidator.probeImageFile(File(temp.root, "missing.png"), 64 * 1024L)
        assertNotNull(missing)
        assertFalse(missing!!.valid)
        assertEquals("unknown", missing.format)
        assertEquals(0L, missing.sizeBytes)
    }

    private fun buildIso(brand: String, mdatPayloadSize: Int): ByteArray {
        val mdatLen = 8 + mdatPayloadSize
        return ByteBuffer.allocate(16 + mdatLen).apply {
            putInt(16)
            put("ftyp".encodeToByteArray())
            put(brand.encodeToByteArray())
            putInt(0)
            putInt(mdatLen)
            put("mdat".encodeToByteArray())
            put(ByteArray(mdatPayloadSize) { 0x5A })
        }.array()
    }
}
