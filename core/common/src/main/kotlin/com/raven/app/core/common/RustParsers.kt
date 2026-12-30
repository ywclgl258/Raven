package com.raven.app.core.common

import com.raven.app.core.common.log.RavenLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.function.BiFunction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** ART identifies itself as Dalvik. JVM tools load the independently built parser crate. */
internal fun ravenJniLibraryName(): String =
    if (System.getProperty("java.vm.name") == "Dalvik") "raven_core" else "raven_parsers"

/** Only the APK host opts in. An isolated worker binds a separate copy to the portable parser. */
object RustParsers {
    private const val MAX_INDEX = 16 shl 20
    private const val MAX_CRYPTO_FRAME = 17 shl 20
    // LAN frame transport adds handle, type and byte count to the encrypted payload.
    private const val MAX_LAN_PACKET = MAX_CRYPTO_FRAME + 3 * Int.SIZE_BYTES
    private const val MAX_TEXT = 2 shl 20

    /** Contract version spoken by the native core. The host refuses a mismatch outright. */
    const val CONTRACT_VERSION = 2

    @Volatile
    private var ready = false

    init {
        if (java.lang.Boolean.getBoolean("raven.rustAutoLoad")) {
            loadOrThrow()
        }
    }

    @Volatile private var workerParser: BiFunction<ByteArray, LongArray, ByteArray?>? = null

    /** Bound once on the isolated class loader. The APK instance keeps its own native backend. */
    @JvmStatic
    @Synchronized
    fun bindWorkerParser(parser: BiFunction<ByteArray, LongArray, ByteArray?>) {
        check(!ready && workerParser == null)
        workerParser = parser
    }

    val available: Boolean get() = ready || workerParser != null

    // Count rejected frames separately from native calls that returned no frame.
    // A plugin cannot allocate an unbounded set of counters by sending unknown opcodes.
    private val rejected = ConcurrentHashMap<Int, AtomicInteger>()

    fun rejectedFrames(): Map<Int, Int> = rejected.mapValues { it.value.get() }

    /** Available only in builds with the device-metrics feature. Counts contain no request data. */
    fun operationCounts(): Map<Int, Pair<Int, Int>>? = request(900, { int(1) }) {
        buildMap { while (hasRemaining()) put(int(), int() to int()) }
    }

    fun loadOrThrow() {
        if (ready) return
        check(workerParser == null)
        System.loadLibrary(ravenJniLibraryName())
        ready = true
    }

    fun load(): Boolean {
        loadOrThrow()
        return true
    }

    @JvmStatic
    private external fun parseV1(
        kind: Int, data: ByteArray, argument: Long, limit: Int, ascending: Boolean,
    ): ByteArray?

    // V2 contract entry points. The symbol names bind to this class, so they stay here.
    @JvmStatic
    private external fun contractVersionV2(): Int

    @JvmStatic
    private external fun openJournalV2(path: ByteArray): Boolean

    @JvmStatic
    private external fun setEpochsV2(sessionEpoch: Long, routeEpoch: Long): Boolean

    @JvmStatic
    private external fun dispatchV2(frame: ByteArray): ByteArray?

    @JvmStatic
    private external fun cancelV2(requestId: Long): ByteArray?

    @JvmStatic
    private external fun telemetryV2(): ByteArray?

    @JvmStatic
    private external fun resetTelemetryV2()

    @JvmStatic
    private external fun legacyObservedV2(operation: Int): Boolean

    @JvmStatic
    private external fun setLegacyForbiddenV2(enabled: Boolean)

    @JvmStatic
    private external fun legacyViolationV2(): Boolean

    @JvmStatic
    private external fun legacyCountsV2(): ByteArray?

    /** Contract version this library speaks, or null when the native core is absent. */
    internal fun contractVersion(): Int? {
        if (!ready && !load()) return null
        return contractVersionV2()
    }

    /** Open the durable write journal used to refuse repeated writes after a restart. */
    internal fun openWriteJournal(path: String): Boolean {
        if (!ready && !load()) return false
        return openJournalV2(path.encodeToByteArray())
    }

    /** Move the native core to a new session and route generation. */
    internal fun moveToEpochs(sessionEpoch: Long, routeEpoch: Long): Boolean {
        if (!ready && !load()) return false
        return setEpochsV2(sessionEpoch, routeEpoch)
    }

    /**
     * Run one V2 request. A malformed frame is reported as a protocol error instead of
     * returning nothing, so the caller never treats a broken frame as "use Kotlin".
     */
    internal fun dispatchFrame(frame: ByteArray): ByteArray? {
        if (!ready && !load()) return null
        return dispatchV2(frame)
    }

    /** Aggregate per-operation telemetry. Contains no payload, URL or credential. */
    internal fun telemetrySnapshot(): ByteArray? {
        if (!ready && !load()) return null
        return telemetryV2()
    }

