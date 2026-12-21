package com.raven.app.core.common

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ProtocolException
import java.util.function.LongConsumer

class ResponseLimitExceeded(message: String) : IOException(message)

/** Caller closes the stream. Never retry a partially consumed response. */
object ResponseStreams {
    @JvmStatic
    private external fun readV2(input: InputStream, length: Long, limit: Int, guard: Runnable, exact: Boolean): ByteArray?

    @JvmStatic
    private external fun transferV1(
        input: InputStream, output: OutputStream?, limit: Long, guard: Runnable, progress: LongConsumer?,
    ): Long

    /** Neither stream is closed. A null sink is used with DigestInputStream for checksum-only passes. */
    fun transfer(
        input: InputStream,
        output: OutputStream?,
        limit: Long,
        guard: Runnable,
        progress: LongConsumer? = null,
    ): Long {
        require(limit >= 0)
        if (RustParsers.available) return transferV1(input, output, limit, guard, progress)
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            guard.run()
            val count = input.read(buffer)
            if (count == -1) return total
            if (count !in 1..buffer.size) throw IOException("无法读取响应体")
            if (count > limit - total) throw ResponseLimitExceeded("响应体读取超过上限 ($limit bytes)")
            guard.run()
            output?.write(buffer, 0, count)
            total += count
            progress?.accept(total)
        }
    }

    fun readBounded(input: InputStream, limit: Int, limitMessage: String, guard: Runnable): ByteArray =
        try {
            read(input, -1L, limit.toLong(), guard)
        } catch (error: ResponseLimitExceeded) {
            throw IOException(limitMessage, error)
        }

    fun read(input: InputStream, length: Long, limit: Long, guard: Runnable): ByteArray =
        read(input, length, limit, guard, exact = false)

    /** Use only the decoded ResponseBody length. A negative value means EOF delimits the body. */
    fun readHttpBody(input: InputStream, length: Long, limit: Long, guard: Runnable): ByteArray =
        read(input, length, limit, guard, exact = length >= 0)

    private fun read(input: InputStream, length: Long, limit: Long, guard: Runnable, exact: Boolean): ByteArray =
        if (RustParsers.available && limit in 0..(48L shl 20)) {
            readV2(input, length, limit.toInt(), guard, exact) ?: throw IOException("无法读取响应体")
        } else {
            kotlinBytes(input, length, limit, guard).also {
                if (exact && it.size.toLong() != length) throw ProtocolException("响应体长度不匹配")
            }
        }

    internal fun kotlinBytes(input: InputStream, length: Long, limit: Long, guard: Runnable): ByteArray {
        if (length > limit) throw ResponseLimitExceeded("响应体过大 ($length bytes)，超过上限 $limit bytes")
        val out = ByteArrayOutputStream(if (length in 1..65_536L) length.toInt() else 8_192)
        val buffer = ByteArray(8_192)
        while (true) {
            guard.run()
            val count = input.read(buffer)
            if (count == -1) return out.toByteArray()
            if (count !in 1..buffer.size) throw IOException("无法读取响应体")
            if (out.size().toLong() + count > limit) throw ResponseLimitExceeded("响应体读取超过上限 ($limit bytes)")
            out.write(buffer, 0, count)
        }
    }
}
