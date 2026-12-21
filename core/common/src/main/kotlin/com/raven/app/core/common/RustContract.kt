package com.raven.app.core.common

import java.nio.ByteBuffer

/**
 * The versioned dispatch contract between the Kotlin host and the native core.
 *
 * V1 frames stay untouched. V2 adds a version handshake, typed outcomes and cancellation so
 * that a stale result, a refused write or a broken frame can never be mistaken for
 * "the native core had nothing to say", which is what used to trigger a silent Kotlin fallback.
 */
object RustContract {
    /** One V2 request. The operation number keeps its historical V1 meaning. */
    data class Request(
        val requestId: Long,
        val operation: Int,
        val sessionEpoch: Long,
        val routeEpoch: Long,
        val argument: Long = 0L,
        val limit: Int = 0,
        val ascending: Boolean = false,
        val data: ByteArray = ByteArray(0),
        /** Optional idempotency key. A write repeated with the same key is not applied twice. */
        val idempotencyKey: String? = null,
    )

    /** The outcome of one request. Every request ends in exactly one of these. */
    sealed interface Outcome {
        data class Ok(val body: ByteArray) : Outcome
        data object Empty : Outcome
        data object Unsupported : Outcome
        data object AuthRequired : Outcome
        data object Challenge : Outcome
        data object Cancelled : Outcome
        data object Timeout : Outcome
        data object NetworkError : Outcome
        data object ParseError : Outcome
        data object StorageError : Outcome
        data object ProtocolError : Outcome
    }

    /** A finished request: which request it belongs to and how it ended. */
    data class Response(val requestId: Long, val outcome: Outcome)

    /** The native core refused to speak V2. No request may be sent. */
    data object AbiMismatch : Outcome

    private const val MAX_BODY = 16 shl 20

    /** The contract version the native core speaks, or null when the native core is absent. */
    fun version(): Int? = RustParsers.contractVersion()

    /** True when both sides speak the same contract version. */
    fun handshake(): Boolean = version() == RustParsers.CONTRACT_VERSION

    /**
     * Open the durable write journal. Writes repeated with the same idempotency key are
     * refused after a restart as well as inside one process.
     */
    fun openWriteJournal(path: String): Boolean = RustParsers.openWriteJournal(path)

    /**
     * Move the native core to a new session and route generation. Results still in flight
     * from an older generation are discarded when they arrive.
     */
    fun moveToEpochs(sessionEpoch: Long, routeEpoch: Long): Boolean =
        RustParsers.moveToEpochs(sessionEpoch, routeEpoch)

    /** Run one request. The caller learns the exact outcome instead of guessing from null. */
    fun dispatch(request: Request): Response {
        // A request the native core would reject is reported here, not sent as a broken frame.
        if (request.requestId <= 0L || request.operation <= 0) {
            return Response(request.requestId, Outcome.ProtocolError)
        }
        if (!handshake()) {
            return Response(request.requestId, AbiMismatch)
        }
        val frame = RustParsers.dispatchFrame(encode(request)) ?: return Response(request.requestId, AbiMismatch)
        val decoded = RustParsers.decodeResult(frame) ?: return Response(request.requestId, Outcome.ProtocolError)
        return Response(decoded.requestId, toOutcome(decoded.outcome, decoded.body))
    }

    /** Cancel one in-flight request. Returns false when it already finished. */
    fun cancel(requestId: Long): Boolean = RustParsers.cancelFrame(requestId) ?: false

    /**
     * Encode one request frame: version, ids, then the length-prefixed payload.
     * The payload holds the argument, the limit, the flags, the optional idempotency key
     * and the operation data.
     */
    internal fun encode(request: Request): ByteArray {
        val key = request.idempotencyKey?.encodeToByteArray() ?: ByteArray(0)
        val flags = (if (request.ascending) 1 else 0) or (if (request.idempotencyKey != null) 2 else 0)
        val payloadSize = 8 + 4 + 4 + 4 + key.size + request.data.size
        val frame = ByteBuffer.allocate(4 + 8 + 4 + 8 + 8 + 4 + payloadSize)
        frame.putInt(RustParsers.CONTRACT_VERSION)
        frame.putLong(request.requestId)
        frame.putInt(request.operation)
        frame.putLong(request.sessionEpoch)
        frame.putLong(request.routeEpoch)
        frame.putInt(payloadSize)
        frame.putLong(request.argument)
        frame.putInt(request.limit)
        frame.putInt(flags)
        frame.putInt(key.size)
        frame.put(key)
        frame.put(request.data)
        return frame.array()
    }

    private fun toOutcome(tag: Int, body: ByteArray): Outcome = when (tag) {
        0 -> if (body.isEmpty()) Outcome.Empty else Outcome.Ok(body)
        1 -> Outcome.Empty
        2 -> Outcome.Unsupported
        3 -> Outcome.AuthRequired
        4 -> Outcome.Challenge
        5 -> Outcome.Cancelled
        6 -> Outcome.Timeout
        7 -> Outcome.NetworkError
        8 -> Outcome.ParseError
        9 -> Outcome.StorageError
        10 -> Outcome.ProtocolError
        else -> Outcome.ProtocolError
    }
}
