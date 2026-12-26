package com.raven.app.core.network

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Semaphore
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import okio.BufferedSource
import org.aomedia.avif.android.AvifDecoder

/** Shared, bounded first-frame AVIF decoding for Coil and the gallery reader. */
object AvifBitmapDecoder {
    private const val MAX_ENCODED_BYTES = 50L * 1024 * 1024
    private const val MAX_SOFTWARE_SOURCE_PIXELS = 16_000_000L
    private const val MAX_PLATFORM_SOURCE_PIXELS = 64_000_000L
    private const val MAX_FTYP_BYTES = 4_096L
    private const val FTYP = 0x66747970
    private const val AVIF = 0x61766966
    private const val AVIS = 0x61766973
    private val softwareDecodeSemaphore = Semaphore(2)

    data class Result(val bitmap: Bitmap, val isSampled: Boolean)

    /** Inspect the major and compatible brands without consuming the source. */
    fun matches(source: BufferedSource): Boolean {
        val header = source.peek()
        if (!header.request(16)) return false
        val boxSize = header.readInt().toLong() and 0xffffffffL
        if (boxSize < 16 || header.readInt() != FTYP) return false
        val majorBrand = header.readInt()
        if (majorBrand == AVIF || majorBrand == AVIS) return true
        header.skip(4) // Minor version.
        val compatibleBrands = (minOf(boxSize, MAX_FTYP_BYTES) - 16) / 4
        repeat(compatibleBrands.toInt()) {
            if (!header.request(4)) return false
            val brand = header.readInt()
            if (brand == AVIF || brand == AVIS) return true
        }
        return false
    }

    // Platform ImageDecoder (API 31+) runs concurrently; libavif software decoding is bounded by Semaphore(2).
    fun decode(
        bytes: ByteArray,
        maxPixels: Long,
        allowHardware: Boolean = false,
        requestedSize: (Int, Int) -> Size = ::Size,
    ): Result? {
        if (bytes.size.toLong() !in 1..MAX_ENCODED_BYTES) return null
        return decodeBuffer(ByteBuffer.wrap(bytes), maxPixels, allowHardware, requestedSize)
    }

    fun decode(
        source: BufferedSource,
        maxBytes: Long,
        maxPixels: Long,
        allowHardware: Boolean = false,
        requestedSize: (Int, Int) -> Size,
    ): Result? {
        val encoded = readEncoded(source, maxBytes) ?: return null
        return decodeBuffer(encoded, maxPixels, allowHardware, requestedSize)
    }

