package com.raven.app.core.media.cast

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.cast.LanCastRelayHttp.MIME_PATTERN
import com.raven.app.core.media.cast.LanCastRelayHttp.OCTET_STREAM
import com.raven.app.core.media.cast.LanCastRelayHttp.writeHeaders
import com.raven.app.core.media.playback.tryMediaOperation
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Serves one selected media source over HTTP to the selected renderer's IPv4 address. */
internal class LanCastHttpProxy(
    private val io: CoroutineDispatcher,
    private val bindForRenderer: (Inet4Address) -> Inet4Address? = ::findLanCastBindAddress,
) {
    private val random = SecureRandom()

    @OptIn(ExperimentalStdlibApi::class)
    fun start(opener: LanCastSourceOpener, mimeHint: String?, renderer: Inet4Address): Session {
        val root = Resource(opener.rootUri, opener.isHls)
        val bindAddress = bindForRenderer(renderer) ?: throw IOException("未找到与投屏设备同网段的局域网地址")
        val server = ServerSocket()
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(bindAddress, 0), MAX_CLIENTS)
            val token = ByteArray(16).also(random::nextBytes).toHexString()
            return Session(opener, mimeHint, root, renderer, server, token).also { it.start() }
        } catch (failure: Throwable) {
            tryMediaOperation(LOG_TAG, "Could not close relay listener after startup failure", server::close)
            throw failure
        }
    }

    internal data class Resource(val uri: String, val manifest: Boolean)

    internal inner class Session internal constructor(
        private val opener: LanCastSourceOpener,
        mimeHint: String?,
        private val root: Resource,
        private val renderer: Inet4Address,
        private val server: ServerSocket,
        token: String,
    ) : Closeable {
        private val scope = CoroutineScope(SupervisorJob() + io)
        private val clients = mutableSetOf<Socket>()
        private val children = mutableMapOf<String, Resource>()
        private val childPaths = mutableMapOf<Resource, String>()
        private val tokenBytes = token.toByteArray(Charsets.US_ASCII)
        private val baseUrl = "http://${server.inetAddress.hostAddress}:${server.localPort}/stream/$token"
        private val rootPath = "media${extensionFor(root).ifEmpty { ".mp4" }}"
        val url = "$baseUrl/$rootPath"
        val mimeType = if (root.manifest) LanCastHlsPlaylist.MIME_HLS else
            mimeHint?.takeIf(MIME_PATTERN::matches)
                ?: LanCastHlsPlaylist.mimeTypeFor(root.uri).takeUnless { it == OCTET_STREAM }
                ?: "video/mp4"
        val seekable = !root.manifest

        @Volatile
        private var closed = false
        private val response = LanCastRelayResponse(opener, root, mimeType, ::childUrl) { closed }

        internal fun start() {
            scope.launch {
                try {
                    while (!closed) accept(server.accept())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!closed) RavenLog.w(LOG_TAG, "Relay listener failed", error)
                } finally {
                    close()
                }
            }
        }

        private fun accept(socket: Socket) {
            synchronized(clients) {
                if (closed || clients.size >= MAX_CLIENTS) {
                    tryMediaOperation(LOG_TAG, "Could not close rejected relay client", socket::close)
                    return
                }
                clients.add(socket)
            }
            scope.launch {
                try {
                    socket.use(::handle)
                } catch (error: IOException) {
                    if (!closed) RavenLog.d(LOG_TAG, "Relay request ended early (${error.javaClass.simpleName})")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!closed) RavenLog.w(LOG_TAG, "Relay request failed", error)
                } finally {
                    synchronized(clients) { clients.remove(socket) }
                }
            }
        }

        override fun close() {
            synchronized(clients) {
                if (closed) return
                closed = true
                tryMediaOperation(LOG_TAG, "Could not close relay listener", server::close)
                clients.forEach { tryMediaOperation(LOG_TAG, "Could not close relay client", it::close) }
                clients.clear()
            }
            synchronized(children) {
                tokenBytes.fill(0)
                children.clear()
                childPaths.clear()
            }
            try {
                tryMediaOperation(LOG_TAG, "Could not close relay source", opener::close)
            } finally {
                scope.cancel()
            }
        }

        private fun handle(socket: Socket) {
            socket.soTimeout = LanCastRelayHttp.REQUEST_TIMEOUT_MS
            val output = BufferedOutputStream(socket.getOutputStream())
            try {
                if (socket.inetAddress != renderer) {
                    writeHeaders(output, "403 Forbidden")
                    return
                }
                val request = LanCastRelayHttp.readRequest(BufferedInputStream(socket.getInputStream())) ?: return
                val resource = route(request.target)
                if (resource == null) {
                    writeHeaders(output, "404 Not Found")
                } else if (request.method != "GET" && request.method != "HEAD") {
                    writeHeaders(output, "405 Method Not Allowed", extra = "Allow: GET, HEAD\r\n")
                } else {
                    response.serve(output, resource, request)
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
    }

    private companion object {
        const val LOG_TAG = "LanCast"
        const val MAX_CLIENTS = 8
        const val MAX_HLS_CHILDREN = 20_000

        fun extensionFor(resource: Resource): String = if (resource.manifest) {
            ".m3u8"
        } else {
            LanCastHlsPlaylist.extensionFor(resource.uri)?.let { ".$it" }.orEmpty()
        }
    }
}

private fun findLanCastBindAddress(renderer: Inet4Address): Inet4Address? {
    if (!renderer.isSiteLocalAddress) return null
    var best: Inet4Address? = null
    var bestPrefix = 0
    for (network in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
        if (!network.isUp || network.isLoopback || network.isPointToPoint) continue
        for (entry in network.interfaceAddresses) {
            val address = entry.address as? Inet4Address ?: continue
            val prefix = entry.networkPrefixLength.toInt()
            if (prefix in (bestPrefix + 1)..32 && address.isSiteLocalAddress && sameSubnet(address, renderer, prefix)) {
                best = address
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
