package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.log.RavenLog
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the listening socket and accepted connections for one active LAN session. */
internal class LanSyncListener(
    private val dispatcher: CoroutineDispatcher,
    maxConnections: Int = 8,
    private val handshakeTimeoutMs: Long = LanSyncConstants.HANDSHAKE_TIMEOUT_MS,
    allowLoopback: Boolean = false,
    private val openSocket: () -> LanBinding = {
        try {
            LanBinding.bind(LanSyncConstants.DEFAULT_TCP_PORT, allowLoopback, maxConnections, handshakeTimeoutMs)
        } catch (_: IOException) {
            LanBinding.bind(0, allowLoopback, maxConnections, handshakeTimeoutMs)
        }
    },
) {
    private val lock = Any()
    private var generation = 0L
    private var active: Session? = null

    fun isRunning(): Boolean = synchronized(lock) { active?.job?.isActive == true }

    fun listeningPort(): Int = synchronized(lock) { active?.socket?.localPort ?: 0 }

    suspend fun start(
        scope: CoroutineScope,
        onBound: () -> Unit = {},
        onClosed: () -> Unit = {},
        handle: suspend (LanPeer, LanSyncHandshakeDeadline) -> Unit,
    ): Int {
        val (request, previous) = synchronized(lock) {
            ++generation to active.also { active = null }
        }
        previous?.stop()
        var unownedSocket: LanBinding? = null
        try {
            withContext(dispatcher) {
                ensureActive()
                unownedSocket = openSocket()
            }
            val socket = checkNotNull(unownedSocket)
            val session = Session(socket, onClosed)
            val port = socket.localPort
            synchronized(lock) {
                if (generation != request) throw CancellationException("LAN listener startup superseded")
                scope.coroutineContext.ensureActive()
                onBound()
                session.job = scope.launch(dispatcher, start = CoroutineStart.LAZY) { session.accept(handle) }
                active = session
                unownedSocket = null
            }
            session.job.invokeOnCompletion {
                session.closeSockets()
                synchronized(lock) { if (active === session) active = null }
            }
            session.job.start()
            return port
        } finally {
            unownedSocket?.closeQuietly()
        }
    }

    fun stop() {
        val previous = synchronized(lock) {
            generation += 1
            active.also { active = null }
        }
        previous?.stop()
    }

    private inner class Session(val socket: LanBinding, private val onClosed: () -> Unit) {
        private val connections = mutableSetOf<LanPeer>()
        private var closed = false
        lateinit var job: Job

        suspend fun accept(handle: suspend (LanPeer, LanSyncHandshakeDeadline) -> Unit) = coroutineScope {
            try {
                while (isActive) {
                    val client = try {
                        socket.accept() ?: continue
                    } catch (_: IOException) {
                        break
                    }
                    val acceptedAtNanos = System.nanoTime()
                    val registered = synchronized(connections) {
                        !closed && isActive && connections.add(client)
                    }
                    if (!registered) {
                        client.closeQuietly()
                        continue
                    }
                    launch {
                        try {
                            client.useLanConnection(acceptedAtNanos, handshakeTimeoutMs) { deadline ->
                                handle(client, deadline)
                            }
                        } catch (error: IOException) {
                            // A closed or timed-out peer connection ends only this handler.
                            RavenLog.w("LanSyncListener", "LAN peer connection ended unexpectedly", error)
                        }
                    }.invokeOnCompletion {
                        client.closeQuietly()
                        synchronized(connections) { connections.remove(client) }
                    }
                }
            } finally {
                closeSockets()
            }
        }

        fun stop() {
            job.cancel()
            closeSockets()
        }

        fun closeSockets() {
            synchronized(connections) {
                if (closed) return
                closed = true
                socket.closeQuietly()
                connections.forEach { it.closeQuietly() }
                connections.clear()
            }
            onClosed()
        }
    }
}
