package com.raven.app

import android.app.Application
import android.os.Bundle
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Covers the acceptance path for pending launch actions across process death: inline and spilled
 * bundles, checkpoint retention, merge on re-delivery, and the saved-state copy that must never
 * resurrect a rejected action.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PendingHostStateStorageTest {
    private lateinit var cacheDir: File
    private lateinit var storage: PendingHostStateStorage

    @Before
    fun setUp() {
        val app: Application = RuntimeEnvironment.getApplication()
        cacheDir = File(app.cacheDir, "pending-host-test").apply { mkdirs() }
        storage = PendingHostStateStorage(cacheDir, SoftwareAesGcmVaultCipher())
    }

    @Test
    fun emptyStatesRoundTripToNothing() {
        assertNull(storage.read(null))
        assertNull(storage.read(Bundle()))
        assertTrue(requireNotNull(storage.prepare(PendingHostState())).isEmpty)
        assertNull(storage.restoreCheckpoints(null, null))
    }

    @Test
    fun smallRecordsStayInlineAndLargeRecordsSpillUnderATicket() {
        val state = PendingHostState(RavenRoute.Downloads(), "https://example.org/private", openActiveAudio = true)

        val inline = requireNotNull(storage.prepare(state))
        assertTrue(inline.containsKey(PendingHostStateStorage.STATE_INLINE))
        assertFalse(inline.containsKey(PendingHostStateStorage.STATE_FILE))
        assertEquals(state, storage.read(inline))

        val ticket = PendingHostStateStorage.newTicket(state.pendingMask)
        val spilled = requireNotNull(storage.prepare(state, ticket))
        assertEquals(ticket.getString(PendingHostStateStorage.STATE_FILE), spilled.getString(PendingHostStateStorage.STATE_FILE))
        assertEquals(state, storage.read(spilled))
        assertTrue(cacheDir.listFiles()?.isNotEmpty() == true)

        storage.retainCheckpoints(ticket)
        assertNotNull(storage.read(spilled))

        storage.retainCheckpoints()
        assertNull(storage.read(spilled))
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun unknownFileIdsAndForeignBundlesDecodeToNothing() {
        val forged = Bundle().apply { putString(PendingHostStateStorage.STATE_FILE, "not-a-uuid") }

        assertNull(storage.read(forged))
        assertNull(storage.read(Bundle().apply { putByteArray(PendingHostStateStorage.STATE_INLINE, byteArrayOf(1, 2, 3)) }))
    }

    @Test
    fun restoreCheckpointsPrefersTheIncomingTicketAndMergesLayers() {
        val saved = requireNotNull(storage.prepare(PendingHostState(route = RavenRoute.Downloads())))
        val incoming = requireNotNull(storage.prepare(PendingHostState(sharedText = "https://example.org/work")))

        val fromSaved = requireNotNull(storage.restoreCheckpoints(saved, null))
        assertEquals(RavenRoute.Downloads(), fromSaved.state.route)
        assertFalse(fromSaved.includedTicket)

        val fromTicket = requireNotNull(storage.restoreCheckpoints(null, incoming))
        assertEquals("https://example.org/work", fromTicket.state.sharedText)
        assertTrue(fromTicket.includedTicket)

        val merged = requireNotNull(storage.restoreCheckpoints(saved, incoming))
        assertEquals(RavenRoute.Downloads(), merged.state.route)
        assertEquals("https://example.org/work", merged.state.sharedText)
        assertTrue(merged.includedTicket)
    }

    @Test
    fun savedStateCopyKeepsOnlyAcceptedPendingFields() {
        val outState = Bundle()
        val prepared = requireNotNull(storage.prepare(PendingHostState(route = RavenRoute.Favorites())))

        PendingHostStateStorage.writeSavedState(outState, prepared, pendingMask = 0)
        assertTrue(outState.isEmpty)

        PendingHostStateStorage.writeSavedState(outState, prepared, pendingMask = 1)
        assertTrue(outState.containsKey(PendingHostStateStorage.STATE_INLINE))

        assertNull(PendingHostStateStorage.copySavedState(null))
        assertNull(PendingHostStateStorage.copySavedState(Bundle()))
        assertEquals(
            PendingHostState(route = RavenRoute.Favorites()),
            storage.read(PendingHostStateStorage.copySavedState(outState)),
        )
    }
}
