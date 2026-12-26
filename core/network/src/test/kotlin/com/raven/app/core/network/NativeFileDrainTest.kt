package com.raven.app.core.network

import com.raven.app.core.common.NativeDrainableResponseBody
import com.raven.app.core.common.NativeFileDrainResult
import com.raven.app.core.common.NativeFileWriteException
import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Zero-copy drain against a real loopback HTTP server through [RavenHttpClient]. */
class NativeFileDrainTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun audioTransferRejectsAmbiguousHeadersBeforeConsumingTheStream() {
        val bytes = ByteArray(8192) { it.toByte() }
        val target = File(temp.root, "audio.part")
        withResponseServer(bytes) { url ->
            RavenHttpClient().open(Request.Builder().url(url).build()).execute().use { response ->
                val duplicate = response.newBuilder().addHeader("Content-Length", "42").build()
                val size = bytes.size.toLong()
                assertEquals(AudioFileTransfer.INVALID, duplicate.drainAudioFile(target, url, size, 0))
                assertFalse(target.exists())
                assertEquals(AudioFileTransfer.COMPLETE, response.drainAudioFile(target, url, size, 0))
                assertArrayEquals(bytes, target.readBytes())
            }
        }
    }

    @Test
    fun drainsJceImageWithoutReturningCiphertextToTheReader() {
        assumeTrue(RustParsers.available)
        val payload = "GIF8".toByteArray() + ByteArray(180_001) { it.toByte() }
        val key = ByteArray(32) { it.toByte() }
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"))
        withResponseServer(cipher.iv + cipher.doFinal(payload)) { url ->
            RavenHttpClient().open(Request.Builder().url(url).build()).execute().use { response ->
                val target = File(temp.root, "image.tmp")
                val result = drainableBody(response.body).drainToFile(target, 200_000L, imageKey = key)
                assertEquals(payload.size.toLong(), result.bytesWritten)
                assertArrayEquals(payload, target.readBytes())
            }
        }
    }

    @Test
    fun offlineDrainDistinguishesAnUnwritableDirectoryFromNetworkFailure() {
        assumeTrue(RustParsers.available)
        val target = File(temp.newFile("regular"), "page.tmp")
        withResponseServer(ByteArray(4096)) { url ->
            RavenHttpClient().open(Request.Builder().url(url).build()).execute().use { response ->
                assertThrows(NativeFileWriteException::class.java) {
                    drainableBody(response.body).drainToFile(target, 4096, offlineDownload = true)
                }
                assertFalse(target.exists())
            }
        }
    }

    @Test
    fun cancellationInterruptsMeteredBudgetWhileForegroundReadBypassesIt() {
        assumeTrue(RustParsers.available)
        val executor = Executors.newSingleThreadExecutor()
        val payload = ByteArray(65_536) { 3 }
        NativeHttpBridge.setMeteredDownlink(8)
        try {
            withResponseServer(payload) { url ->
                RavenHttpClient().open(Request.Builder().url(url).build()).execute().use { response ->
                    val target = File(temp.root, "paced.tmp")
                    val body = drainableBody(response.body)
                    val draining = executor.submit<NativeFileDrainResult> {
                        body.drainToFile(target, 65_536, offlineDownload = true)
                    }
                    assertThrows(java.util.concurrent.TimeoutException::class.java) {
                        draining.get(250, TimeUnit.MILLISECONDS)
                    }
                    body.cancelNativeDrain()
                    val failure = assertThrows(ExecutionException::class.java) {
                        draining.get(3, TimeUnit.SECONDS)
                    }
                    assertTrue(failure.cause is InterruptedIOException)
                    assertFalse(target.exists())
                }
            }
            withResponseServer(payload) { url ->
                RavenHttpClient().open(Request.Builder().url(url).build()).execute().use { response ->
                    val target = File(temp.root, "foreground.tmp")
                    val future = executor.submit<NativeFileDrainResult> {
                        drainableBody(response.body).drainToFile(target, 65_536)
                    }
                    assertEquals(65_536L, future.get(3, TimeUnit.SECONDS).bytesWritten)
                    assertArrayEquals(payload, target.readBytes())
                }
            }
        } finally {
            NativeHttpBridge.setMeteredDownlink(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun drainsFullBodyToFileWithExactSha256() {
        assumeTrue(RustParsers.available)
        val payload = ByteArray(150_000) { (it % 251).toByte() }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        withResponseServer(payload) { url ->
            val response = RavenHttpClient().open(Request.Builder().url(url).build()).execute()
            response.use {
                val body = drainableBody(response.body)
                assertTrue(body.canDrainDirectly)
                val target = File(temp.root, "nested/body.bin")
                val result = body.drainToFile(
                    target,
                    maxBytes = -1L,
                    expectedBytes = null,
                    computeSha256 = true,
                    allowEmpty = false,
                )
                assertEquals(payload.size.toLong(), result.bytesWritten)
                assertEquals(expectedSha, result.sha256Hex)
                assertArrayEquals(payload, target.readBytes())
            }
        }
    }

    @Test
    fun maxBytesExceededThrowsLimitAndLeavesNoTempFile() {
        assumeTrue(RustParsers.available)
        withResponseServer(ByteArray(4096) { 7 }) { url ->
            val response = RavenHttpClient().open(Request.Builder().url(url).build()).execute()
            response.use {
                val body = drainableBody(response.body)
                val target = File(temp.root, "limit.bin")
                val error = assertThrows(ResponseLimitExceeded::class.java) {
                    body.drainToFile(target, maxBytes = 1024, computeSha256 = false, allowEmpty = true)
                }
                assertTrue("message=${error.message}", error.message?.contains("size limit") == true)
                assertFalse(target.exists())
            }
        }
    }

    @Test
    fun expectedBytesMismatchThrowsIoExceptionAndLeavesNoTempFile() {
        assumeTrue(RustParsers.available)
        withResponseServer(ByteArray(100) { 5 }) { url ->
            val response = RavenHttpClient().open(Request.Builder().url(url).build()).execute()
            response.use {
                val body = drainableBody(response.body)
                val target = File(temp.root, "expected.bin")
                val error = assertThrows(IOException::class.java) {
                    body.drainToFile(
                        target,
                        maxBytes = -1L,
                        expectedBytes = 101,
                        computeSha256 = true,
                        allowEmpty = false,
                    )
                }
                assertTrue("message=${error.message}", error.message?.contains("Length mismatch") == true)
                assertFalse(target.exists())
            }
        }
    }

    @Test
    fun cancelNativeDrainAbortsStalledBodyAndLeavesNoTempFile() {
        assumeTrue(RustParsers.available)
        val release = CountDownLatch(1)
        val serverExecutor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val serverFuture = serverExecutor.submit {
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
            val drainExecutor = Executors.newSingleThreadExecutor()
            val response = RavenHttpClient()
                .open(Request.Builder().url("http://127.0.0.1:${server.localPort}/stalled").build())
                .execute()
            try {
                val body = drainableBody(response.body)
                assertTrue(body.canDrainDirectly)
                val target = File(temp.root, "stalled.bin")
                val drainFuture = drainExecutor.submit<NativeFileDrainResult> {
                    body.drainToFile(
                        target,
                        maxBytes = -1L,
                        expectedBytes = null,
                        computeSha256 = false,
                        allowEmpty = false,
                    )
                }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (target.length() < 64L * 1024L && System.nanoTime() < deadline) {
                    java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L)
                }
                assertTrue("drain never wrote the first block", target.length() >= 64L * 1024L)
                body.cancelNativeDrain()
                val failure = assertThrows(ExecutionException::class.java) {
                    drainFuture.get(5, TimeUnit.SECONDS)
                }
                assertTrue(
                    "expected interrupted drain, got ${failure.cause}",
                    failure.cause is InterruptedIOException,
                )
                assertFalse(target.exists())
            } finally {
                response.close()
                release.countDown()
                drainExecutor.shutdownNow()
                runCatching { serverFuture.get(5, TimeUnit.SECONDS) }
            }
        }
        serverExecutor.shutdownNow()
    }

    private fun drainableBody(body: okhttp3.ResponseBody): NativeDrainableResponseBody {
        val drainable = body as? NativeDrainableResponseBody
        assertNotNull("Expected native drainable response body", drainable)
        return requireNotNull(drainable)
    }

    private fun withResponseServer(body: ByteArray, block: (String) -> Unit) {
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    readRequestHead(socket)
                    val output = socket.getOutputStream()
                    val head = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    output.write(head.toByteArray(Charsets.UTF_8))
                    output.write(body)
                    output.flush()
                }
            }
            try {
                block("http://127.0.0.1:${server.localPort}/file")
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