    internal fun resetTelemetry() {
        if (!ready && !load()) return
        resetTelemetryV2()
    }

    /**
     * Record that Kotlin executed an operation itself. Returns true when the forbid-legacy
     * test mode is armed, so the caller fails immediately instead of counting silently.
     */
    internal fun legacyObserved(operation: Int): Boolean {
        if (!ready && !load()) return false
        return legacyObservedV2(operation)
    }

    internal fun setLegacyForbidden(enabled: Boolean) {
        if (!ready && !load()) return
        setLegacyForbiddenV2(enabled)
    }

    internal fun legacyViolation(): Boolean {
        if (workerParser != null) return false
        if (!ready && !load()) return false
        return legacyViolationV2()
    }

    internal fun legacyCountsSnapshot(): ByteArray? {
        if (!ready && !load()) return null
        return legacyCountsV2()
    }

    /** A native call that produced nothing means Kotlin takes over: count it as legacy work. */
    private fun noteLegacyExecution(operation: Int) {
        if (workerParser != null) return
        val violated = legacyObserved(operation)
        if (violated) {
            throw IllegalStateException("Legacy Kotlin execution of operation $operation while forbidden")
        }
    }

    /** Cancel one in-flight V2 request. Returns false when it already finished. */
    internal fun cancelFrame(requestId: Long): Boolean? {
        if (!ready && !load()) return null
        val frame = cancelV2(requestId) ?: return null
        // 5 is the Cancelled outcome; a finished request answers with Ok.
        return decodeResult(frame)?.outcome == 5
    }

    fun <T> index(data: ByteArray, offset: Int, limit: Int, ascending: Boolean, read: Frame.() -> T): T? {
        if (!available || data.size !in 4..MAX_INDEX || offset < 0 || limit !in 1..256) return null
        return decode(1, data, offset.toLong(), limit, ascending, read)
    }

    fun <T> authors(json: String, circles: Boolean, read: Frame.() -> T): T? =
        text(if (circles) 3 else 2, json, 0, read)

    /** Batch domain data in a single bounded frame. Never serialize sessions or account tokens. */
    fun <T> request(operation: Int, write: Packet.() -> Unit, read: Frame.() -> T): T? {
        val bytes = encodePacket(write) ?: return null
        return decode(operation, bytes, 0, 0, false, read)
    }

    /** Large structured request up to 16 MiB for allowlisted operations (e.g. 4 MiB HTML / 50k queue). */
    fun <T> largeRequest(operation: Int, write: Packet.() -> Unit, read: Frame.() -> T): T? {
        if (!isLargePayloadOperation(operation)) return null
        val bytes = encodePacket(write, MAX_INDEX) ?: return null
        return decode(operation, bytes, 0, 0, false, read)
    }

    /** Crypto frame up to 17 MiB for allowlisted operations (backup encrypt/decrypt and LAN sync). */
    fun <T> cryptoRequest(operation: Int, write: Packet.() -> Unit, read: Frame.() -> T): T? {
        if (!ready || !isCryptoOperation(operation)) return null
        val limit = if (operation == 804) MAX_LAN_PACKET else MAX_CRYPTO_FRAME
        val output = SensitivePacketBuffer(limit)
        val bytes = try {
            Packet(DataOutputStream(output), limit, sensitive = true).write()
            output.toByteArray()
        } catch (_: PacketTooLarge) {
            RavenLog.d("RustParsers", "Oversize crypto request")
            return null
        } catch (_: CharacterCodingException) {
            RavenLog.d("RustParsers", "Invalid Unicode in crypto request")
            return null
        } finally {
            output.clear()
        }
        if (bytes.isEmpty()) return null
        return try {
            decode(operation, bytes, 0, 0, false, read)
        } finally {
            bytes.fill(0)
        }
    }

    fun encodePacket(write: Packet.() -> Unit): ByteArray? = encodePacket(write, MAX_TEXT)

    fun encodePacket(write: Packet.() -> Unit, maxBytes: Int): ByteArray? {
        if (!available || maxBytes !in 1..MAX_LAN_PACKET) return null
        val bytes = try {
            val output = ByteArrayOutputStream()
            Packet(DataOutputStream(output), maxBytes).write()
            output.toByteArray()
        } catch (_: PacketTooLarge) {
            RavenLog.d("RustParsers", "Oversize batch, using Kotlin")
            return null
        } catch (_: CharacterCodingException) {
            RavenLog.d("RustParsers", "Invalid Unicode in batch, using Kotlin")
            return null
        }
        return bytes.takeIf { it.isNotEmpty() }
    }

    fun <T> parseText(operation: Int, input: String, read: Frame.() -> T): T? =
        text(operation, input, 0, read, MAX_TEXT)

