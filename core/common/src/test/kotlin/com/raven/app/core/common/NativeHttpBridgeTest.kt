package com.raven.app.core.common

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateEncodingException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeHttpBridgeTest {
    @Test
    fun generationAndEvictIdleAdvanceMonotonically() {
        val before = NativeHttpBridge.currentGeneration()
        assertTrue(before >= 1L)
        val after = NativeHttpBridge.evictIdle()
        assertTrue(after > before)
        assertEquals(after, NativeHttpBridge.currentGeneration())
    }

    @Test
    fun defaultTrustAnchorsAreLengthPrefixedAndCached() {
        val first = NativeHttpBridge.defaultTrustAnchorsDer()
        val second = NativeHttpBridge.defaultTrustAnchorsDer()
        assertSame(first, second)
        assertTrue(first.isNotEmpty())
        var count = 0
        DataInputStream(ByteArrayInputStream(first)).use { input ->
            while (input.available() > 0) {
                val len = input.readInt()
                assertTrue("DER cert length must be positive: $len", len > 0)
                val certBytes = ByteArray(len)
                input.readFully(certBytes)
                count++
            }
        }
        assertTrue("Expected at least one system root CA", count > 0)
    }

    @Test
    fun encodeTrustAnchorsHandlesEmptyIssuersAndEncodingFailure() {
        val emptyManager = trustManagerWith(emptyArray())
        assertArrayEquals(ByteArray(0), NativeHttpBridge.encodeTrustAnchors(emptyManager))

        val brokenCert = FakeX509Certificate(encodedBytes = null)
        val brokenManager = trustManagerWith(arrayOf(brokenCert))
        val error = assertThrows(IOException::class.java) {
            NativeHttpBridge.encodeTrustAnchors(brokenManager)
        }
        assertTrue(error.cause is CertificateEncodingException)
    }

    @Test
    fun closeIgnoresNonPositiveHandles() {
        NativeHttpBridge.close(0L)
        NativeHttpBridge.close(-1L)
    }

    @Test
    fun openNextAndCloseRoundTripAgainstLoopbackHttpServer() {
        if (!RustParsers.available) return
        val responseBody = "hello-native-bridge"
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5_000
            val port = server.localPort
            val future = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val raw = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/plain\r\n")
                        append("Content-Length: ").append(responseBody.length).append("\r\n")
                        append("Connection: close\r\n\r\n")
                        append(responseBody)
                    }
                    socket.getOutputStream().write(raw.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().flush()
                }
            }
            val packet = buildLoopbackGetPacket("http://127.0.0.1:$port/ping")
            val handle = NativeHttpBridge.open(packet)
            assertTrue("Expected positive handle, got $handle", handle > 0L)
            try {
                var headSeen = false
                var doneSeen = false
                val collected = java.io.ByteArrayOutputStream()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!doneSeen && System.nanoTime() < deadline) {
                    val event = NativeHttpBridge.next(handle, 50)
                    assertNotNull("Unexpected closed stream", event)
                    val kind = event?.firstOrNull()?.toInt() ?: -1
                    when (kind) {
                        NativeHttpBridge.EVENT_PENDING -> Unit
                        NativeHttpBridge.EVENT_HEAD_V2 -> headSeen = true
                        NativeHttpBridge.EVENT_CHUNK -> event?.let { collected.write(it, 1, it.size - 1) }
                        NativeHttpBridge.EVENT_DONE -> doneSeen = true
                        NativeHttpBridge.EVENT_FAILED -> error("Native request failed with code ${event?.getOrNull(1)}")
                        else -> error("Unexpected event kind $kind")
                    }
                }
                assertTrue(headSeen)
                assertTrue(doneSeen)
                assertEquals(responseBody, collected.toString(Charsets.UTF_8))
            } finally {
                NativeHttpBridge.close(handle)
                future.get(5, TimeUnit.SECONDS)
                executor.shutdownNow()
            }
        }
    }

    private fun buildLoopbackGetPacket(url: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { data ->
            fun writeText(value: String) {
                val bytes = value.encodeToByteArray()
                data.writeInt(bytes.size)
                data.write(bytes)
            }
            data.writeInt(NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP)
            writeText(url)
            writeText("GET")
            data.writeInt(5_000)
            data.writeInt(5_000)
            data.writeInt(65_536)
            data.writeInt(0)
            data.writeInt(0)
            data.writeLong(NativeHttpBridge.currentGeneration())
            data.writeLong(0L)
            data.writeInt(0)
            writeText("")
            data.writeInt(1)
            writeText("127.0.0.1")
            data.writeInt(0)
            data.writeInt(5_000)
        }
        return out.toByteArray()
    }

    private fun trustManagerWith(issuers: Array<X509Certificate>): X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = issuers
    }

    private class FakeX509Certificate(private val encodedBytes: ByteArray?) : X509Certificate() {
        override fun getEncoded(): ByteArray = encodedBytes ?: throw CertificateEncodingException("cannot encode")
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): java.math.BigInteger = java.math.BigInteger.ONE
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getIssuerDN(): Principal = Principal { "CN=Test" }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getSubjectDN(): Principal = Principal { "CN=Test" }
        override fun getNotBefore(): Date = Date(0L)
        override fun getNotAfter(): Date = Date(0L)
        override fun getTBSCertificate(): ByteArray = ByteArray(0)
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun toString(): String = "FakeX509Certificate"
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
    }
}
