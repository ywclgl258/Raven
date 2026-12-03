package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanSyncListener
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LanSyncListenerTest {
    @Test
    fun `cancelling the startup caller after bind closes the socket before ownership is transferred`() = runTest {
        val socket = ServerSocket(0)
        lateinit var startup: Job
        val listener = LanSyncListener(StandardTestDispatcher(testScheduler, name = "bind")) {
            startup.cancel()
            socket
        }
        try {
            startup = launch { listener.start(backgroundScope) { _, _ -> error("Unexpected connection") } }
            startup.join()
            assertTrue(startup.isCancelled)
            assertTrue(socket.isClosed)
            assertFalse(listener.isRunning())
            assertEquals(0, listener.listeningPort())
        } finally {
            listener.stop()
            socket.close()
        }
    }

    @Test
    fun `stopping during startup prevents bound socket from becoming the active listener`() = runTest {
        val socket = ServerSocket(0)
        lateinit var listener: LanSyncListener
        listener = LanSyncListener(StandardTestDispatcher(testScheduler, name = "bind")) {
            listener.stop()
            socket
        }
        try {
            val startup = launch { listener.start(backgroundScope) { _, _ -> error("Unexpected connection") } }
            startup.join()
            assertTrue(startup.isCancelled)
            assertTrue(socket.isClosed)
            assertFalse(listener.isRunning())
            assertEquals(0, listener.listeningPort())
        } finally {
            listener.stop()
            socket.close()
        }
    }

    @Test
    fun `a stalled handshake is capped and closed by a deadline`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val bound = ServerSocket(0).apply { soTimeout = 100 }
        val listener = LanSyncListener(Dispatchers.IO, maxConnections = 1, handshakeTimeoutMs = 2_000) { bound }
        val firstAccepted = CompletableDeferred<Unit>()
        val handled = AtomicInteger()
        try {
            val port = listener.start(scope) { socket, _ ->
                handled.incrementAndGet()
                firstAccepted.complete(Unit)
                socket.getInputStream().read()
            }
            Socket("127.0.0.1", port).use { first ->
                first.soTimeout = 4_000
                withTimeout(1_500) { firstAccepted.await() }
                Socket("127.0.0.1", port).use { second ->
                    second.soTimeout = 1_000
                    assertEquals(-1, second.getInputStream().read())
                }
                assertEquals(1, handled.get())
                assertEquals(-1, first.getInputStream().read())
            }
            assertTrue(listener.isRunning())
        } finally {
            listener.stop()
            scope.cancel()
        }
    }
}
