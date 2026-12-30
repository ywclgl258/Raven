package com.raven.app

import com.raven.app.core.database.DefaultStartup
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAppStartupTest {
    @get:Rule val directory = TemporaryFolder()

    @Test
    fun contentionSurvivesPreferenceTimeoutAndStartsOnlyOnce() = runTest {
        val library = directory.root.resolve("raven.db")
        val attempts = AtomicInteger()
        var initialized = 0
        val startup = DefaultAppStartup(this, {
            if (attempts.incrementAndGet() <= 22) DefaultStartup.Waiting(500)
            else DefaultStartup.tryAcquire(library)
        }) { initialized++ }
        startup.start()
        startup.start()
        assertEquals(StartupPhase.WAITING, startup.phase.value)
        assertEquals(0, initialized)
        startup.phase.first { it != StartupPhase.WAITING }
        assertTrue(startup.ready)
        startup.start()
        assertEquals(23, attempts.get())
        assertEquals(11_000L, currentTime)
        assertEquals(1, initialized)
        assertFalse(library.exists())
    }

    @Test
    fun malformedLeaseFileRequiresExplicitRetryWithoutTouchingTheLibrary() = runTest {
        val library = directory.root.resolve("raven.db")
        val lock = directory.newFile(".raven-v20.writers.lock")
        lock.writeText("unexpected content")
        var initialized = 0
        val startup = DefaultAppStartup(this, { DefaultStartup.tryAcquire(library) }) { initialized++ }
        startup.start()
        assertEquals(StartupPhase.UNAVAILABLE, startup.phase.value)
        assertEquals(0, initialized)
        assertEquals("unexpected content", lock.readText())
        assertTrue(lock.delete())
        startup.start()
        assertTrue(startup.ready)
        assertEquals(1, initialized)
        assertFalse(library.exists())
    }
}
