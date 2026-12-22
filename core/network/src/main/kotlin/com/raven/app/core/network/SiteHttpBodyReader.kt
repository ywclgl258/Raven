package com.raven.app.core.network

import com.raven.app.core.common.ResponseStreams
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
    if (body is NativePublicBody) {
        if (isCancelled()) throw CancellationException("Request cancelled after HTTPS read")
        return body.readBounded(maxBytes, isCancelled)
    }
    val length = body.contentLength()
    return body.byteStream().use { stream ->
        ResponseStreams.readHttpBody(stream, length, maxBytes) {
            if (isCancelled()) throw CancellationException("Request cancelled during body read")
        }
    }
}
