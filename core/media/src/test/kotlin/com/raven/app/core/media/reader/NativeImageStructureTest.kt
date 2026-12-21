package com.raven.app.core.media.reader

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.TestMediaFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeImageStructureTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun completeImagesAndEveryTruncationAgreeWithLegacyReader() {
        val samples = listOf(
            TestMediaFixtures.validPng(), TestMediaFixtures.validGif(), TestMediaFixtures.validJpeg(),
            TestMediaFixtures.validWebp(),
            "BM".encodeToByteArray() + byteArrayOf(15, 0, 0, 0, 0, 0, 0, 0, 14, 0, 0, 0, 1),
            iso("heic"), iso("mif1"), iso("avif"), iso("avis"), iso("????"),
        )
        for (sample in samples) for (length in 1..sample.size) {
            val bytes = sample.copyOf(length)
            val local = ImageContainerStructure(bytes)
            assertEquals(local.detectMime(), ImageStructureValidator.detectContainerMime(bytes))
            assertEquals(local.heifMime(), ImageStructureValidator.detectHeifContainerMime(bytes))
            for (declared in listOf(null, "image/heic", "image/avif", "image/heif", "image/jpeg")) {
                val expected = local.isComplete(declared)
                assertEquals(expected, ImageStructureValidator.isCompleteImageBytes(bytes, declaredMime = declared))
                if (RustParsers.available) assertEquals(expected, NativeImageStructure.inspect(bytes, declared)?.complete)
            }
        }
    }

    @Test
    fun fileLengthAndChunkBoundariesAreVerified() {
        val target = temp.newFile("图页-01.img")
        for (size in listOf(4095, 4096, 4097, 65535, 65536)) {
            val jpeg = TestMediaFixtures.validJpeg()
            val bytes = jpeg.copyOf(jpeg.size - 2) + ByteArray(size) + jpeg.copyOfRange(jpeg.size - 2, jpeg.size)
            target.writeBytes(bytes)
            val expected = ImageContainerStructure(bytes).isComplete(null)
            assertEquals(expected, ImageStructureValidator.isValidImageFile(target, requireAndroidDecoder = false))
            assertFalse(ImageStructureValidator.isCompleteImageFileStructure(target, maxBytes = target.length() - 1))
            if (RustParsers.available) {
                assertEquals(expected, NativeImageStructure.inspect(target, target.length(), null)?.complete)
                assertEquals(false, NativeImageStructure.inspect(target, target.length() + 1, null)?.complete)
            }
        }
    }

    private fun iso(brand: String) =
        byteArrayOf(0, 0, 0, 16) + "ftyp$brand".encodeToByteArray() +
            ByteArray(4) + byteArrayOf(0, 0, 0, 9) + "mdat_".encodeToByteArray()
}
