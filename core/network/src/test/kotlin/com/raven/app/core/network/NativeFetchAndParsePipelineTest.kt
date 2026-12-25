package com.raven.app.core.network

import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Fetch-and-parse pipeline (op 635) against a real loopback HTTP server in one JNI call. */
class NativeFetchAndParsePipelineTest {
    @Test
    fun fetchesHtmlAndParsesRulesFeedInOneCall() {
        assumeTrue(RustParsers.available)
        val html = """
            <div class="changed"><h2><a href="../1.html">One &amp; <b>Two</b></a></h2>
            <img class="cover" data-src="covers/a.jpg" src="placeholder"></div>
            <a class="next" href="page/2"></a>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        withServer(status = 200, body = html, extraHeaders = "X-Pipeline: yes\r\n") { url ->
            val base = "https://photos.example/archive/"
            val prefix = bytes(
                int(0),
                text(base),
            )
            val suffix = bytes(
                text("div.changed"),
                text("h2 a"),
                text("img.cover"),
                text("a.next"),
            )
            val result = NativeHttpBridge.fetchAndParse(
                packet = loopbackPacket(url),
                parseOp = 264,
                bodyMode = NativeHttpBridge.PIPELINE_BODY_LENGTH_PREFIXED,
                parsePrefix = prefix,
                parseSuffix = suffix,
            )
            assertEquals(200, result.statusCode)
            assertFalse(result.h2)
            assertTrue("peer=${result.peer}", result.peer.startsWith("127.0.0.1:"))
            assertTrue(String(result.headersRaw, Charsets.UTF_8).contains("x-pipeline"))
            val parsed = requireNotNull(result.parsedFrame) { "Expected parsed frame" }
            val frame = ByteBuffer.wrap(parsed)
            assertEquals(1, frame.int)
            assertEquals("https://photos.example/1.html", readText(frame))
            assertEquals("One & Two", readText(frame))
            assertEquals("https://photos.example/archive/covers/a.jpg", readText(frame))
            assertEquals(1, frame.int)
            assertEquals("https://photos.example/archive/page/2", readText(frame))
            assertFalse(frame.hasRemaining())
        }
    }

    @Test
    fun non2xxPassesThroughStatusAndHeadersWithoutParsing() {
        assumeTrue(RustParsers.available)
        withServer(status = 404, body = "nope!".toByteArray(), extraHeaders = "X-Missing: yes\r\n") { url ->
            val result = NativeHttpBridge.fetchAndParse(
                packet = loopbackPacket(url),
                parseOp = 264,
            )
            assertEquals(404, result.statusCode)
            assertTrue(String(result.headersRaw, Charsets.UTF_8).contains("x-missing"))
            assertNull(result.parsedFrame)
        }
    }

    @Test
    fun maxBodyBytesThrowsLimit() {
        assumeTrue(RustParsers.available)
        withServer(status = 200, body = ByteArray(4096) { 7 }) { url ->
            val error = assertThrows(ResponseLimitExceeded::class.java) {
                NativeHttpBridge.fetchAndParse(
                    packet = loopbackPacket(url),
                    parseOp = 264,
                    maxBodyBytes = 1024,
                )
            }
            assertTrue("message=${error.message}", error.message?.contains("size limit") == true)
        }
    }

    private fun loopbackPacket(url: String): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeInt(NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP)
            writeText(data, url)
            writeText(data, "GET")
            for (n in intArrayOf(1000, 5000, 0, 0, 0)) data.writeInt(n)
            data.writeLong(NativeHttpBridge.currentGeneration())
            data.writeLong(0L)
            data.writeInt(0)
            writeText(data, "")
            data.writeInt(1)
            writeText(data, "127.0.0.1")
            data.writeInt(0)
            data.writeInt(0)
        }
        return out.toByteArray()
    }

    private fun withServer(
        status: Int,
        body: ByteArray,
        extraHeaders: String = "",
        block: (String) -> Unit,
    ) {
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    readRequestHead(socket)
                    val reason = if (status == 200) "OK" else "Not Found"
                    val head = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\n${extraHeaders}Connection: close\r\n\r\n"
                    val output = socket.getOutputStream()
                    output.write(head.toByteArray(Charsets.UTF_8))
                    output.write(body)
                    output.flush()
                }
            }
            try {
                block("http://127.0.0.1:${server.localPort}/feed")
            } finally {
                runCatching { future.get(5, TimeUnit.SECONDS) }
                executor.shutdownNow()
            }
        }
    }

    private fun readRequestHead(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }
    }

    private fun int(value: Int): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array()

    private fun text(value: String): ByteArray {
        val data = value.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(Int.SIZE_BYTES + data.size).putInt(data.size).put(data).array()
    }

    private fun bytes(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach(out::write)
        return out.toByteArray()
    }

    private fun writeText(data: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        data.writeInt(bytes.size)
        data.write(bytes)
    }

    private fun readText(frame: ByteBuffer): String {
        val size = frame.int
        require(size in 0..frame.remaining())
        val value = ByteArray(size)
        frame.get(value)
        return String(value, Charsets.UTF_8)
    }
}
