package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/**
 * Loopback TLS fixture for controlled-server transport scenarios. Rust keeps one trusted root
 * set per process (OnceLock), so every scenario chains its server certificate to [authority].
 */
internal object ControlledTls {
    const val HOST: String = "exchange.example"
    private const val PASSWORD: String = "fixture"
    const val NEXT_HOST: String = "next.exchange.example"

    val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    val authority: HeldCertificate = HeldCertificate.Builder()
        .certificateAuthority(0)
        .commonName("Raven Controlled Exchange Authority")
        .build()

    val leaf: HeldCertificate = HeldCertificate.Builder()
        .addSubjectAlternativeName(HOST)
        .addSubjectAlternativeName(NEXT_HOST)
        .commonName(HOST)
        .signedBy(authority)
        .build()

    val server: HandshakeCertificates = HandshakeCertificates.Builder()
        .heldCertificate(leaf, authority.certificate)
        .build()

    val client: HandshakeCertificates = HandshakeCertificates.Builder()
        .addTrustedCertificate(authority.certificate)
        .build()

    fun server(): MockWebServer = MockWebServer().also { it.useHttps(server.sslSocketFactory(), false) }

    /** A second authority that no client trusts, used to prove the certificate check is enforced. */
    val untrustedAuthority: HeldCertificate = HeldCertificate.Builder()
        .certificateAuthority(0)
        .commonName("Raven Untrusted Authority")
        .build()

    val untrustedLeaf: HeldCertificate = HeldCertificate.Builder()
        .addSubjectAlternativeName(HOST)
        .addSubjectAlternativeName(NEXT_HOST)
        .commonName(HOST)
        .signedBy(untrustedAuthority)
        .build()

    private val untrustedServerCertificates: HandshakeCertificates = HandshakeCertificates.Builder()
        .heldCertificate(untrustedLeaf, untrustedAuthority.certificate)
        .build()

    fun untrusted(): MockWebServer = MockWebServer().also {
        it.useHttps(untrustedServerCertificates.sslSocketFactory(), false)
    }

    fun url(port: Int, path: String): String = "https://" + HOST + ":" + port + path

    fun serverSocket(): SSLServerSocket {
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null, null)
        store.setKeyEntry(
            "exchange",
            leaf.keyPair.private,
            PASSWORD.toCharArray(),
            arrayOf(leaf.certificate, authority.certificate),
        )
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        managers.init(store, PASSWORD.toCharArray())
        val context = SSLContext.getInstance("TLS")
        context.init(managers.keyManagers, null, null)
        return context.serverSocketFactory.createServerSocket(0, 5, loopback) as SSLServerSocket
    }
}

/** Records and optionally blocks every request that reaches OkHttp's network layer. */
internal class ExchangeProbe(
    val client: OkHttpClient,
    val ravenClient: RavenHttpClient,
    private val hops: List<String>,
    val blockedOldClient: Boolean,
) {
    val oldClientHops: List<String> get() = hops.toList()
}

internal fun exchangeProbe(
    sessions: InMemorySiteSessionStore,
    followRedirects: Boolean,
    readTimeoutMs: Long = 2_000L,
    callTimeoutMs: Long = 0L,
    hasCache: Boolean = false,
    blockOldClient: Boolean = RustParsers.available,
    proxyProvider: () -> Proxy? = { null },
    dnsLookups: MutableList<String>? = null,
    cookieJar: CookieJar = CookieJar.NO_COOKIES,
    beforeLookup: ((String) -> Unit)? = null,
): ExchangeProbe {
    val dns = Ipv4FirstDns(
        Dns { host ->
            dnsLookups?.add(host)
            beforeLookup?.invoke(host)
            listOf(ControlledTls.loopback)
        },
    )
    val selector = SystemProxySelector {
        val proxy = proxyProvider()
        if (proxy == null) {
            null
        } else {
            object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> = listOf(proxy)

                override fun connectFailed(uri: URI, socketAddress: SocketAddress, exception: IOException) = Unit
            }
        }
    }
    val base = OkHttpClient.Builder()
        .dns(dns)
        .cookieJar(cookieJar)
        .proxySelector(selector)
        .sslSocketFactory(ControlledTls.client.sslSocketFactory(), ControlledTls.client.trustManager)
        .followRedirects(followRedirects)
        .followSslRedirects(followRedirects)
        .retryOnConnectionFailure(false)
        .connectTimeout(1L, TimeUnit.SECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()
    val hops = CopyOnWriteArrayList<String>()
    val client = base.newBuilder()
        .addInterceptor(PublicHttpTransport(base, hasCache) { sessions })
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            hops += request.method + " " + request.url.encodedPath
            if (blockOldClient) {
                throw AssertionError("old OkHttp client reached the network: " + request.url.encodedPath)
            }
            chain.proceed(request)
        }
        .build()
    val ravenClient = RavenHttpClient(
        readTimeoutMillis = readTimeoutMs.toInt(),
        callTimeoutMillis = callTimeoutMs.toInt(),
        followRedirects = followRedirects,
        followSslRedirects = followRedirects,
        retryOnConnectionFailure = false,
        cookieJar = cookieJar,
        dns = dns,
        proxySelector = selector,
        trustManager = ControlledTls.client.trustManager,
    )
    return ExchangeProbe(client, ravenClient, hops, blockOldClient)
}

