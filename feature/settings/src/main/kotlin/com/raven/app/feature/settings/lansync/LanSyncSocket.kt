package com.raven.app.feature.settings.lansync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

internal class LanSyncHandshakeDeadline(startNanos: Long, timeoutMs: Long) {
    private enum class Phase { HANDSHAKE, AUTHENTICATED, EXPIRED }

    private val phase = AtomicReference(Phase.HANDSHAKE)
    private val deadlineNanos = startNanos + timeoutMs * 1_000_000L
    private fun remainingNanos(): Long = deadlineNanos - System.nanoTime()

    fun check() {
        if (remainingNanos() <= 0 || phase.get() == Phase.EXPIRED) throw timeout()
    }

    fun finish() {
        check()
        if (!phase.compareAndSet(Phase.HANDSHAKE, Phase.AUTHENTICATED)) throw timeout()
        check()
    }

    suspend fun closeIfExpired(socket: Socket) {
        var remaining = remainingNanos()
        while (remaining > 0) {
            delay((remaining + 999_999L) / 1_000_000L)
            remaining = remainingNanos()
        }
        if (phase.compareAndSet(Phase.HANDSHAKE, Phase.EXPIRED)) socket.closeQuietly()
    }

    fun translate(error: IOException): IOException =
        if (phase.get() == Phase.EXPIRED) timeout(error) else error

    private fun timeout(cause: IOException? = null) =
        LanSyncException(LanSyncErrorCode.HANDSHAKE_TIMEOUT, "局域网同步握手超时，请重试", cause)
}

/** Closing the socket interrupts blocking reads and writes on expiry or owner cancellation. */
internal suspend fun <T> Socket.useLanConnection(
    startNanos: Long = System.nanoTime(),
    timeoutMs: Long = LanSyncConstants.HANDSHAKE_TIMEOUT_MS,
    block: suspend (LanSyncHandshakeDeadline) -> T,
): T = use { socket ->
    coroutineScope {
        val deadline = LanSyncHandshakeDeadline(startNanos, timeoutMs)
        val guard = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try {
                deadline.closeIfExpired(socket)
                awaitCancellation()
            } finally {
                socket.closeQuietly()
            }
        }
        try {
            deadline.check()
            block(deadline)
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            throw deadline.translate(failure)
        } finally {
            guard.cancel()
        }
    }
}

internal fun Closeable.closeQuietly() {
    runCatching { close() }
}
