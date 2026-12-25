package com.raven.app.core.common

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.KeyStore
import java.security.cert.CertificateEncodingException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Shared JNI bridge to the Rust HTTP/HTTPS streaming transport (`transport_v2.rs`).
 *
 * Lives in `:core:common` so both `:core:network` (`RavenHttpClient`) and the JVM-only
 * `:tools:site-canary` (`CanaryHttpClient`) share a single native transport without cross-module
 * coupling.
 */
object NativeHttpBridge {
    const val MODE_PUBLIC_HTTPS: Int = 0
    const val MODE_EXTERNAL_EXCHANGE: Int = 1
    const val MODE_SITE_AUTH_HTTPS: Int = 2
    const val MODE_SIGNED_ORIGIN_ISOLATED: Int = 3
    const val MODE_LAN_OR_LOOPBACK_HTTP: Int = 4

    const val EVENT_PENDING: Int = 0
    const val EVENT_HEAD: Int = 1
    const val EVENT_CHUNK: Int = 2
    const val EVENT_DONE: Int = 3
    const val EVENT_FAILED: Int = 4
    const val EVENT_HEAD_V2: Int = 5

    const val FAILURE_TIMEOUT: Int = 0
    const val FAILURE_CANCELLED: Int = 1
    const val FAILURE_LIMIT: Int = 2
    const val FAILURE_TRANSPORT: Int = 3
    const val FAILURE_TLS: Int = 4
    const val FAILURE_SETUP: Int = 5

    private val generation = java.util.concurrent.atomic.AtomicLong(1L)

    @Volatile
    private var cachedDefaultRoots: ByteArray? = null

    fun currentGeneration(): Long = generation.get()

    fun evictIdle(): Long {
        val next = generation.incrementAndGet()
        if (RustParsers.available) {
            evictV2()
        }
        return next
    }

    fun open(packet: ByteArray, rootsDer: ByteArray = EMPTY_BYTES, body: ByteArray = EMPTY_BYTES): Long {
        RustParsers.loadOrThrow()
        return openTransportV2(packet, rootsDer, body)
    }

    fun next(handle: Long, waitMs: Int): ByteArray? = nextV2(handle, waitMs)

    fun close(handle: Long) {
        if (handle > 0L) closeV2(handle)
    }

    fun defaultTrustAnchorsDer(): ByteArray {
        cachedDefaultRoots?.let { return it }
        return synchronized(this) {
            cachedDefaultRoots ?: encodeSystemTrustAnchors().also { cachedDefaultRoots = it }
        }
    }

    fun encodeTrustAnchors(trustManager: X509TrustManager): ByteArray {
        val roots = trustManager.acceptedIssuers
        val bytes = ByteArrayOutputStream()
        try {
            DataOutputStream(bytes).use { output ->
                roots.forEach { cert ->
                    val der = cert.encoded
                    output.writeInt(der.size)
                    output.write(der)
                }
            }
        } catch (error: CertificateEncodingException) {
            throw IOException("Cannot encode platform trust anchors", error)
        }
        return bytes.toByteArray()
    }

    private fun encodeSystemTrustAnchors(): ByteArray {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val manager = factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: throw IOException("Missing platform X509TrustManager")
        return encodeTrustAnchors(manager)
    }

    val EMPTY_BYTES: ByteArray = ByteArray(0)

    @JvmStatic
    private external fun openTransportV2(packet: ByteArray, roots: ByteArray, body: ByteArray): Long

    @JvmStatic
    private external fun nextV2(handle: Long, waitMs: Int): ByteArray?

    @JvmStatic
    private external fun closeV2(handle: Long)

    @JvmStatic
    private external fun evictV2()
}
