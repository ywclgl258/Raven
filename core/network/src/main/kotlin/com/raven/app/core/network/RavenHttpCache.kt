package com.raven.app.core.network

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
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
    private val lock = Any()

    init {
        directory.mkdirs()
    }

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

        fun isFresh(nowMs: Long, request: Request): Boolean {
            if (request.cacheControl.noCache || request.cacheControl.maxAgeSeconds == 0) return false
            val maxAge = responseMaxAgeSeconds(headers) ?: return false
            val ageMs = (nowMs - receivedAtMs).coerceAtLeast(0L)
            val maxReqAgeMs = request.cacheControl.maxAgeSeconds.takeIf { it >= 0 }?.let { it * 1_000L }
            val limitMs = minOf(maxAge * 1_000L, maxReqAgeMs ?: Long.MAX_VALUE)
            return ageMs < limitMs
        }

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
        val key = keyOf(request.url.toString())
        val metaFile = File(directory, "$key.meta")
        val bodyFile = File(directory, "$key.body")
        return synchronized(lock) {
            if (!metaFile.isFile || !bodyFile.isFile) return@synchronized null
            try {
                DataInputStream(ByteArrayInputStream(metaFile.readBytes())).use { input ->
                    val code = input.readInt()
                    val protocol = input.readUTF()
                    val sentAt = input.readLong()
                    val receivedAt = input.readLong()
                    val headerCount = input.readInt()
                    val builder = Headers.Builder()
                    repeat(headerCount) {
                        val name = input.readUTF()
                        val value = input.readUTF()
                        builder.addUnsafeNonAscii(name, value)
                    }
                    val body = bodyFile.readBytes()
                    CachedEntry(code, protocol, builder.build(), sentAt, receivedAt, body)
                }
            } catch (_: IOException) {
                metaFile.delete()
                bodyFile.delete()
                null
            }
        }
    }

    internal fun isCacheable(request: Request, code: Int, headers: Headers): Boolean {
        if (request.method != "GET" || code != 200) return false
        if (request.cacheControl.noStore) return false
        val cc = headers["Cache-Control"]?.lowercase(Locale.ROOT).orEmpty()
        if (cc.contains("no-store") || cc.contains("private")) return false
        val hasValidator = headers["ETag"] != null || headers["Last-Modified"] != null
        val hasFreshness = responseMaxAgeSeconds(headers) != null
        return hasValidator || hasFreshness
    }

    internal fun put(request: Request, code: Int, protocol: Protocol, headers: Headers, sentAtMs: Long, receivedAtMs: Long, body: ByteArray) {
        if (!isCacheable(request, code, headers)) return
        if (body.size.toLong() > maxSizeBytes / 2L) return
        val key = keyOf(request.url.toString())
        val metaFile = File(directory, "$key.meta")
        val bodyFile = File(directory, "$key.body")
        val metaTmp = File(directory, "$key.meta.tmp")
        val bodyTmp = File(directory, "$key.body.tmp")
        val encodedMeta = try {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { data ->
                data.writeInt(code)
                data.writeUTF(if (protocol == Protocol.HTTP_2) "h2" else "h1")
                data.writeLong(sentAtMs)
                data.writeLong(receivedAtMs)
                data.writeInt(headers.size)
                for (i in 0 until headers.size) {
                    data.writeUTF(headers.name(i))
                    data.writeUTF(headers.value(i))
                }
            }
            out.toByteArray()
        } catch (_: IOException) {
            return
        }
        synchronized(lock) {
            try {
                directory.mkdirs()
                bodyTmp.writeBytes(body)
                metaTmp.writeBytes(encodedMeta)
                if (!bodyTmp.renameTo(bodyFile) || !metaTmp.renameTo(metaFile)) {
                    bodyTmp.delete()
                    metaTmp.delete()
                    return
                }
                trimLocked()
            } catch (_: IOException) {
                bodyTmp.delete()
                metaTmp.delete()
            }
        }
    }

    internal fun mergeRevalidated(entry: CachedEntry, networkHeaders: Headers): Headers {
        val builder = Headers.Builder()
        val replaced = hashSetOf<String>()
        for (i in 0 until networkHeaders.size) {
            val name = networkHeaders.name(i)
            val lower = name.lowercase(Locale.ROOT)
            if (lower != "content-length") {
                builder.addUnsafeNonAscii(name, networkHeaders.value(i))
                replaced += lower
            }
        }
        for (i in 0 until entry.headers.size) {
            val name = entry.headers.name(i)
            val lower = name.lowercase(Locale.ROOT)
            if (lower !in replaced) {
                builder.addUnsafeNonAscii(name, entry.headers.value(i))
            }
        }
        return builder.build()
    }

    fun evictAll() {
        synchronized(lock) {
            directory.listFiles().orEmpty().forEach { it.delete() }
        }
    }

    private fun trimLocked() {
        val files = directory.listFiles().orEmpty().filter { it.isFile }
        var total = files.sumOf { it.length() }
        if (total <= maxSizeBytes) return
        val byKey = files.groupBy { it.name.substringBefore('.') }
        val sorted = byKey.entries.sortedBy { entry -> entry.value.maxOf { it.lastModified() } }
        for ((_, group) in sorted) {
            if (total <= maxSizeBytes) break
            group.forEach { file ->
                total -= file.length()
                file.delete()
            }
        }
    }

    private fun keyOf(url: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(url.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val DEFAULT_MAX_SIZE_BYTES: Long = 32L * 1024L * 1024L

        private val MAX_AGE_REGEX = Regex("(?i)\\bmax-age\\s*=\\s*(\\d+)")

        internal fun responseMaxAgeSeconds(headers: Headers): Long? {
            val cc = headers["Cache-Control"] ?: return null
            return MAX_AGE_REGEX.find(cc)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }
    }
}
