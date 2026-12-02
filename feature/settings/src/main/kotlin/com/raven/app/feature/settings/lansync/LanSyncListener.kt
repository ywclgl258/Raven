package com.raven.app.feature.settings.lansync

import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the listening socket and accepted connections for one active LAN session. */
internal class LanSyncListener(
    private val dispatcher: CoroutineDispatcher,
    private val openSocket: () -> ServerSocket = ::openListener,
) {
    private val lock = Any()
    private var generation = 0L
    private var active: Session? = null

    fun isRunning(): Boolean = synchronized(lock) { active?.job?.isActive == true }

    fun listeningPort(): Int = synchronized(lock) { active?.socket?.localPort ?: 0 }

    suspend fun start(scope: CoroutineScope, handle: suspend (Socket) -> Unit): Int {
        val (request, previous) = synchronized(lock) {
            ++generation to active.also { active = null }
        }
        previous?.stop()
        var unownedSocket: ServerSocket? = null
        try {
            withContext(dispatcher) {
                ensureActive()
                unownedSocket = openSocket()
            }
            val socket = checkNotNull(unownedSocket)
            val session = Session(socket)
            val port = socket.localPort
            synchronized(lock) {
                if (generation != request) throw CancellationException("LAN listener startup superseded")
                scope.coroutineContext.ensureActive()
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

    private class Session(val socket: ServerSocket) {
        private val connections = mutableSetOf<Socket>()
        lateinit var job: Job

        suspend fun accept(handle: suspend (Socket) -> Unit) = coroutineScope {
            try {
                while (isActive) {
                    val client = try {
                        socket.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: IOException) {
                        break
                    }
                    val registered = synchronized(connections) {
                        !socket.isClosed && isActive && connections.add(client)
                    }
                    if (!registered) {
                        client.closeQuietly()
                        break
                    }
                    launch {
                        try {
                            handle(client)
                        } catch (failure: IOException) {
                            if (currentCoroutineContext().isActive) throw failure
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

        fun closeSockets() = synchronized(connections) {
            socket.closeQuietly()
            connections.forEach { it.closeQuietly() }
            connections.clear()
        }
    }
}

private fun openListener(): ServerSocket = try {
    bindListener(LanSyncConstants.DEFAULT_TCP_PORT)
} catch (_: IOException) {
    bindListener(0)
}

private fun bindListener(port: Int): ServerSocket {
    val socket = ServerSocket()
    try {
        socket.reuseAddress = true
        // An owner that cancels without explicitly calling stop still wakes a blocked accept.
        socket.soTimeout = 1_000
        socket.bind(InetSocketAddress(port))
        return socket
    } catch (failure: Throwable) {
        socket.closeQuietly()
        throw failure
    }
}

private fun Closeable.closeQuietly() {
    runCatching { close() }
}
