package com.raven.app.core.media.cast

import com.raven.app.core.common.log.RavenLog
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Serves one selected media source over HTTP to a renderer on the same private IPv4 subnet. */
internal class LanCastHttpProxy(
    private val io: CoroutineDispatcher,
    private val bindForRenderer: (Inet4Address) -> LanCastBinding? = ::findLanCastBinding,
    private val peerAllowed: (LanCastBinding, InetAddress) -> Boolean = LanCastBinding::allows,
) {
    private val random = SecureRandom()

    @OptIn(ExperimentalStdlibApi::class)
    fun start(opener: LanCastSourceOpener, mimeHint: String?, renderer: Inet4Address): Session {
        val root = Resource(opener.rootUri, opener.isHls)
        val binding = bindForRenderer(renderer) ?: throw IOException("未找到与投屏设备同网段的局域网地址")
        val server = ServerSocket()
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(binding.address, 0), MAX_CLIENTS)
            val token = ByteArray(16).also(random::nextBytes).toHexString()
            return Session(opener, mimeHint, root, binding, server, token).also { it.start() }
        } catch (failure: Throwable) {
            runCatching { server.close() }
            throw failure
        }
    }

    internal data class Resource(val uri: String, val manifest: Boolean)

    internal inner class Session internal constructor(
        private val opener: LanCastSourceOpener,
        mimeHint: String?,
        private val root: Resource,
        private val binding: LanCastBinding,
        private val server: ServerSocket,
        token: String,
    ) : Closeable {
        private val scope = CoroutineScope(SupervisorJob() + io)
        private val clients = mutableSetOf<Socket>()
        private val children = mutableMapOf<String, Resource>()
        private val childPaths = mutableMapOf<Resource, String>()
        private val tokenBytes = token.toByteArray(Charsets.US_ASCII)
        private val baseUrl = "http://${binding.address.hostAddress}:${server.localPort}/stream/$token"
        private val rootPath = "media${extensionFor(root).ifEmpty { ".mp4" }}"
        val url = "$baseUrl/$rootPath"
        val mimeType = if (root.manifest) LanCastHlsPlaylist.MIME_HLS else
            mimeHint?.takeIf(MIME_PATTERN::matches)
                ?: LanCastHlsPlaylist.mimeTypeFor(root.uri).takeUnless { it == OCTET_STREAM }
                ?: "video/mp4"
        val seekable = !root.manifest

        @Volatile
        private var closed = false

        internal fun start() {
            scope.launch {
                try {
                    while (!closed) accept(server.accept())
                } catch (error: IOException) {
                    if (!closed) RavenLog.w("LanCast", "Relay listener failed (${error.javaClass.simpleName})")
                } finally {
                    close()
                }
            }
        }

        private fun accept(socket: Socket) {
            synchronized(clients) {
                if (closed || clients.size >= MAX_CLIENTS) {
                    runCatching { socket.close() }
                    return
                }
                clients.add(socket)
            }
            scope.launch {
                try {
                    socket.use(::handle)
                } catch (error: IOException) {
                    if (!closed) RavenLog.d("LanCast", "Relay request ended early (${error.javaClass.simpleName})")
                } finally {
                    synchronized(clients) { clients.remove(socket) }
                }
            }
        }

        override fun close() {
            synchronized(clients) {
                if (closed) return
                closed = true
                runCatching { server.close() }
                clients.forEach { runCatching { it.close() } }
                clients.clear()
            }
            synchronized(children) {
                tokenBytes.fill(0)
                children.clear()
                childPaths.clear()
            }
            runCatching { opener.close() }
            scope.cancel()
        }

        private fun handle(socket: Socket) {
            socket.soTimeout = REQUEST_TIMEOUT_MS
            val output = BufferedOutputStream(socket.getOutputStream())
            try {
                if (!peerAllowed(binding, socket.inetAddress)) {
                    writeHeaders(output, "403 Forbidden")
                    return
                }
                val request = readRequest(BufferedInputStream(socket.getInputStream())) ?: return
                val resource = route(request.target)
                if (resource == null) {
                    writeHeaders(output, "404 Not Found")
                } else if (request.method != "GET" && request.method != "HEAD") {
                    writeHeaders(output, "405 Method Not Allowed", extra = "Allow: GET, HEAD\r\n")
                } else {
                    serve(output, resource, request)
                }
            } finally {
                output.flush()
            }
        }

        private fun route(target: String): Resource? {
            val parts = target.split('/', limit = 5)
            if (parts.size != 4 || parts[0].isNotEmpty() || parts[1] != "stream") return null
            val candidate = parts[2]
            if (candidate.length != tokenBytes.size || candidate.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
            synchronized(children) {
                if (closed || !MessageDigest.isEqual(tokenBytes, candidate.toByteArray(Charsets.US_ASCII))) return null
                return if (parts[3] == rootPath) root else children[parts[3]]
            }
        }

        private fun childUrl(uri: String, manifest: Boolean): String = synchronized(children) {
            if (closed) throw IOException("投屏已断开")
            val resource = Resource(uri, manifest || LanCastHlsPlaylist.isHlsUrl(uri))
            val path = childPaths.getOrPut(resource) {
                if (children.size >= MAX_HLS_CHILDREN) throw IOException("HLS 资源超出投屏会话限制")
                "part-${children.size}${extensionFor(resource)}".also { children[it] = resource }
            }
            "$baseUrl/$path"
        }

        private fun serve(output: OutputStream, resource: Resource, request: Request) {
            val head = request.method == "HEAD"
            if (resource.manifest || request.range == null) {
                serveFull(output, resource, head)
                return
            }
            var total = opener.knownLength(resource.uri)
            if (total < 0 && request.range.startsWith("bytes=-", ignoreCase = true)) {
                total = open(output, resource, 0, UNKNOWN)?.use { it.totalLength } ?: return
            }
            when (val range = parseLanCastRange(request.range, total)) {
                LanCastRange.Full -> serveFull(output, resource, head)
                LanCastRange.Unsatisfiable -> unsatisfiable(output, total)
                is LanCastRange.Partial -> serveRange(output, resource, head, range, total)
            }
        }

        private fun serveFull(output: OutputStream, resource: Resource, head: Boolean) {
            open(output, resource, 0, UNKNOWN)?.use { body ->
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var size = 0
                while (size < SNIFF_BYTES) {
                    val count = body.read(buffer, size, SNIFF_BYTES - size)
                    if (count <= 0) break
                    size += count
                }
                if (LanCastHlsPlaylist.isManifestPrefix(buffer, size)) {
                    val encoded = try {
                        val manifest = readPlaylist(body, buffer, size)
                        LanCastHlsPlaylist.rewrite(manifest, body.resolvedUri ?: resource.uri, ::childUrl)
                            .toByteArray(Charsets.UTF_8)
                    } catch (_: IOException) {
                        writeHeaders(output, "502 Bad Gateway")
                        return
                    }
                    writeHeaders(output, "200 OK", encoded.size.toLong(), LanCastHlsPlaylist.MIME_HLS)
                    if (!head) output.write(encoded)
                } else if (resource.manifest) {
                    writeHeaders(output, "502 Bad Gateway")
                } else {
                    writeHeaders(output, "200 OK", body.availableLength, contentType(resource, body), seekable = true)
                    if (!head) {
                        output.write(buffer, 0, size)
                        copy(body, output, buffer, body.availableLength.takeIf { it >= 0 }?.minus(size) ?: UNKNOWN)
                    }
                }
            }
        }

        private fun serveRange(
            output: OutputStream,
            resource: Resource,
            head: Boolean,
            range: LanCastRange.Partial,
            knownTotal: Long,
        ) {
            val requested = range.endInclusive?.let { it - range.start + 1 } ?: UNKNOWN
            var serveWhole = false
            open(output, resource, range.start, requested)?.use { body ->
                val total = body.totalLength.takeIf { it >= 0 } ?: knownTotal
                val length = body.availableLength
                if (length == 0L || (total >= 0 && range.start >= total)) {
                    unsatisfiable(output, total)
                } else if (length < 0 || range.start > Long.MAX_VALUE - length ||
                    isPlaylistMime(body.contentType)
                ) {
                    serveWhole = true
                } else {
                    val end = range.start + length - 1
                    val contentRange = "Content-Range: bytes ${range.start}-$end/${total.takeIf { it >= 0 } ?: "*"}\r\n"
                    writeHeaders(output, "206 Partial Content", length, contentType(resource, body), true, contentRange)
                    if (!head) copy(body, output, ByteArray(STREAM_BUFFER_BYTES), length)
                }
            }
            if (serveWhole) serveFull(output, resource, head)
        }

        private fun open(output: OutputStream, resource: Resource, position: Long, length: Long): LanCastByteSource? =
            try {
                opener.open(resource.uri, position, length)
            } catch (error: LanCastRangeException) {
                unsatisfiable(output, error.totalLength)
                null
            } catch (_: IOException) {
                writeHeaders(output, "502 Bad Gateway")
                null
            }

        private fun contentType(resource: Resource, body: LanCastByteSource): String =
            body.contentType?.substringBefore(';')?.trim()?.takeIf { it != OCTET_STREAM && MIME_PATTERN.matches(it) }
                ?: if (resource == root) mimeType else LanCastHlsPlaylist.mimeTypeFor(resource.uri)

        private fun readPlaylist(body: LanCastByteSource, buffer: ByteArray, prefixSize: Int): String {
            val out = ByteArrayOutputStream()
            out.write(buffer, 0, prefixSize)
            while (!closed) {
                val count = body.read(buffer, 0, buffer.size)
                if (count <= 0) return out.toString(Charsets.UTF_8.name())
                if (count > MAX_PLAYLIST_BYTES - out.size()) throw IOException("HLS 清单过大")
                out.write(buffer, 0, count)
            }
            throw IOException("投屏已断开")
        }

        private fun copy(body: LanCastByteSource, output: OutputStream, buffer: ByteArray, size: Long) {
            var remaining = size
            while (!closed && remaining != 0L) {
                val limit = if (remaining < 0L) buffer.size else minOf(remaining, buffer.size.toLong()).toInt()
                val count = body.read(buffer, 0, limit)
                if (count <= 0) break
                output.write(buffer, 0, count)
                if (remaining > 0L) remaining -= count
            }
        }
    }

    private data class Request(val method: String, val target: String, val range: String?)

    private companion object {
        const val MAX_CLIENTS = 8
        const val REQUEST_TIMEOUT_MS = 5_000
        const val MAX_REQUEST_BYTES = 16 * 1024
        const val MAX_PLAYLIST_BYTES = 4 * 1024 * 1024
        const val MAX_HLS_CHILDREN = 20_000
        const val STREAM_BUFFER_BYTES = 32 * 1024
        const val SNIFF_BYTES = 10
        const val OCTET_STREAM = "application/octet-stream"
        const val UNKNOWN = LanCastByteSource.UNKNOWN_LENGTH
        val MIME_PATTERN = Regex("[a-zA-Z0-9!#$&^_.+-]+/[a-zA-Z0-9!#$&^_.+-]+")

        fun readRequest(input: InputStream): Request? {
            val deadline = System.nanoTime() + REQUEST_TIMEOUT_MS * 1_000_000L
            var remaining = MAX_REQUEST_BYTES
            fun line(): String {
                val out = ByteArrayOutputStream()
                while (remaining-- > 0 && System.nanoTime() < deadline) {
                    val byte = input.read()
                    if (byte == '\n'.code) return out.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r")
                    if (byte < 0) break
                    out.write(byte)
                }
                throw IOException("投屏请求头无效")
            }
            val parts = line().split(' ', limit = 4)
            if (parts.size != 3 || parts[2] !in listOf("HTTP/1.0", "HTTP/1.1")) return null
            var range: String? = null
            while (true) {
                val header = line()
                if (header.isEmpty()) return Request(parts[0], parts[1], range)
                if (header.substringBefore(':').equals("Range", ignoreCase = true)) {
                    val value = header.substringAfter(':', "").trim()
                    range = if (range == null) value else "$range,$value"
                }
            }
        }

        fun isPlaylistMime(contentType: String?): Boolean {
            val mime = contentType?.substringBefore(';')?.trim() ?: return false
            return mime.equals(LanCastHlsPlaylist.MIME_HLS, true) || mime.equals("application/x-mpegURL", true)
        }

        fun extensionFor(resource: Resource): String = when {
            resource.manifest -> ".m3u8"
            else -> LanCastHlsPlaylist.extensionFor(resource.uri)?.let { ".$it" }.orEmpty()
        }

        fun unsatisfiable(output: OutputStream, total: Long) = writeHeaders(
            output, "416 Range Not Satisfiable",
            extra = if (total >= 0) "Content-Range: bytes */$total\r\n" else "",
        )

        fun writeHeaders(
            output: OutputStream,
            status: String,
            length: Long = 0,
            mime: String? = null,
            seekable: Boolean = false,
            extra: String = "",
        ) {
            val response = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Connection: close\r\nCache-Control: no-store\r\n")
                if (length >= 0) append("Content-Length: ").append(length).append("\r\n")
                if (mime != null) {
                    append("Content-Type: ").append(mime.takeIf(MIME_PATTERN::matches) ?: OCTET_STREAM).append("\r\n")
                    append("transferMode.dlna.org: Streaming\r\n")
                    append("contentFeatures.dlna.org: ").append(lanCastDlnaFeatures(seekable)).append("\r\n")
                }
                if (seekable) append("Accept-Ranges: bytes\r\n")
                append(extra).append("\r\n")
            }
            output.write(response.toByteArray(Charsets.US_ASCII))
        }
    }
}