internal data class ExchangeSnapshot(
    val code: Int,
    val body: String,
    val finalUrl: String,
    val headers: Headers,
    val nativeTagged: Boolean,
)

/** Runs one request through the real exchange planner and the supplied transport stack. */
internal fun runExchange(
    request: SiteHttpRequest,
    sessions: InMemorySiteSessionStore,
    probe: ExchangeProbe,
    url: String = request.url,
    signed: Boolean = false,
): ExchangeSnapshot {
    var snapshot: ExchangeSnapshot? = null
    var failure: Throwable? = null
    NativeSiteExchange(request, url, sessions, signed) { built, _, timeoutMs, _ ->
        val call = probe.client.newCall(built)
        if (timeoutMs > 0L) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        val tagged = built.tag(NativePublicRead::class.java) != null
        val limit = request.maxResponseBytes ?: 16L * 1024L * 1024L
        try {
            call.execute().use { response ->
                val bytes = readBoundedBytes(response.body, limit)
                snapshot = ExchangeSnapshot(
                    code = response.code,
                    body = bytes.decodeToString(),
                    finalUrl = response.request.url.toString(),
                    headers = response.headers,
                    nativeTagged = tagged,
                )
            }
        } catch (error: Throwable) {
            failure = error
        }
    }.enqueue()
    failure?.let { throw it }
    return checkNotNull(snapshot)
}

/** Accepts a TLS connection, consumes the request head, then aborts with a TCP reset. */
internal class AbortiveTlsServer : Closeable {
    private val socket: SSLServerSocket = ControlledTls.serverSocket()
    private val accepted = AtomicInteger()
    val serverErrors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort
    val url: String get() = ControlledTls.url(port, "/reset")

    private val worker = Thread(Runnable { serve() }, "controlled-abortive-tls").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept() as SSLSocket
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
                null
            } ?: continue
            accepted.incrementAndGet()
            try {
                peer.soTimeout = 2_000
                peer.startHandshake()
                val input = peer.inputStream
                val buffer = ByteArray(1024)
                var head = ""
                while (head.length < 8_192 && !head.contains("\r\n\r\n")) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    head += buffer.copyOf(read).decodeToString()
                }
                peer.setSoLinger(true, 0)
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
            } finally {
                try {
                    peer.close()
                } catch (error: IOException) {
                    serverErrors += error.javaClass.simpleName
                }
            }
        }
    }

    fun acceptedCount(): Int = accepted.get()

    override fun close() {
        socket.close()
        worker.join(1_000L)
    }
}

/** TLS server that keeps connections alive and counts how many sockets were accepted. */
internal class CountingTlsServer(private val bodies: Map<String, String> = mapOf("/page" to "payload")) : Closeable {
    private val socket: SSLServerSocket = ControlledTls.serverSocket()
    private val accepted = AtomicInteger()
    private val requests = CopyOnWriteArrayList<String>()
    val errors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-counting-tls").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept() as SSLSocket
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
                null
            } ?: continue
            accepted.incrementAndGet()
            Thread(Runnable { handle(peer) }, "controlled-counting-tls-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(peer: SSLSocket) {
        try {
            peer.soTimeout = 5_000
            val input = peer.getInputStream()
            val output = peer.getOutputStream()
            val buffer = ByteArray(4096)
            var pending = ""
            while (true) {
                var head: String
                if (pending.contains("\r\n\r\n")) {
                    head = pending.substringBefore("\r\n\r\n")
                    pending = pending.substringAfter("\r\n\r\n")
                } else {
                    val builder = StringBuilder(pending)
                    while (!builder.toString().contains("\r\n\r\n")) {
                        val read = input.read(buffer)
                        if (read < 0) return
                        builder.append(String(buffer, 0, read, Charsets.UTF_8))
                    }
                    val all = builder.toString()
                    head = all.substringBefore("\r\n\r\n")
                    pending = all.substringAfter("\r\n\r\n")
                }
                val path = head.substringAfter(" ").substringBefore(" ")
                requests += path
                val payload = (bodies[path] ?: bodies.values.first()).toByteArray()
                output.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: " +
                        payload.size + "\r\n\r\n").toByteArray(),
                )
                output.write(payload)
                output.flush()
            }
        } catch (error: IOException) {
            errors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
            }
        }
    }

    fun acceptedCount(): Int = accepted.get()

    fun requestCount(): Int = requests.size

    override fun close() {
        socket.close()
        worker.join(1_000L)
    }
}

