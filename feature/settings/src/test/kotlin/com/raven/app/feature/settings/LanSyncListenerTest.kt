package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanSyncListener
import java.net.ServerSocket
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
            startup = launch { listener.start(backgroundScope) { error("Unexpected connection") } }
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
            val startup = launch { listener.start(backgroundScope) { error("Unexpected connection") } }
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
}
