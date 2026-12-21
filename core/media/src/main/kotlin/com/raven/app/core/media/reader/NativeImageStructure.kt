package com.raven.app.core.media.reader

import androidx.annotation.Keep
import com.raven.app.core.common.RustParsers
import java.io.File

/** Native inspection reads only the container windows it needs. A corrupt image
 * is a successful inspection with complete=false and does not trigger a retry. */
@Keep
internal object NativeImageStructure {
    private val types = arrayOf(
        null, "image/jpeg", "image/png", "image/gif", "image/webp", "image/bmp",
        "image/avif", "image/heic", "image/heif",
    )

    private external fun bytesV1(bytes: ByteArray, mode: Int): Int
    private external fun fileV1(path: String, expected: Long, mode: Int): Int

    @JvmInline
    value class Result(private val code: Int) {
        val mime: String? get() = types[code ushr 1]
        val complete: Boolean get() = code and 1 != 0
    }

    private fun mode(declaredMime: String?): Int = when (declaredMime) {
        null -> 0
        "image/heic" -> 1
        "image/avif", "image/heif" -> 2
        else -> 3
    }

    private fun decode(code: Int): Result? = if (code in 0 until types.size * 2) Result(code) else null

    fun detect(bytes: ByteArray, heifOnly: Boolean): Result? {
        if (!RustParsers.available || bytes.isEmpty()) return null
        return decode(bytesV1(bytes, if (heifOnly) -2 else -1))
    }

    fun inspect(bytes: ByteArray, declaredMime: String?): Result? {
        if (!RustParsers.available || bytes.isEmpty()) return null
        return decode(bytesV1(bytes, mode(declaredMime)))
    }

    fun inspect(file: File, expected: Long, declaredMime: String?): Result? {
        if (!RustParsers.available || expected <= 0L) return null
        val path = file.absolutePath
        if (path.length > 4096 || '\u0000' in path) return null
        return decode(fileV1(path, expected, mode(declaredMime)))
    }
}
