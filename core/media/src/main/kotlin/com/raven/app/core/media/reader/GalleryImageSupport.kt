package com.raven.app.core.media.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Size
import androidx.core.graphics.scale
import com.raven.app.core.network.AvifBitmapDecoder
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import com.raven.app.core.network.RavenHttpCall
import com.raven.app.core.network.RavenHttpCallback
import okhttp3.Response

/**
 * Suspending OkHttp call + bitmap decoding helpers shared by the gallery page repository.
 *
 * Extracted from `GalleryPageRepository` as stateless functions so they can be reused by download
 * and cache collaborators without dragging the repository state along.
 */

internal suspend fun <T> RavenHttpCall.consumeResponse(
    mapRequestFailure: (IOException) -> Throwable = { it },
    read: (Response) -> T,
): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : RavenHttpCallback {
        override fun onFailure(call: RavenHttpCall, e: IOException) {
            if (!continuation.isActive) return
            val failure = try {
                mapRequestFailure(e)
            } catch (mappingFailure: Throwable) {
                mappingFailure
            }
            continuation.resumeWithException(failure)
        }

        override fun onResponse(call: RavenHttpCall, response: Response) {
            try {
                val value = response.use {
                    if (!continuation.isActive) return
                    read(it)
                }
                continuation.resume(value)
            } catch (failure: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(failure)
            }
        }
    })
}

internal fun galleryDecodePixelBudget(isLowRamDevice: Boolean, densityDpi: Int, smallestWidthDp: Int): Long {
    val highDensity = densityDpi >= 320
    return when {
        isLowRamDevice -> if (highDensity) 4_000_000L else 3_000_000L
        smallestWidthDp >= 600 -> if (highDensity) 8_000_000L else 6_000_000L
        else -> ImageStructureValidator.DEFAULT_MAX_DECODE_PIXELS
    }
}

internal fun decodeSampledBitmap(bytes: ByteArray, maxPixels: Long): Bitmap {
    if (ImageStructureValidator.detectHeifContainerMime(bytes) == "image/avif") {
        return AvifBitmapDecoder.decode(bytes, maxPixels)?.bitmap
            ?: error("AVIF 图片无效或超过解码上限")
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    check(bounds.outWidth > 0 && bounds.outHeight > 0) { "图源未返回可识别的图片，请重试此页" }
    val sample = ImageStructureValidator.computeInSampleSize(bounds.outWidth, bounds.outHeight, maxPixels)
    return BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: error("图片解码失败，请重试此页")
}

internal fun decodeThumbnailBitmap(bytes: ByteArray, targetSizePx: Int, maxPixels: Long): Bitmap? {
    if (targetSizePx <= 0) return null
    if (ImageStructureValidator.detectHeifContainerMime(bytes) == "image/avif") {
        return AvifBitmapDecoder.decode(bytes, maxPixels) { width, height ->
            val longEdge = maxOf(width, height)
            Size(
                ImageStructureValidator.computeThumbnailEdge(width, longEdge, targetSizePx),
                ImageStructureValidator.computeThumbnailEdge(height, longEdge, targetSizePx),
            )
        }?.bitmap
    }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    val width = opts.outWidth
    val height = opts.outHeight
    if (width <= 0 || height <= 0) return null
    val longEdge = maxOf(width, height)
    opts.inJustDecodeBounds = false
    opts.inSampleSize = ImageStructureValidator.computeThumbnailSampleSize(longEdge, targetSizePx)
    val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
    val dstW = ImageStructureValidator.computeThumbnailEdge(width, longEdge, targetSizePx)
    val dstH = ImageStructureValidator.computeThumbnailEdge(height, longEdge, targetSizePx)
    if (sampled.width == dstW && sampled.height == dstH) return sampled
    val scaled = try {
        sampled.scale(dstW, dstH, true)
    } catch (error: Throwable) {
        sampled.recycle()
        throw error
    }
    if (scaled !== sampled) sampled.recycle()
    return scaled
}

internal const val MIN_VIEWPORT_DECODE_PIXELS: Long = 1_500_000L

/**
 * Clamps the device decode budget to a viewport-derived budget so a full-screen reader does not
 * decode far more pixels than it can display. A null/zero viewport keeps the previous behavior so
 * thumbnails, downloads, and pre-layout loads are unaffected.
 */
internal fun effectiveDecodePixelBudget(deviceBudget: Long, viewportBudget: Long?): Long {
    if (viewportBudget == null || viewportBudget <= 0L) return deviceBudget
    return minOf(deviceBudget, viewportBudget.coerceAtLeast(MIN_VIEWPORT_DECODE_PIXELS))
}
