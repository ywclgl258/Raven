package com.raven.app.core.network

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import okhttp3.ResponseBody

/** Reads a response body with a hard byte cap (no cancellation polling). */
internal fun readBoundedBytes(
    body: ResponseBody,
    maxBytes: Long,
): ByteArray = readBodyBounded(body, maxBytes) { false }

/** Reads a response body with a hard byte cap and cooperative coroutine cancellation. */
internal fun readBoundedBytes(
    body: ResponseBody,
    maxBytes: Long,
    continuation: CancellableContinuation<*>,
): ByteArray = readBodyBounded(body, maxBytes) { !continuation.isActive }

private fun readBodyBounded(
    body: ResponseBody,
    maxBytes: Long,
    isCancelled: () -> Boolean,
): ByteArray {
    val contentLength = body.contentLength()
    if (contentLength > maxBytes) {
        throw IOException("响应体过大 ($contentLength bytes)，超过上限 $maxBytes bytes")
    }
    val initialCapacity = if (contentLength in 1..65_536L) contentLength.toInt() else 8_192
    val out = ByteArrayOutputStream(initialCapacity)
    val buf = ByteArray(8_192)
    var total = 0L
    body.byteStream().use { stream ->
        while (true) {
            if (isCancelled()) {
                throw CancellationException("Request cancelled during body read")
            }
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("响应体读取超过上限 ($maxBytes bytes)")
            }
            out.write(buf, 0, n)
        }
    }
    return out.toByteArray()
}