/** TLS server that streams a chunked body and records whether the peer stopped reading. */
internal class StreamingTlsServer(
    private val chunk: ByteArray = ByteArray(256 * 1024),
    private val chunks: Int = 128,
) : Closeable {
    private val socket: SSLServerSocket = ControlledTls.serverSocket()
    private val written = AtomicInteger()
    private val aborted = AtomicBoolean(false)
    private val done = java.util.concurrent.CountDownLatch(1)
    val serverErrors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-streaming-tls").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept() as SSLSocket
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
                null
            } ?: continue
            Thread(Runnable { stream(peer) }, "controlled-streaming-tls-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun stream(peer: SSLSocket) {
        try {
            peer.soTimeout = 5_000
            val input = peer.getInputStream()
            val output = peer.getOutputStream()
            val buffer = ByteArray(4096)
            var head = ""
            while (!head.contains("\r\n\r\n")) {
                val read = input.read(buffer)
                if (read < 0) return
                head += String(buffer, 0, read, Charsets.UTF_8)
            }
            output.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n" +
                    "Transfer-Encoding: chunked\r\n\r\n").toByteArray(),
            )
            output.flush()
            repeat(chunks) {
                output.write(chunk.size.toString(16).toByteArray())
                output.write("\r\n".toByteArray())
                output.write(chunk)
                output.write("\r\n".toByteArray())
                output.flush()
                written.addAndGet(chunk.size)
            }
            output.write("0\r\n\r\n".toByteArray())
            output.flush()
        } catch (error: IOException) {
            aborted.set(true)
            serverErrors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
            }
            done.countDown()
        }
    }

    /** Waits for the transfer to end; a peer that stopped reading leaves the writer blocked. */
    fun awaitCompletion(timeoutMs: Long): Boolean = done.await(timeoutMs, TimeUnit.MILLISECONDS)

    fun writtenBytes(): Int = written.get()

    fun peerAborted(): Boolean = aborted.get()

    override fun close() {
        socket.close()
        worker.join(1_000L)
    }
}

/** TLS server that sends one response body in two parts and waits for the consumer to pull the first. */
internal class PacedTlsServer : Closeable {
    private val socket: SSLServerSocket = ControlledTls.serverSocket()
    private val release = java.util.concurrent.CountDownLatch(1)
    private val finished = java.util.concurrent.CountDownLatch(1)
    private val secondWritten = AtomicBoolean(false)
    private val releasedWhileWaiting = AtomicBoolean(false)
    val serverErrors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-paced-tls").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        val peer = try {
            socket.accept() as SSLSocket
        } catch (error: IOException) {
            if (!socket.isClosed) serverErrors += error.javaClass.simpleName
            null
        } ?: return
        try {
            peer.soTimeout = 5_000
            val input = peer.getInputStream()
            val output = peer.getOutputStream()
            val buffer = ByteArray(4096)
            var head = ""
            while (!head.contains("\r\n\r\n")) {
                val read = input.read(buffer)
                if (read < 0) return
                head += String(buffer, 0, read, Charsets.UTF_8)
            }
            output.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 21\r\n\r\n" +
                    "first-part").toByteArray(),
            )
            output.flush()
            releasedWhileWaiting.set(release.await(2_000L, TimeUnit.MILLISECONDS))
            secondWritten.set(true)
            output.write("second-part".toByteArray())
            output.flush()
        } catch (error: IOException) {
            serverErrors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
            }
            finished.countDown()
        }
    }

    fun release() = release.countDown()

    fun secondWritten(): Boolean = secondWritten.get()

    fun releasedWhileWaiting(): Boolean = releasedWhileWaiting.get()

    fun awaitFinished(timeoutMs: Long): Boolean = finished.await(timeoutMs, TimeUnit.MILLISECONDS)

    override fun close() {
        socket.close()
        release.countDown()
        worker.join(1_000L)
    }
}