internal fun lanCastDlnaFeatures(seekable: Boolean): String =
    "DLNA.ORG_OP=${if (seekable) "01" else "00"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

internal class LanCastBinding(val address: Inet4Address, private val prefix: Int) {
    fun allows(peer: InetAddress): Boolean =
        peer is Inet4Address && peer.isSiteLocalAddress && sameSubnet(address, peer, prefix)
}

private fun findLanCastBinding(renderer: Inet4Address): LanCastBinding? {
    if (!renderer.isSiteLocalAddress) return null
    var best: LanCastBinding? = null
    var bestPrefix = 0
    for (network in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
        if (!network.isUp || network.isLoopback || network.isPointToPoint) continue
        for (entry in network.interfaceAddresses) {
            val address = entry.address as? Inet4Address ?: continue
            val prefix = entry.networkPrefixLength.toInt()
            if (prefix in (bestPrefix + 1)..32 && address.isSiteLocalAddress && sameSubnet(address, renderer, prefix)) {
                best = LanCastBinding(address, prefix)
                bestPrefix = prefix
            }
        }
    }
    return best
}

private fun sameSubnet(first: Inet4Address, second: Inet4Address, prefix: Int): Boolean {
    if (prefix !in 1..32) return false
    val left = first.address
    val right = second.address
    val whole = prefix / 8
    for (index in 0 until whole) if (left[index] != right[index]) return false
    val bits = prefix % 8
    if (bits == 0) return true
    val mask = 0xff shl (8 - bits)
    return ((left[whole].toInt() xor right[whole].toInt()) and mask) == 0
}
