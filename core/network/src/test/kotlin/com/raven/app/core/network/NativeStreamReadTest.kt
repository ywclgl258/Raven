package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import java.io.ByteArrayOutputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Streaming reads through the shared-buffer `readIntoV2` path against a loopback server. */
class NativeStreamReadTest {
    @Test
    fun streamsBodyLargerThanReadBufferWithoutLoss() {
        assumeTrue(RustParsers.available)
        val payload = ByteArray(200_000) { ((it * 31 + 7) % 251).toByte() }
        withServer(
            handler = { socket, output ->
                readRequestHead(socket)
                output.write(
                    "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.UTF_8),
                )
                var offset = 0
                while (offset < payload.size) {
                    val count = minOf(1_337, payload.size - offset)
                    output.write(payload, offset, count)
                    output.flush()
                    offset += count
                }
            },
        ) { port ->
            val response = RavenHttpClient()
                .open(Request.Builder().url("http://127.0.0.1:$port/stream").build())
                .execute()
            response.use {
                assertEquals(200, it.code)
                assertEquals(payload.size.toLong(), it.body.contentLength())
                val source = it.body.source()
                val collected = ByteArrayOutputStream(payload.size)
                val buffer = Buffer()
                while (true) {
                    val read = source.read(buffer, 1_373L)
                    if (read == -1L) break
                    collected.write(buffer.readByteArray())
                }
                assertArrayEquals(payload, collected.toByteArray())
            }
        }
    }

    @Test
    fun cancellingTheCallStopsAStalledStreamingRead() {
        assumeTrue(RustParsers.available)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    readRequestHead(socket)
                    val output = socket.getOutputStream()
                    output.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 300000\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.UTF_8),
                    )
                    output.write(ByteArray(128 * 1024) { 3 })
                    output.flush()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
            val call = RavenHttpClient()
                .open(Request.Builder().url("http://127.0.0.1:${server.localPort}/stalled").build())
            val response = call.execute()
            try {
                val readBytes = AtomicInteger(0)
                var failure: Throwable? = null
                val reader = thread(start = false, name = "stream-reader", isDaemon = true) {
                    try {
                        val source = response.body.source()
                        val buffer = Buffer()
                        while (true) {
                            val read = source.read(buffer, 8_192L)
                            if (read == -1L) break
                            readBytes.addAndGet(read.toInt())
                            buffer.clear()
                        }
                    } catch (error: Throwable) {
                        failure = error
                    }
                }
                reader.start()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (readBytes.get() < 64 * 1024 && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
                assertTrue("stream never delivered the first block", readBytes.get() >= 64 * 1024)
                call.cancel()
                reader.join(3_000)
                assertFalse("stalled body read must stop after cancel", reader.isAlive)
                val error = failure
                assertTrue("expected an interrupted read, got $error", error is InterruptedIOException)
            } finally {
                response.close()
                release.countDown()
                runCatching { future.get(5, TimeUnit.SECONDS) }
            }
        }
        executor.shutdownNow()
    }

    @Test
    fun stalledBodyReadPastTimeoutMapsToSocketTimeout() {
        assumeTrue(RustParsers.available)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    readRequestHead(socket)
                    val output = socket.getOutputStream()
                    output.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.UTF_8),
                    )
                    output.flush()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
            try {
                val response = RavenHttpClient(readTimeoutMillis = 200)
                    .open(Request.Builder().url("http://127.0.0.1:${server.localPort}/stall").build())
                    .execute()
                response.use {
                    val error = assertThrows(SocketTimeoutException::class.java) {
                        it.body.source().readByteArray()
                    }
                    assertTrue(
                        "expected a read timeout, got ${error.message}",
                        error.message?.contains("timeout") == true,
                    )
                }
            } finally {
                release.countDown()
                runCatching { future.get(5, TimeUnit.SECONDS) }
            }
        }
        executor.shutdownNow()
    }

    private fun withServer(
        handler: (Socket, OutputStream) -> Unit,
        block: (Int) -> Unit,
    ) {
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    handler(socket, socket.getOutputStream())
                }
            }
            try {
                block(server.localPort)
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
}
