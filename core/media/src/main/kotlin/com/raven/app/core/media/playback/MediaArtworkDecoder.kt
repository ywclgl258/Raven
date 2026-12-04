package com.raven.app.core.media.playback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Size
import androidx.core.graphics.scale
import com.raven.app.core.network.AvifBitmapDecoder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Thread-safe bounded LRU cache evicting by both entry count and estimated byte budget.
 */
internal class BoundedArtworkLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val maxBytes: Int,
    private val sizeOf: (V) -> Int,
) {
    private data class Entry<V>(val value: V, val bytes: Int)

    private val lock = Any()
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, /* accessOrder = */ true)
    private var totalBytes: Int = 0

    fun get(key: K): V? = synchronized(lock) { entries[key]?.value }

    fun put(key: K, value: V) {
        if (maxEntries <= 0 || maxBytes <= 0) return
        val bytes = sizeOf(value).coerceAtLeast(1)
        if (bytes > maxBytes) return
        synchronized(lock) {
            entries.remove(key)?.let { previous -> totalBytes -= previous.bytes }
            entries[key] = Entry(value, bytes)
            totalBytes += bytes
            trimLocked()
        }
    }

    fun remove(key: K): V? = synchronized(lock) {
        entries.remove(key)?.also { removed -> totalBytes -= removed.bytes }?.value
    }

    fun clear() = synchronized(lock) {
        entries.clear()
        totalBytes = 0
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun currentBytes(): Int = synchronized(lock) { totalBytes }

    private fun trimLocked() {
        val iterator = entries.entries.iterator()
        while ((entries.size > maxEntries || totalBytes > maxBytes) && iterator.hasNext()) {
            val eldest = iterator.next()
            totalBytes -= eldest.value.bytes
            iterator.remove()
        }
    }
}

/**
 * Computes a power-of-two `BitmapFactory.Options.inSampleSize` so decoded dimensions never exceed
 * [maxDimensionPx] (preventing OOM on high-resolution covers in system media notifications).
 */
internal fun computeArtworkInSampleSize(
    srcWidth: Int,
    srcHeight: Int,
    maxDimensionPx: Int = RavenMediaBitmapLoader.DEFAULT_MAX_ARTWORK_DIMENSION_PX,
): Int {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1
    var sampleSize = 1
    while (sampleSize <= Int.MAX_VALUE / 2 &&
        (srcWidth / sampleSize > maxDimensionPx || srcHeight / sampleSize > maxDimensionPx)
    ) {
        sampleSize *= 2
    }
    return sampleSize
}

/**
 * Computes aspect-preserving target dimensions bounded within [maxDimensionPx].
 */
internal fun computeScaledArtworkDimensions(
    srcWidth: Int,
    srcHeight: Int,
    maxDimensionPx: Int = RavenMediaBitmapLoader.DEFAULT_MAX_ARTWORK_DIMENSION_PX,
): Pair<Int, Int> {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1 to 1
    val longest = max(srcWidth, srcHeight)
    if (longest <= maxDimensionPx) return srcWidth to srcHeight
    val scale = maxDimensionPx.toFloat() / longest.toFloat()
    val dstWidth = (srcWidth * scale).roundToInt().coerceIn(1, maxDimensionPx)
    val dstHeight = (srcHeight * scale).roundToInt().coerceIn(1, maxDimensionPx)
    return dstWidth to dstHeight
}

internal fun decodeBoundedBitmap(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        val sampleSize = computeArtworkInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
        if (decoded != null) {
            return scaleDownIfNeeded(decoded, maxDimensionPx)
        }
    }
    // Fallback for AVIF covers on API 24-30 where BitmapFactory lacks native AVIF support.
    val avif = tryMediaOperation("MediaArtwork", "Could not decode AVIF fallback") {
        AvifBitmapDecoder.decode(
            bytes = bytes,
            maxPixels = MAX_AVIF_PIXELS,
        ) { width, height ->
            val (dstWidth, dstHeight) = computeScaledArtworkDimensions(width, height, maxDimensionPx)
            Size(dstWidth, dstHeight)
        }
    }
    return avif?.bitmap?.let { scaleDownIfNeeded(it, maxDimensionPx) }
}

private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimensionPx: Int): Bitmap {
    if (maxDimensionPx <= 0 || (bitmap.width <= maxDimensionPx && bitmap.height <= maxDimensionPx)) {
        return bitmap
    }
    val (dstWidth, dstHeight) = computeScaledArtworkDimensions(bitmap.width, bitmap.height, maxDimensionPx)
    if (dstWidth == bitmap.width && dstHeight == bitmap.height) return bitmap
    val scaled = bitmap.scale(dstWidth, dstHeight)
    if (scaled !== bitmap) {
        bitmap.recycle()
    }
    return scaled
}

private const val MAX_AVIF_PIXELS: Long = 4_000_000L