    /** Large raw UTF-8 text request up to 16 MiB for allowlisted operations. */
    fun <T> largeText(operation: Int, input: String, read: Frame.() -> T): T? {
        if (!isLargePayloadOperation(operation)) return null
        return text(operation, input, 0, read, MAX_INDEX)
    }

    private fun isLargePayloadOperation(operation: Int): Boolean =
        operation == 5 || operation == 31 || operation == 33 || operation == 36 ||
            operation == 80 || operation == 82 || operation == 83 ||
            operation == 110 || operation == 127 || operation == 342 || operation == 343 ||
            operation == 366 || operation == 367 || operation == 372 || operation == 395 ||
            operation == 396 || operation == 512 || operation == 620 || operation == 621 ||
            operation == 635 || operation == 701 || operation == 740 || operation == 741 ||
            operation == 779 || operation in 847..849

    private fun isCryptoOperation(operation: Int): Boolean =
        operation in 760..762 || operation in 765..769 || operation == 772 || operation in 776..778 ||
            operation == 804 || operation in 810..812 || operation in 814..815 || operation == 817

    fun <T> binary(operation: Int, data: ByteArray, argument: Long = 0L, read: Frame.() -> T): T? {
        if (!available || data.size !in 1..MAX_INDEX) return null
        if (operation != 63 && operation != 96 && operation !in 318..319 && operation != 323 &&
            operation !in 340..341 && operation != 567 && operation != 651
        ) return null
        return decode(operation, data, argument, 0, false, read)
    }

    private class PacketTooLarge : RuntimeException()

    // ByteArrayOutputStream normally abandons the old copy after growing.
    // Reserve space for the short trailer following a large ciphertext.
    private class SensitivePacketBuffer(private val limit: Int) : ByteArrayOutputStream(256) {
        private fun grow(size: Int) {
            if (size > limit - count) throw PacketTooLarge()
            if (count + size <= buf.size) return
            val capacity = maxOf(buf.size * 2, count + size + 512).coerceAtMost(limit)
            val old = buf
            buf = old.copyOf(capacity)
            old.fill(0)
        }

        override fun write(value: Int) {
            grow(1)
            super.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            grow(length)
            super.write(bytes, offset, length)
        }

        fun clear() = buf.fill(0)
    }

    class Packet internal constructor(
        private val data: DataOutputStream,
        private val maxBytes: Int = MAX_TEXT,
        private val sensitive: Boolean = false,
    ) {
        private fun reserve(size: Int) {
            if (size > maxBytes - data.size()) throw PacketTooLarge()
        }

        fun int(value: Int) {
            reserve(Int.SIZE_BYTES)
            data.writeInt(value)
        }

        fun flag(value: Boolean) = int(if (value) 1 else 0)

        fun long(value: Long) {
            reserve(Long.SIZE_BYTES)
            data.writeLong(value)
        }

        fun text(value: String) {
            reserve(value.length)
            val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
            try {
                int(bytes.size)
                reserve(bytes.size)
                data.write(bytes)
            } finally {
                if (sensitive) bytes.fill(0)
            }
        }

        fun strings(values: Collection<String>) {
            int(values.size)
            values.forEach(::text)
        }

        fun bytes(value: ByteArray) {
            int(value.size)
            reserve(value.size)
            data.write(value)
        }
    }

    internal fun naturalOrder(names: List<String>): IntArray? {
        if (!available || names.size !in 2..65536) return null
        if (names.sumOf { it.length.toLong() } > MAX_TEXT / 2) return null
        // ART and desktop JVMs differ on Unicode digit classes. Keep the platform
        // comparator for those labels, surrogate pairs and unpaired surrogates.
        if (names.any { s -> s.any { it.isSurrogate() || (it > '9' && it.isDigit()) } }) return null
        val lower = names.map { it.lowercase() }
        val size = names.indices.sumOf { (names[it].length + lower[it].length + 2) * 2 }
        if (size > MAX_TEXT) return null
        val bytes = ByteBuffer.allocate(size)
        val data = bytes.asCharBuffer()
        for (index in names.indices) {
            val name = names[index]
            val key = lower[index]
            if (maxOf(name.length, key.length) > Char.MAX_VALUE.code) return null
            data.put(name.length.toChar()).put(name).put(key.length.toChar()).put(key)
        }
        return decode(5, bytes.array(), 0, 0, false) {
            val seen = BooleanArray(names.size)
            IntArray(names.size) {
                val index = int()
                require(index in names.indices && !seen[index])
                seen[index] = true
                index
            }
        }
    }

    fun <T> catalog(html: String, book: String, read: Frame.() -> T): T? {
        if (!available) return null
        val id = book.toLongOrNull()?.takeIf { it >= 0 && it.toString() == book } ?: return null
        return text(4, html, id, read)
    }

