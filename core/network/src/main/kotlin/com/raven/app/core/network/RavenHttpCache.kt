package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.write
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Disk-backed HTTP cache (default 32 MiB) for the Rust transport layer, replacing OkHttp's `Cache`.
 *
 * Keyed by SHA-256 of the canonical GET URL; stores response status, headers, timestamps, and
 * body bytes in atomic temp-rename pairs. Supports `Cache-Control` (`no-store`, `no-cache`,
 * `only-if-cached`, `max-age`), `ETag` (`If-None-Match`), `Last-Modified` (`If-Modified-Since`),
 * `304 Not Modified` revalidation, and full [evictAll] on account/session transitions.
 */
class RavenHttpCache(
    private val directory: File,
    private val maxSizeBytes: Long = DEFAULT_MAX_SIZE_BYTES,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val rwLock = ReentrantReadWriteLock()
    private val stripeLocks = Array(LOCK_STRIPES) { Any() }

    internal val maxEntryBytes: Long
        get() = minOf(maxSizeBytes / 2L, MAX_CACHE_BODY_BYTES)

    init {
        directory.mkdirs()
    }

    private inline fun <T> withKeyLock(url: String, block: () -> T): T {
        val readLock = rwLock.readLock()
        readLock.lock()
        try {
            synchronized(stripeLocks[url.hashCode() and (LOCK_STRIPES - 1)]) {
                return block()
            }
        } finally {
            readLock.unlock()
        }
    }

    private data class LookupHit(val entry: CachedEntry?)

    internal enum class ReadAction { FRESH, STALE, MISS, NETWORK }

    internal fun readAction(request: Request, entry: CachedEntry?): ReadAction =
        checkNotNull(RustParsers.request(623, {
            int(3)
            flag(request.cacheControl.onlyIfCached)
            flag(entry != null)
            if (entry != null) writeFreshness(System.currentTimeMillis(), request, entry)
        }) { ReadAction.valueOf(text()) }) { "Rust HTTP cache read decision unavailable" }

    internal data class CachedEntry(
        val code: Int,
        val protocol: String,
        val headers: Headers,
        val sentAtMs: Long,
        val receivedAtMs: Long,
        val body: ByteArray,
    ) {
        val etag: String? get() = headers["ETag"]
        val lastModified: String? get() = headers["Last-Modified"]

        fun isFresh(nowMs: Long, request: Request): Boolean =
            checkNotNull(RustParsers.request(623, {
                int(1)
                writeFreshness(nowMs, request, this@CachedEntry)
            }) { flag() })

        fun toResponse(request: Request, codeOverride: Int = code, mergedHeaders: Headers = headers): Response {
            val type = mergedHeaders["Content-Type"]?.toMediaTypeOrNull()
            val cacheStub = Response.Builder()
                .request(request)
                .protocol(if (protocol == "h2") Protocol.HTTP_2 else Protocol.HTTP_1_1)
                .code(codeOverride)
                .message("")
                .headers(mergedHeaders)
                .build()
            return Response.Builder()
                .request(request)
                .protocol(if (protocol == "h2") Protocol.HTTP_2 else Protocol.HTTP_1_1)
                .code(codeOverride)
                .message("")
                .headers(mergedHeaders)
                .cacheResponse(cacheStub)
                .body(body.toResponseBody(type))
                .build()
        }
    }

    internal fun get(request: Request): CachedEntry? {
        if (request.method != "GET") return null
        val url = request.url.toString()
        return withKeyLock(url) {
            checkNotNull(RustParsers.largeRequest(620, {
                text(directory.path)
                text(url)
            }) {
                if (int() == 0) {
                    LookupHit(null)
                } else {
                    val code = int()
                    val protocol = text()
                    val sentAtMs = long()
                    val receivedAtMs = long()
                    val headers = readHeaders()
                    val body = bytes()
                    LookupHit(CachedEntry(code, protocol, headers, sentAtMs, receivedAtMs, body))
                }
            }).entry
        }
    }

    internal fun isCacheable(request: Request, code: Int, headers: Headers): Boolean =
        checkNotNull(RustParsers.request(623, {
            int(0)
            text(request.method)
            flag(request.cacheControl.noStore)
            int(code)
            writeHeaders(headers)
        }) { flag() })

    internal fun put(request: Request, code: Int, protocol: Protocol, headers: Headers, sentAtMs: Long, receivedAtMs: Long, body: ByteArray) {
        if (body.size.toLong() > maxEntryBytes) return
        val url = request.url.toString()
        withKeyLock(url) {
            checkNotNull(RustParsers.largeRequest(621, {
                text(directory.path)
                long(maxSizeBytes)
                text(request.method)
                flag(request.cacheControl.noStore)
                text(url)
                int(code)
                text(if (protocol == Protocol.HTTP_2) "h2" else "h1")
                long(sentAtMs)
                long(receivedAtMs)
                writeHeaders(headers)
                bytes(body)
            }) { int() })
        }
    }

    internal fun mergeRevalidated(entry: CachedEntry, networkHeaders: Headers): Headers =
        checkNotNull(RustParsers.request(623, {
            int(2)
            writeHeaders(entry.headers)
            writeHeaders(networkHeaders)
        }) { readHeaders() })

    fun evictAll() {
        rwLock.write {
            checkNotNull(RustParsers.request(622, {
                text(directory.path)
            }) { int() })
        }
    }

    companion object {
        const val DEFAULT_MAX_SIZE_BYTES: Long = 32L * 1024L * 1024L
        internal const val MAX_CACHE_BODY_BYTES: Long = 15L * 1024L * 1024L
        private const val LOCK_STRIPES: Int = 16
    }
}

private fun RustParsers.Packet.writeFreshness(nowMs: Long, request: Request, entry: RavenHttpCache.CachedEntry) {
    long(nowMs)
    long(entry.receivedAtMs)
    flag(request.cacheControl.noCache)
    int(request.cacheControl.maxAgeSeconds)
    writeHeaders(entry.headers)
}

private fun RustParsers.Packet.writeHeaders(headers: Headers) {
    int(headers.size)
    for (i in 0 until headers.size) {
        text(headers.name(i))
        text(headers.value(i))
    }
}

private fun RustParsers.Frame.readHeaders(): Headers {
    val count = count(8)
    val builder = Headers.Builder()
    repeat(count) {
        builder.addUnsafeNonAscii(text(), text())
    }
    return builder.build()
}
