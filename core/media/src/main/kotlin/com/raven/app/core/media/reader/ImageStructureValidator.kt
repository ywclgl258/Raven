package com.raven.app.core.media.reader

import android.graphics.BitmapFactory
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.AvifBitmapDecoder
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale
import okio.buffer
import okio.source

/** Checks image containers and bounds without allocating decoded pixel buffers. */
object ImageStructureValidator {
    const val DEFAULT_MAX_GALLERY_IMAGE_BYTES: Long = 24L * 1024L * 1024L
    const val DEFAULT_MAX_DECODE_PIXELS: Long = 4_000_000L

    val SUPPORTED_IMAGE_EXTENSIONS: Set<String> = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heif", "heic",
    )

    private val mimeExtensions = mapOf(
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "image/x-ms-bmp" to "bmp",
        "image/avif" to "avif",
    )

    fun isSupportedImageName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT) in SUPPORTED_IMAGE_EXTENSIONS

    /** Power-of-two [BitmapFactory.Options.inSampleSize] keeping decoded pixels within the budget. */
    fun computeInSampleSize(width: Int, height: Int, maxPixels: Long = DEFAULT_MAX_DECODE_PIXELS): Int {
        if (width <= 0 || height <= 0 || maxPixels <= 0L) return 1
        var sample = 1
        // Account for decoders that round sampled edges up.
        while (sample <= Int.MAX_VALUE / 2 &&
            ((width.toLong() + sample - 1) / sample) * ((height.toLong() + sample - 1) / sample) > maxPixels
        ) {
            sample *= 2
        }
        return sample
    }

    fun computeThumbnailSampleSize(longEdge: Int, targetSizePx: Int): Int {
        if (longEdge <= 0 || targetSizePx <= 0) return 1
        var sample = 1
        while (longEdge / sample / 2 >= targetSizePx) sample *= 2
        return sample
    }

    fun computeThumbnailEdge(edge: Int, longEdge: Int, targetSizePx: Int): Int {
        if (edge <= 0 || longEdge <= 0 || targetSizePx <= 0) return 1
        return (edge.toLong() * minOf(longEdge, targetSizePx) / longEdge).toInt().coerceAtLeast(1)
    }

    fun detectContainerMime(bytes: ByteArray): String? =
        if (bytes.isEmpty()) null else ImageContainerStructure(bytes).detectMime()

    fun detectHeifContainerMime(bytes: ByteArray): String? =
        if (bytes.size < 16) null else ImageContainerStructure(bytes).heifMime()

    fun extensionForMime(mime: String, bytes: ByteArray = ByteArray(0)): String = when (val type = mime.lowercase(Locale.ROOT)) {
        "image/heif", "image/heic" -> if (detectHeifContainerMime(bytes) == "image/avif") "avif" else "heic"
        else -> mimeExtensions[type] ?: error("暂不支持此图片格式：$mime")
    }

    fun isCompleteImageBytes(
        bytes: ByteArray,
        maxBytes: Long = DEFAULT_MAX_GALLERY_IMAGE_BYTES,
        declaredMime: String? = null,
    ): Boolean = bytes.size.toLong() in 1L..maxBytes && ImageContainerStructure(bytes).isComplete(declaredMime)

    fun isCompleteImageFileStructure(
        file: File,
        maxBytes: Long = DEFAULT_MAX_GALLERY_IMAGE_BYTES,
        declaredMime: String? = null,
    ): Boolean = imageFileCheck("Unable to read image container") {
        val length = file.length()
        if (!file.isFile || length !in 1L..maxBytes) return false
        RandomAccessFile(file, "r").use { input ->
            ImageContainerStructure(length) { offset, buffer, count ->
                input.seek(offset)
                input.readFully(buffer, 0, count)
            }.isComplete(declaredMime)
        }
    }

    fun isValidImageBytes(
        bytes: ByteArray,
        maxBytes: Long = DEFAULT_MAX_GALLERY_IMAGE_BYTES,
        requireAndroidDecoder: Boolean = true,
    ): Boolean {
        if (bytes.size.toLong() !in 1L..maxBytes) return false
        if (!requireAndroidDecoder) return isCompleteImageBytes(bytes, maxBytes)
        val heifMime = detectHeifContainerMime(bytes)
        if (heifMime == "image/avif") {
            return isCompleteImageBytes(bytes, maxBytes) && AvifBitmapDecoder.hasValidHeader(bytes)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0 &&
            isCompleteImageBytes(bytes, maxBytes, declaredMime = heifMime ?: bounds.outMimeType)
    }

    fun isValidImageFile(
        file: File,
        maxBytes: Long = DEFAULT_MAX_GALLERY_IMAGE_BYTES,
        requireAndroidDecoder: Boolean = true,
    ): Boolean = imageFileCheck("Unable to decode image bounds") {
        if (!file.isFile || file.length() !in 1L..maxBytes) return false
        if (!requireAndroidDecoder) return isCompleteImageFileStructure(file, maxBytes)
        file.source().buffer().use { source ->
            if (AvifBitmapDecoder.matches(source)) {
                return isCompleteImageFileStructure(file, maxBytes) && AvifBitmapDecoder.hasValidHeader(source, maxBytes)
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        bounds.outWidth > 0 && bounds.outHeight > 0 &&
            isCompleteImageFileStructure(file, maxBytes, declaredMime = bounds.outMimeType)
    }

    private inline fun imageFileCheck(message: String, check: () -> Boolean): Boolean = suspendRunCatching(check)
        .onFailure { failure ->
            if (failure !is IOException && failure !is RuntimeException) throw failure
            RavenLog.w("ImageStructureValidator", message, failure)
        }.getOrDefault(false)
}