    private fun <T> text(kind: Int, input: String, id: Long, read: Frame.() -> T, maxBytes: Int = MAX_TEXT): T? {
        if (!available || input.length !in 1..maxBytes) return null
        val bytes = try {
            input.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            RavenLog.d("RustParsers", "Invalid Unicode for operation $kind, using Kotlin")
            return null
        }
        if (bytes.size > maxBytes) return null
        return decode(kind, bytes, id, 0, false, read)
    }

    /** One V2 result frame: version, request id, outcome tag, then the length-prefixed body. */
    internal data class ContractFrame(val requestId: Long, val outcome: Int, val body: ByteArray)

    /**
     * Decode a V2 result frame. A truncated or malformed frame is a protocol error, never a
     * silent null that the caller could mistake for "the native core has nothing".
     */
    internal fun decodeResult(frame: ByteArray): ContractFrame? {
        if (frame.size < 20) return null
        val buffer = ByteBuffer.wrap(frame)
        return try {
            val version = buffer.int
            val requestId = buffer.long
            val outcome = buffer.int
            val length = buffer.int
            require(version == CONTRACT_VERSION)
            require(length == buffer.remaining())
            val body = ByteArray(length)
            buffer.get(body)
            ContractFrame(requestId, outcome, body)
        } catch (error: IllegalArgumentException) {
            RavenLog.w("RustParsers", "Invalid V2 result frame", error)
            null
        } catch (error: BufferUnderflowException) {
            RavenLog.w("RustParsers", "Truncated V2 result frame", error)
            null
        }
    }

    /** Decodes a raw frame returned by an in-Rust pipeline (such as op 635) with the shared [Frame] reader. */
    fun <T> decodeFrame(operation: Int, payload: ByteArray, read: Frame.() -> T): T? {
        val frame = Frame(ByteBuffer.wrap(payload))
        val value = try {
            frame.read().also { require(!frame.hasRemaining()) }
        } catch (error: BufferUnderflowException) {
            RavenLog.w("RustParsers", "Truncated parser result", error)
            null
        } catch (error: IllegalArgumentException) {
            RavenLog.w("RustParsers", "Invalid parser result", error)
            null
        } catch (error: CharacterCodingException) {
            RavenLog.w("RustParsers", "Invalid UTF-8 parser result", error)
            null
        }
        if (value == null && operation in 1..899) rejected.getOrPut(operation) { AtomicInteger() }.incrementAndGet()
        return value
    }

    private fun <T> decode(
        kind: Int, bytes: ByteArray, id: Long, limit: Int, ascending: Boolean, read: Frame.() -> T,
    ): T? {
        val payload = try {
            val worker = workerParser
            if (worker == null) parseV1(kind, bytes, id, limit, ascending)
            else worker.apply(bytes, longArrayOf(kind.toLong(), id, limit.toLong(), if (ascending) 1L else 0L))
        } finally {
            if (kind == 636 || kind == 779 || kind in 867..869) bytes.fill(0)
        } ?: run {
            noteLegacyExecution(kind)
            return null
        }
        return try {
            decodeFrame(kind, payload, read)
        } finally {
            if (kind == 765 || kind == 774 || kind == 778 || kind == 813 || kind == 815 || kind in 868..869) payload.fill(0)
        }
    }

    class Frame internal constructor(private val data: ByteBuffer) {
        fun hasRemaining() = data.hasRemaining()
        fun int() = data.int
        fun flag(): Boolean = int().also { require(it in 0..1) } == 1
        fun long() = data.long

        /** Check the minimum encoded row length before allocating a collection. */
        fun count(minRowBytes: Int): Int = int().also {
            require(minRowBytes > 0 && it in 0..(data.remaining() / minRowBytes))
        }

        fun indices(size: Int): IntArray {
            val count = int()
            require(count in 0..size && count <= data.remaining() / Int.SIZE_BYTES)
            return IntArray(count) { int().also { index -> require(index in 0 until size) } }
        }

        fun text(): String {
            val size = int()
            require(size in 0..data.remaining())
            val start = data.position()
            data.position(start + size)
            return String(data.array(), start, size, Charsets.UTF_8)
        }

        /** Read a bounded field in-place. Closing the stream erases its slice of the native reply. */
        fun sensitiveStream(maxBytes: Int): ByteArrayInputStream {
            val size = int()
            require(size in 0..minOf(maxBytes, data.remaining()))
            val start = data.position()
            data.position(start + size)
            val payload = data.array()
            return object : ByteArrayInputStream(payload, start, size) {
                override fun close() = payload.fill(0, start, start + size)
            }
        }

        fun bytes(): ByteArray {
            val size = int()
            require(size in 0..data.remaining())
            val value = ByteArray(size)
            data.get(value)
            return value
        }
    }
}
