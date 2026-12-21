package com.raven.app.core.media.cast

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** HTTP transport for validated renderer URLs, with no redirects and bounded response parsing. */
internal class LanCastControlTransport(
    private val io: CoroutineDispatcher,
    private val lanUrlValidator: (String) -> Boolean,
) {
    suspend fun request(
        method: String,
        rawUrl: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): RawHttpResponse = withContext(io) {
        if (!lanUrlValidator(rawUrl)) throw IOException("局域网地址未通过校验")
        val uri = parseLanCastUri(rawUrl)
            ?: throw IOException("无效的局域网地址")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http") throw IOException("仅支持局域网 HTTP 投屏")
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) throw IOException("局域网地址缺少主机")
        val port = if (uri.port >= 0) uri.port else 80
        val target = buildString {
            append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
            uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { append('?').append(it) }
        }
        if (target.any { it == '\r' || it == '\n' }) throw IOException("非法请求路径")
        val hostHeader = if (port == 80) host else "$host:$port"

        if (LanCastDiscovery.isRfc1918Ipv4(host)) {
            NativeLanHttp.request(method, target, hostHeader, headers, body, currentCoroutineContext())
                ?.let { return@withContext it }
        }

        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
            val output = BufferedOutputStream(socket.getOutputStream())
            NativeLanHttp.exchange(
                socket.getInputStream(), output, method, target, hostHeader, headers, body, currentCoroutineContext(),
            )?.let { return@withContext it }
            val head = buildString {
                append(method).append(' ').append(target).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("Connection: close\r\n")
                append("Accept: */*\r\n")
                append("User-Agent: RavenLanCast/1.0\r\n")
                headers.forEach { (name, value) ->
                    append(name).append(": ").append(value).append("\r\n")
                }
                if (body != null) append("Content-Length: ").append(body.size).append("\r\n")
                append("\r\n")
            }
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            body?.let { output.write(it) }
            output.flush()

            val input = BufferedInputStream(socket.getInputStream())
            readHttpResponse(input, MAX_DESCRIPTION_XML_BYTES)
        }
    }

    private suspend fun readHttpResponse(input: InputStream, maxBodyBytes: Int): RawHttpResponse {
        val ctx = currentCoroutineContext()
        val statusLine = readHttpLine(input) ?: throw IOException("空的 HTTP 响应")
        val statusParts = statusLine.split(' ', limit = 3)
        if (statusParts.size < 2 || !statusParts[0].startsWith("HTTP/")) {
            throw IOException("非法 HTTP 状态行")
        }
        val statusCode = statusParts[1].toIntOrNull() ?: throw IOException("非法 HTTP 状态码")

        val headers = LinkedHashMap<String, String>()
        var headerBytes = 0
        while (true) {
            ctx.ensureActive()
            val line = readHttpLine(input) ?: throw IOException("HTTP 响应头不完整")
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HTTP_HEADER_BYTES) throw IOException("HTTP 响应头过大")
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                headers[name] = line.substring(colon + 1).trim()
            }
        }

        if (statusCode in 300..399) {
            // Redirects are never followed and their body is irrelevant to the caller.
            return RawHttpResponse(statusCode, ByteArray(0))
        }
        return RawHttpResponse(statusCode, readHttpBody(input, headers, maxBodyBytes, ctx))
    }

    private fun readHttpBody(
        input: InputStream,
        headers: Map<String, String>,
        maxBodyBytes: Int,
        ctx: CoroutineContext,
    ): ByteArray {
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            return readChunkedBody(input, maxBodyBytes, ctx)
        }
        val contentLength = headers["content-length"]?.toLongOrNull()
        if (contentLength != null) {
            if (contentLength < 0L || contentLength > maxBodyBytes.toLong()) {
                throw IOException("HTTP 响应体过大")
            }
            return readFixedBody(input, contentLength, ctx)
        }
        return readUntilEof(input, maxBodyBytes, ctx)
    }

    private fun readFixedBody(
        input: InputStream,
        length: Long,
        ctx: CoroutineContext,
    ): ByteArray {
        if (length == 0L) return ByteArray(0)
        val out = ByteArrayOutputStream(length.toInt())
        copyFixedBytes(input, out, ByteArray(READ_BUFFER_BYTES), length, ctx, "HTTP 响应体不完整")
        return out.toByteArray()
    }

    private fun copyFixedBytes(
        input: InputStream,
        out: ByteArrayOutputStream,
        buffer: ByteArray,
        length: Long,
        ctx: CoroutineContext,
        truncatedMessage: String,
    ) {
        var remaining = length
        while (remaining > 0L) {
            ctx.ensureActive()
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) throw IOException(truncatedMessage)
            out.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun readUntilEof(
        input: InputStream,
        maxBodyBytes: Int,
        ctx: CoroutineContext,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        while (true) {
            ctx.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (out.size().toLong() + read > maxBodyBytes.toLong()) {
                throw IOException("HTTP 响应体过大")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun readChunkedBody(
        input: InputStream,
        maxBodyBytes: Int,
        ctx: CoroutineContext,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        while (true) {
            ctx.ensureActive()
            val sizeLine = readHttpLine(input) ?: throw IOException("分块响应不完整")
            val sizeToken = sizeLine.substringBefore(';').trim()
            if (sizeToken.isEmpty() || !sizeToken.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                throw IOException("非法分块长度")
            }
            val chunkSize = sizeToken.toLongOrNull(16)?.takeIf { it >= 0L }
                ?: throw IOException("非法分块长度")
            if (chunkSize == 0L) {
                while (true) {
                    ctx.ensureActive()
                    val trailer = readHttpLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (chunkSize > maxBodyBytes.toLong() ||
                out.size().toLong() + chunkSize > maxBodyBytes.toLong()
            ) {
                throw IOException("HTTP 响应体过大")
            }
            copyFixedBytes(input, out, buffer, chunkSize, ctx, "分块响应体不完整")
            val terminator = readHttpLine(input) ?: throw IOException("分块响应缺少终止符")
            if (terminator.isNotEmpty()) throw IOException("非法分块终止符")
        }
        return out.toByteArray()
    }

    private fun readHttpLine(input: InputStream, maxBytes: Int = MAX_HTTP_LINE_BYTES): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) {
                if (out.size() == 0) return null
                throw IOException("HTTP 响应行未结束")
            }
            if (value == '\n'.code) break
            if (out.size() >= maxBytes) throw IOException("HTTP 响应行过长")
            if (value != '\r'.code) out.write(value)
        }
        return String(out.toByteArray(), Charsets.ISO_8859_1)
    }

    data class RawHttpResponse(
        val statusCode: Int,
        val body: ByteArray,
    )

    companion object {
        internal const val MAX_DESCRIPTION_XML_BYTES: Int = 512 * 1024

        private const val CONNECT_TIMEOUT_MS: Int = 5_000
        private const val READ_TIMEOUT_MS: Int = 8_000
        private const val READ_BUFFER_BYTES: Int = 8 * 1024
        private const val MAX_HTTP_LINE_BYTES: Int = 8 * 1024
        private const val MAX_HTTP_HEADER_BYTES: Int = 64 * 1024
    }
}