    fun decode(
        file: File,
        maxBytes: Long,
        maxPixels: Long,
        allowHardware: Boolean = false,
        requestedSize: (Int, Int) -> Size = ::Size,
    ): Result? {
        require(maxPixels > 0)
        val limit = minOf(maxBytes, MAX_ENCODED_BYTES)
        if (limit <= 0L || file.length() !in 1L..limit) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val platformResult = try {
                Platform.decode(
                    source = ImageDecoder.createSource(file),
                    allowHardware = allowHardware,
                    outputSize = boundedOutputSize(maxPixels, MAX_PLATFORM_SOURCE_PIXELS, requestedSize),
                )
            } catch (_: InvalidSourceSize) {
                RavenLog.d("AvifBitmapDecoder", "Rejected invalid AVIF dimensions")
                return null
            }
            if (platformResult != null) return platformResult
        }
        val encoded = readFileToDirectBuffer(file, limit) ?: return null
        return try {
            decodeSoftware(
                encoded = encoded,
                outputSize = boundedOutputSize(maxPixels, MAX_SOFTWARE_SOURCE_PIXELS, requestedSize),
            )
        } catch (_: InvalidSourceSize) {
            RavenLog.d("AvifBitmapDecoder", "Rejected invalid AVIF dimensions")
            null
        }
    }

    fun hasValidHeader(bytes: ByteArray): Boolean {
        if (bytes.size.toLong() !in 1..MAX_ENCODED_BYTES) return false
        val direct = ByteBuffer.wrap(bytes).toDirect()
        return withSoftwarePermit { readInfo(direct) != null }
    }

    fun hasValidHeader(source: BufferedSource, maxBytes: Long): Boolean {
        val encoded = readEncoded(source, maxBytes) ?: return false
        return withSoftwarePermit { readInfo(encoded) != null }
    }

    /** libavif needs contiguous input. Read directly into its buffer under the decoder limit. */
    fun hasValidHeader(file: File, maxBytes: Long): Boolean = withSoftwarePermit {
        val encoded = readFileToDirectBuffer(file, minOf(maxBytes, MAX_ENCODED_BYTES)) ?: return@withSoftwarePermit false
        readInfo(encoded) != null
    }

    private fun readEncoded(source: BufferedSource, maxBytes: Long): ByteBuffer? {
        val limit = minOf(maxBytes, MAX_ENCODED_BYTES)
        if (limit <= 0 || source.request(limit + 1)) return null
        val length = source.buffer.size.toInt()
        if (length == 0) return null
        val encoded = ByteBuffer.allocateDirect(length)
        while (encoded.hasRemaining()) {
            if (source.read(encoded) <= 0) return null
        }
        encoded.rewind()
        return encoded
    }

    private fun readFileToDirectBuffer(file: File, limit: Long): ByteBuffer? = try {
        file.inputStream().use { input ->
            val channel = input.channel
            val size = channel.size()
            if (size !in 1L..limit) return null
            val encoded = ByteBuffer.allocateDirect(size.toInt())
            while (encoded.hasRemaining()) {
                if (channel.read(encoded) <= 0) return null
            }
            encoded.rewind()
            encoded
        }
    } catch (_: IOException) {
        RavenLog.d("AvifBitmapDecoder", "Failed to read AVIF file for software fallback")
        null
    }

    private fun boundedOutputSize(
        maxPixels: Long,
        sourceLimit: Long,
        requestedSize: (Int, Int) -> Size,
    ): (Int, Int) -> Size = { width, height ->
        if (width <= 0 || height <= 0 || width.toLong() * height > sourceLimit) {
            throw InvalidSourceSize()
        }
        val requested = requestedSize(width, height)
        fitPixelBudget(requested.width.coerceIn(1, width), requested.height.coerceIn(1, height), maxPixels)
    }

    private fun decodeBuffer(
        encoded: ByteBuffer,
        maxPixels: Long,
        allowHardware: Boolean,
        requestedSize: (Int, Int) -> Size,
    ): Result? {
        require(maxPixels > 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val platformResult = try {
                Platform.decode(
                    source = ImageDecoder.createSource(encoded.duplicate()),
                    allowHardware = allowHardware,
                    outputSize = boundedOutputSize(maxPixels, MAX_PLATFORM_SOURCE_PIXELS, requestedSize),
                )
            } catch (_: InvalidSourceSize) {
                RavenLog.d("AvifBitmapDecoder", "Rejected invalid AVIF dimensions")
                return null
            }
            if (platformResult != null) return platformResult
        }
        return try {
            decodeSoftware(
                encoded = encoded.toDirect(),
                outputSize = boundedOutputSize(maxPixels, MAX_SOFTWARE_SOURCE_PIXELS, requestedSize),
            )
        } catch (_: InvalidSourceSize) {
            RavenLog.d("AvifBitmapDecoder", "Rejected invalid AVIF dimensions")
            null
        }
    }

    private inline fun <T> withSoftwarePermit(block: () -> T): T {
        try {
            softwareDecodeSemaphore.acquire()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException("AVIF software decode interrupted", e)
        }
        try {
            return block()
        } finally {
            softwareDecodeSemaphore.release()
        }
    }

    private fun fitPixelBudget(width: Int, height: Int, maxPixels: Long): Size {
        val pixels = width.toLong() * height
        if (pixels <= maxPixels) return Size(width, height)
        val scale = sqrt(maxPixels.toDouble() / pixels)
        val maxEdge = maxPixels.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return Size((width * scale).toInt().coerceIn(1, maxEdge), (height * scale).toInt().coerceIn(1, maxEdge))
    }

    private fun ByteBuffer.toDirect(): ByteBuffer = if (isDirect) this else
        ByteBuffer.allocateDirect(remaining()).apply {
            put(this@toDirect.duplicate())
            rewind()
        }

    private fun readInfo(encoded: ByteBuffer): AvifDecoder.Info? = AvifDecoder.Info().takeIf { info ->
        AvifDecoder.getInfo(encoded, encoded.remaining(), info) && info.width > 0 && info.height > 0
    }

    private fun decodeSoftware(encoded: ByteBuffer, outputSize: (Int, Int) -> Size): Result? =
        withSoftwarePermit {
            val info = readInfo(encoded) ?: return@withSoftwarePermit null
            val target = outputSize(info.width, info.height)
            val bitmap = createBitmap(target.width, target.height)
            var decoded = false
            try {
                decoded = AvifDecoder.decode(encoded, encoded.remaining(), bitmap, 1)
                if (decoded) Result(bitmap, target.width != info.width || target.height != info.height) else null
            } finally {
                if (!decoded) bitmap.recycle()
            }
        }

    private class InvalidSourceSize : RuntimeException()

    @RequiresApi(Build.VERSION_CODES.S)
    private object Platform {
        fun decode(
            source: ImageDecoder.Source,
            allowHardware: Boolean,
            outputSize: (Int, Int) -> Size,
        ): Result? = try {
            var sampled = false
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val target = outputSize(info.size.width, info.size.height)
                sampled = target != info.size
                decoder.allocator = if (allowHardware) {
                    ImageDecoder.ALLOCATOR_HARDWARE
                } else {
                    ImageDecoder.ALLOCATOR_SOFTWARE
                }
                if (sampled) decoder.setTargetSize(target.width, target.height)
            }
            Result(bitmap, sampled)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            RavenLog.d("AvifBitmapDecoder", "Platform image decoder could not read AVIF, trying software")
            null
        } catch (_: RuntimeException) {
            RavenLog.d("AvifBitmapDecoder", "Platform AVIF decoder failed, trying software")
            null
        }
    }
}
