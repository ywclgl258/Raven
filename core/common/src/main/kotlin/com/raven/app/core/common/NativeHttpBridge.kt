package com.raven.app.core.common

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.security.cert.CertificateEncodingException
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Outcome of a zero-copy native drain into a local file. [sha256Hex] is empty when not computed. */
data class NativeFileDrainResult(val bytesWritten: Long, val sha256Hex: String)

class NativeFileWriteException(message: String) : IOException(message)

/** Outcome of one in-Rust fetch-and-parse call (op 635). [parsedFrame] is null for non-2xx heads. */
data class NativeFetchParseResult(
    val statusCode: Int,
    val h2: Boolean,
    val peer: String,
    val headersRaw: ByteArray,
    val parsedFrame: ByteArray?,
    val fallbackBody: ByteArray? = null,
)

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
    private const val FAILURE_WRITE: Int = 6

    const val PIPELINE_BODY_RAW: Int = 0
    const val PIPELINE_BODY_LENGTH_PREFIXED: Int = 1

    private val generation = java.util.concurrent.atomic.AtomicLong(1L)

    @Volatile
    private var cachedDefaultRoots: ByteArray? = null

    @Volatile
    private var defaultRootsInstalled: Boolean = false

    fun currentGeneration(): Long = generation.get()

    fun evictIdle(): Long {
        val next = generation.incrementAndGet()
        if (RustParsers.available) {
            evictV2()
        }
        return next
    }

    /** A zero or unknown estimate disables the shared metered file budget. */
    fun setMeteredDownlink(kbps: Int) {
        if (!RustParsers.available) return
        check(RustParsers.request(637, { int(kbps.coerceAtLeast(0)) }) { flag() } == true) {
            "Cannot update native download budget"
        }
    }

    fun open(packet: ByteArray, rootsDer: ByteArray = EMPTY_BYTES, body: ByteArray = EMPTY_BYTES): Long {
        RustParsers.loadOrThrow()
        return openTransportV2(packet, rootsDer, body)
    }

    fun next(handle: Long, waitMs: Int): ByteArray? = nextV2(handle, waitMs)

    /**
     * Copy the next body bytes of [handle] into [dst] without allocating a chunk per read.
     *
     * Returns the number of bytes written (`> 0`), `0` at end of stream, `-1` while pending,
     * `-2` for an invalid, closed or non-chunk stream state, and `<= -10` as
     * `-(10 + failureCode)` matching [FAILURE_TIMEOUT]..[FAILURE_SETUP].
     */
    fun readInto(handle: Long, dst: ByteArray, offset: Int, length: Int, waitMs: Int = 50): Int =
        readIntoV2(handle, dst, offset, length, waitMs)

    fun close(handle: Long) {
        if (handle > 0L) closeV2(handle)
    }

    /**
     * Drain the remaining body of [handle] straight into [tempPath] inside Rust (op 630).
     * The temp file is removed on any failure. Failure codes map to the same JVM exceptions
     * the native read path already throws.
     */
    fun drainToFile(
        handle: Long,
        tempPath: String,
        maxBytes: Long,
        expectedBytes: Long?,
        computeSha256: Boolean,
        allowEmpty: Boolean = true,
        waitMs: Int = 250,
        imageKey: ByteArray? = null,
        offlineDownload: Boolean = false,
    ): NativeFileDrainResult {
        RustParsers.loadOrThrow()
        require(imageKey == null || (imageKey.size == 32 && maxBytes > 0))
        val result = RustParsers.request(if (imageKey == null) 630 else 636, {
            long(handle)
            text(tempPath)
            long(maxBytes)
            int(if (expectedBytes != null) 1 else 0)
            long(expectedBytes ?: 0L)
            flag(computeSha256)
            flag(allowEmpty)
            int(waitMs)
            imageKey?.let { bytes(it) }
            if (offlineDownload) flag(true)
        }) {
            val ok = int()
            if (ok == 1) {
                NativeFileDrainResult(long(), text())
            } else {
                val code = int()
                throw drainFailure(code, text())
            }
        }
        if (result == null) throw IOException("Native file drain failed")
        return result
    }

    /**
     * Fetch one V2 transport response and run [parseOp] over its body inside Rust (op 635).
     * With [openedStream] the host has already handled the response head. Only a declined
     * parse returns the original body for fallback. Standalone non-2xx responses return status and headers
     * with a null [NativeFetchParseResult.parsedFrame] without downloading the error body.
     */
    fun fetchAndParse(
        packet: ByteArray,
        parseOp: Int,
        rootsDer: ByteArray = EMPTY_BYTES,
        reqBody: ByteArray = EMPTY_BYTES,
        bodyMode: Int = PIPELINE_BODY_RAW,
        parsePrefix: ByteArray = EMPTY_BYTES,
        parseSuffix: ByteArray = EMPTY_BYTES,
        parseArgument: Long = 0L,
        parseLimit: Int = 0,
        parseAscending: Boolean = false,
        maxBodyBytes: Long = -1L,
        waitMs: Int = 250,
        openedStream: Long? = null,
    ): NativeFetchParseResult {
        RustParsers.loadOrThrow()
        val result = RustParsers.largeRequest(635, {
            bytes(packet)
            bytes(rootsDer)
            bytes(reqBody)
            writeProjection(waitMs, maxBodyBytes, parseOp, bodyMode, parsePrefix, parseSuffix, parseArgument, parseLimit, parseAscending)
            openedStream?.let { long(it) }
        }) {
            projectionResult(openedStream != null)
        }
        if (result == null) throw IOException("Native fetch-and-parse failed")
        return result
    }

    class Mirror(val packet: ByteArray, val cooldownUntil: Long = Long.MIN_VALUE)
    class MirrorProjection(val attempted: List<Int>, val result: NativeFetchParseResult)

    /** The caller owns this token from dispatch until the blocking JNI call returns. */
    class MirrorCall : AutoCloseable {
        internal val id = nextProbe.getAndIncrement()
        private var closed = false
        private var cancelled = false

        @Synchronized
        fun cancel() {
            if (closed || cancelled) return
            update(true)
            cancelled = true
        }

        @Synchronized
        override fun close() {
            if (!closed && cancelled) update(false)
            closed = true
        }

        private fun update(cancel: Boolean) {
            check(RustParsers.request(635, {
                int(-1)
                int(-1)
                long(id)
                flag(cancel)
            }) { flag() } == true) { "Native probe cancellation unavailable" }
        }

        private companion object {
            val nextProbe = java.util.concurrent.atomic.AtomicLong(1)
        }
    }

    /** Each packet is an independently resolved public GET. Never attach an account or a signed origin. */
    fun fetchPublicMirrors(
        mirrors: List<Mirror>,
        now: Long,
        lease: Int,
        leaseUntil: Long,
        parseOp: Int,
        rootsDer: ByteArray = EMPTY_BYTES,
        maxBodyBytes: Long = -1L,
        prefix: ByteArray = EMPTY_BYTES,
        suffix: ByteArray = EMPTY_BYTES,
        call: MirrorCall = MirrorCall(),
    ): MirrorProjection {
        require(mirrors.size in 1..8 && lease in -1..mirrors.lastIndex)
        RustParsers.loadOrThrow()
        val selection = checkNotNull(RustParsers.encodePacket {
            long(now)
            int(lease)
            long(leaseUntil)
            int(mirrors.size)
            mirrors.forEach { long(it.cooldownUntil) }
        })
        val result = RustParsers.largeRequest(635, {
            int(-1)
            int(-2)
            long(call.id)
            bytes(selection)
            mirrors.forEach { bytes(it.packet) }
            bytes(rootsDer)
            val mode = if (prefix.isEmpty() && suffix.isEmpty()) PIPELINE_BODY_RAW else PIPELINE_BODY_LENGTH_PREFIXED
            writeProjection(250, maxBodyBytes, parseOp, mode, prefix, suffix, 0, 0, false)
        }) {
            val attempts = indices(mirrors.size).toList()
            require(attempts.isNotEmpty() && attempts.distinct().size == attempts.size)
            MirrorProjection(attempts, projectionResult(keepBody = true))
        }
        if (result == null) throw IOException("Native mirror plan rejected")
        return result
    }

    private fun RustParsers.Packet.writeProjection(
        waitMs: Int, maxBodyBytes: Long, parseOp: Int, bodyMode: Int,
        parsePrefix: ByteArray, parseSuffix: ByteArray, parseArgument: Long, parseLimit: Int, parseAscending: Boolean,
    ) {
        int(waitMs)
        long(maxBodyBytes)
        int(parseOp)
        int(bodyMode)
        bytes(parsePrefix)
        bytes(parseSuffix)
        long(parseArgument)
        int(parseLimit)
        int(if (parseAscending) 1 else 0)
    }

    private fun RustParsers.Frame.projectionResult(keepBody: Boolean): NativeFetchParseResult {
        val ok = int()
        return if (ok == 1) {
            val statusCode = int()
            val h2 = flag()
            val peer = text()
            val headersRaw = bytes()
            val parsedPresent = flag()
            val parsedFrame = bytes()
            NativeFetchParseResult(
                statusCode = statusCode,
                h2 = h2,
                peer = peer,
                headersRaw = headersRaw,
                parsedFrame = if (parsedPresent) parsedFrame else null,
                fallbackBody = if (!parsedPresent && keepBody) bytes() else null,
            )
        } else {
            val code = int()
            throw drainFailure(code, text())
        }
    }

    private fun drainFailure(code: Int, message: String): IOException = when (code) {
        FAILURE_TIMEOUT -> SocketTimeoutException(message)
        FAILURE_CANCELLED -> InterruptedIOException(message)
        FAILURE_LIMIT -> ResponseLimitExceeded(message)
        FAILURE_TLS -> SSLException(message)
        FAILURE_WRITE -> NativeFileWriteException(message)
        else -> IOException(message)
    }

    fun defaultTrustAnchorsDer(): ByteArray {
        cachedDefaultRoots?.let { return it }
        return synchronized(this) {
            cachedDefaultRoots ?: encodeSystemTrustAnchors().also { cachedDefaultRoots = it }
        }
    }

    /**
     * Returns [EMPTY_BYTES] once platform default root certificates have been registered in Rust
     * via [installDefaultRootsV2], avoiding repeated JNI copies and DER decoding. Falls back to
     * [defaultTrustAnchorsDer] when native loading or installation is unavailable.
     */
    fun defaultTrustAnchorsForNative(): ByteArray {
        if (defaultRootsInstalled) return EMPTY_BYTES
        if (!RustParsers.available) return defaultTrustAnchorsDer()
        val roots = defaultTrustAnchorsDer()
        return synchronized(this) {
            if (defaultRootsInstalled) {
                EMPTY_BYTES
            } else if (RustParsers.available && installDefaultRootsV2(roots)) {
                defaultRootsInstalled = true
                EMPTY_BYTES
            } else {
                roots
            }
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
    private external fun installDefaultRootsV2(roots: ByteArray): Boolean

    @JvmStatic
    private external fun openTransportV2(packet: ByteArray, roots: ByteArray, body: ByteArray): Long

    @JvmStatic
    private external fun nextV2(handle: Long, waitMs: Int): ByteArray?

    @JvmStatic
    private external fun readIntoV2(handle: Long, dst: ByteArray, offset: Int, maxLen: Int, waitMs: Int): Int

    @JvmStatic
    private external fun closeV2(handle: Long)

    @JvmStatic
    private external fun evictV2()
}
