package com.raven.app.core.media.reader

/** Buffered random access for container checks without allocating a bitmap. */
internal class ImageContainerStructure(
    private val length: Long,
    private val readAt: (Long, ByteArray, Int) -> Unit,
) {
    constructor(bytes: ByteArray) : this(bytes.size.toLong(), { offset, buffer, count ->
        bytes.copyInto(buffer, 0, offset.toInt(), offset.toInt() + count)
    })

    private val buffer = ByteArray(4096)
    private var bufferStart = -buffer.size.toLong()
    private var bufferEnd = 0L

    fun detectMime(): String? = format()?.mime ?: heifMime()

    fun isComplete(declaredMime: String?): Boolean {
        format()?.let { return it.complete(this) }
        val detected = heifMime()
        if (detected == null && declaredMime == "image/heic") return false
        return if (detected != null || declaredMime in ISO_IMAGE_MIMES) isCompleteIsoBoxes() else declaredMime != null
    }

    private fun format(): Format? = formats.firstOrNull { it.matches(this) }

    private fun byte(offset: Long): Int {
        if (offset !in 0L until length) return -1
        if (offset !in bufferStart until bufferEnd) {
            bufferStart = (offset / buffer.size) * buffer.size
            val count = minOf(length - bufferStart, buffer.size.toLong()).toInt()
            readAt(bufferStart, buffer, count)
            bufferEnd = bufferStart + count
        }
        return buffer[(offset - bufferStart).toInt()].toInt() and 0xFF
    }

    private fun number(offset: Long, count: Int, littleEndian: Boolean = false): Long =
        (0 until count).fold(0L) { value, index ->
            val b = byte(offset + if (littleEndian) count - index - 1 else index)
            if (b < 0) return -1L
            (value shl 8) or b.toLong()
        }

    private fun tag(offset: Long, vararg values: String): Boolean = values.any { value ->
        value.indices.all { byte(offset + it) == value[it].code }
    }

    private fun tag(offset: Long, vararg bytes: Int): Boolean =
        bytes.indices.all { byte(offset + it) == bytes[it] }

    fun heifMime(): String? {
        if (length < 16L || !tag(4, "ftyp")) return null
        val end = minOf(number(0, 4), length, 4096L)
        if (end < 16L) return null
        val brands = listOf(8L) + (16L..(end - 4L) step 4L)
        return when {
            brands.any { tag(it, "avif", "avis") } -> "image/avif"
            brands.any { tag(it, "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs") } -> "image/heic"
            brands.any { tag(it, "mif1", "msf1") } -> "image/heif"
            else -> null
        }
    }

    private fun isCompleteJpeg(): Boolean {
        var offset = 2L
        while (offset + 3L < length && byte(offset++) == 0xFF) {
            while (byte(offset) == 0xFF) offset++
            val marker = byte(offset++)
            if (marker < 0) return false
            // Standalone markers without a length (RST0..RST7, TEM).
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (marker == 0xD9) return false // EOI before SOS
            val size = number(offset, 2)
            if (size < 2L || size > length - offset) return false
            offset += size
            if (marker == 0xDA) {
                // Search for EOI after Start of Scan, ignoring EXIF thumbnails.
                val minSearch = maxOf(offset, length - 64L * 1024L)
                return ((length - 2L) downTo minSearch).any { end -> byte(end + 1L) == 0xD9 && byte(end) == 0xFF }
            }
        }
        return false
    }

    private fun isCompletePng(): Boolean {
        var offset = 8L
        var sawIdat = false
        while (offset + 12L <= length) {
            val chunkLen = number(offset, 4)
            if (chunkLen < 0L || chunkLen > length - offset - 12L) return false
            if (tag(offset + 4L, "IDAT")) sawIdat = true
            if (tag(offset + 4L, "IEND")) {
                return sawIdat && chunkLen == 0L && number(offset + 8L, 4) == 0xAE426082L
            }
            offset += chunkLen + 12L
        }
        return false
    }

    private fun isCompleteGif(): Boolean {
        if (length < 14L) return false
        val gctFlags = byte(10)
        if (gctFlags < 0) return false
        var offset = 13L + colorTableBytes(gctFlags)
        var sawImage = false
        while (offset < length) {
            when (byte(offset++)) {
                0x21 -> {
                    if (offset >= length) return false
                    offset = skipGifSubBlocks(offset + 1L)
                }
                0x2C -> {
                    offset = skipGifImage(offset)
                    sawImage = true
                }
                0x3B -> return sawImage
                else -> return false
            }
            if (offset < 0L) return false
        }
        return false
    }

    private fun colorTableBytes(flags: Int): Int = if (flags and 0x80 == 0) 0 else 3 shl ((flags and 7) + 1)

    private fun skipGifSubBlocks(start: Long): Long {
        var pos = start
        while (pos < length) {
            val count = byte(pos++)
            if (count < 0) return -1L
            if (count == 0) return pos
            if (count > length - pos) return -1L
            pos += count
        }
        return -1L
    }

    private fun skipGifImage(offset: Long): Long {
        if (offset + 9L >= length) return -1L
        val flags = byte(offset + 8L)
        val start = offset + 9L + colorTableBytes(flags)
        if (flags < 0 || start + 1L >= length || byte(start) !in 2..12 || byte(start + 1L) <= 0) return -1L
        return skipGifSubBlocks(start + 1L)
    }

    private fun isCompleteWebp(): Boolean {
        val riffSize = number(4, 4, littleEndian = true)
        if (riffSize < 12L) return false
        val end = riffSize + 8L
        if (end !in 20L..length) return false
        var offset = 12L
        while (offset + 8L <= end) {
            val chunkSize = number(offset + 4L, 4, littleEndian = true)
            if (chunkSize < 0L) return false
            offset += 8L + chunkSize + (chunkSize and 1L)
        }
        return offset == end
    }

    private fun isCompleteBmp(): Boolean {
        val fileSize = number(2, 4, littleEndian = true)
        val pixelOffset = number(10, 4, littleEndian = true)
        return pixelOffset in 14L until length && (fileSize == 0L || fileSize in (pixelOffset + 1L)..length)
    }

    private fun isCompleteIsoBoxes(): Boolean {
        var offset = 0L
        var hasMedia = false
        while (offset + 8L <= length) {
            val size = number(offset, 4)
            if (size < 0L) return false
            val headerSize = if (size == 1L) 16L else 8L
            val totalSize = when (size) {
                0L -> length - offset
                1L -> if (offset + 16L <= length) number(offset + 8L, 8) else return false
                else -> size
            }
            if (totalSize < headerSize || totalSize > length - offset) return false
            if (tag(offset + 4L, "mdat", "meta") && totalSize > headerSize) hasMedia = true
            offset += totalSize
        }
        return offset == length && hasMedia
    }

    private class Format(
        val mime: String,
        val matches: ImageContainerStructure.() -> Boolean,
        val complete: ImageContainerStructure.() -> Boolean,
    )

    private companion object {
        val ISO_IMAGE_MIMES = setOf("image/heif", "image/heic", "image/avif")
        val formats = listOf(
            Format("image/jpeg", { tag(0, 0xFF, 0xD8) }, ImageContainerStructure::isCompleteJpeg),
            Format("image/png", { tag(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) }, ImageContainerStructure::isCompletePng),
            Format("image/gif", { tag(0, "GIF87a", "GIF89a") }, ImageContainerStructure::isCompleteGif),
            Format("image/webp", { tag(0, "RIFF") && tag(8, "WEBP") }, ImageContainerStructure::isCompleteWebp),
            Format("image/bmp", { tag(0, "BM") }, ImageContainerStructure::isCompleteBmp),
        )
    }
}