/** Records cookies saved by the transport without serving any on later requests. */
internal class RecordingCookieJar : CookieJar {
    val saved: MutableList<Cookie> = CopyOnWriteArrayList()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        saved += cookies
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
}

/** A cookie jar that fails while the redirect target is looked up. */
internal class ThrowingLookupCookieJar : CookieJar {
    private val lookups = AtomicInteger()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (lookups.incrementAndGet() > 1) throw IOException("cookie lookup failed")
        return emptyList()
    }
}

/** A cookie jar that fails while the response headers are being stored. */
internal class ThrowingCookieJar : CookieJar {
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        throw IOException("cookie store failed")
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
}

/** TLS server that reports when the peer closes the connection in the middle of a body. */
internal class PeerCloseTlsServer : Closeable {
    private val socket: SSLServerSocket = ControlledTls.serverSocket()
    private val closed = java.util.concurrent.CountDownLatch(1)
    val serverErrors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-peer-close-tls").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        val peer = try {
            socket.accept() as SSLSocket
        } catch (error: IOException) {
            if (!socket.isClosed) serverErrors += error.javaClass.simpleName
            null
        } ?: return
        try {
            peer.soTimeout = 5_000
            val input = peer.getInputStream()
            val output = peer.getOutputStream()
            val buffer = ByteArray(4096)
            var head = ""
            while (!head.contains("\r\n\r\n")) {
                val read = input.read(buffer)
                if (read < 0) return
                head += String(buffer, 0, read, Charsets.UTF_8)
            }
            output.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nSet-Cookie: s=1; Path=/\r\n" +
                    "Content-Length: 100\r\n\r\nfirst").toByteArray(),
            )
            output.flush()
            // The peer closes the connection when it stops reading the body.
            while (input.read(buffer) >= 0) {
                // Any trailing request bytes are ignored.
            }
            closed.countDown()
        } catch (error: IOException) {
            serverErrors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
            }
        }
    }

    fun awaitPeerClosed(timeoutMs: Long): Boolean = closed.await(timeoutMs, TimeUnit.MILLISECONDS)

    override fun close() {
        socket.close()
        worker.join(1_000L)
    }
}

/** A loopback HTTP proxy that records CONNECT targets and relays the tunnel to the origin. */
internal class ConnectProxy(private val resolve: (String) -> String) : Closeable {
    private val socket = ServerSocket(0, 50, ControlledTls.loopback)
    private val targets = CopyOnWriteArrayList<String>()
    val serverErrors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-connect-proxy").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
                null
            } ?: continue
            Thread(Runnable { handle(client) }, "controlled-connect-proxy-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(client: Socket) {
        var origin: Socket? = null
        try {
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val buffer = ByteArray(1024)
            var head = ""
            while (!head.contains("\r\n\r\n")) {
                val read = input.read(buffer)
                if (read < 0) return
                head += String(buffer, 0, read, Charsets.UTF_8)
            }
            val requestLine = head.substringBefore("\r\n")
            val parts = requestLine.split(" ")
            if (parts.size < 2 || parts[0] != "CONNECT") {
                output.write("HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\n\r\n".toByteArray())
                output.flush()
                return
            }
            val target = parts[1]
            targets += target
            val separator = target.lastIndexOf(':')
            val host = target.substring(0, separator)
            val port = target.substring(separator + 1).toInt()
            origin = Socket(resolve(host), port)
            output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            output.flush()
            val up = Thread(Runnable { relay(input, origin.getOutputStream()) }, "controlled-proxy-up").apply {
                isDaemon = true
                start()
            }
            relay(origin.getInputStream(), output)
            up.join(1_000L)
        } catch (error: IOException) {
            serverErrors += error.javaClass.simpleName
        } finally {
            try {
                client.close()
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
            }
            try {
                origin?.close()
            } catch (error: IOException) {
                serverErrors += error.javaClass.simpleName
            }
        }
    }

    private fun relay(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(8192)
        try {
            while (true) {
                val read = from.read(buffer)
                if (read < 0) break
                to.write(buffer, 0, read)
                to.flush()
            }
        } catch (error: IOException) {
            serverErrors += error.javaClass.simpleName
        }
    }

    fun connects(): List<String> = targets.toList()

    override fun close() {
        socket.close()
        worker.join(1_000L)
    }
}
