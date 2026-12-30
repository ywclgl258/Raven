package com.raven.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.AppSettings
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-side native boundary checks against the packaged `libraven_core.so`.
 *
 * Mirrors the JVM contract suite on the host process' actual library and proves that a stale
 * result, a replayed write, a broken frame and a legacy fallback are reported as typed outcomes
 * on device instead of silently reaching Kotlin.
 */
@RunWith(AndroidJUnit4::class)
class NativeBoundaryAndroidTest {
    /** One name in the length-prefixed big-endian UTF-16 layout the natural order expects. */
    private fun naturalInput(): ByteArray {
        val input = ByteArrayOutputStream()
        for (text in listOf("a", "a")) {
            val chars = text.toCharArray()
            input.write((chars.size ushr 8) and 0xFF)
            input.write(chars.size and 0xFF)
            for (ch in chars) {
                input.write((ch.code ushr 8) and 0xFF)
                input.write(ch.code and 0xFF)
            }
        }
        return input.toByteArray()
    }

    private fun telemetryRow(operation: Int): RustContract.OperationStats =
        RustContract.telemetry()?.operations?.get(operation)
            ?: RustContract.OperationStats(0, 0, 0, 0, 0, 0, 0, 0, 0)

    @Test
    fun handshakeAndVersionMatchNativeCore() {
        RustParsers.loadOrThrow()
        assertTrue(RustParsers.available)
        assertEquals(RustParsers.CONTRACT_VERSION, RustContract.version())
        assertTrue(RustContract.handshake())
    }

    @Test
    fun specialSiteReadsUseThePackagedHostPolicy() {
        RustParsers.loadOrThrow()
        fun route(event: String, vararg facts: Boolean) = RustParsers.request(874, {
            text(event)
            facts.forEach { flag(it) }
        }) { text() }

        assertEquals("HOST", route("TYPED_HOME", true))
        assertEquals("START", route("TYPED_HOME", false))
        assertEquals("HOST", route("HOME_UPDATES", true, true, false, false, false, false, false))
        assertEquals("START", route("HOME_UPDATES", false, true))
        for (entry in listOf("FEED", "GALLERY", "CHAPTER")) {
            assertEquals("HOST", route(entry, true, true))
            assertEquals("START", route(entry, true, false))
        }
    }

    @Test
    fun backgroundUpdatesUsePackagedNotificationPolicy() {
        RustParsers.loadOrThrow()
        val settings = AppSettings(updateNotificationsEnabled = true)
        with(RavenUpdateNotifications) {
            assertFalse(shouldReadSettings(0, 0))
            assertTrue(shouldReadSettings(0, 1))
            assertEquals(UpdateVisibility.SKIP, visibility(settings.copy(updateNotificationsEnabled = false)))
            assertEquals(UpdateVisibility.NORMAL, visibility(settings))
            assertEquals(UpdateVisibility.REDACTED, visibility(settings.copy(incognitoMode = true)))
            assertEquals(UpdateVisibility.SKIP, finalVisibility(0, false, false))
            assertEquals(UpdateVisibility.NORMAL, finalVisibility(3, false, false))
            assertEquals(UpdateVisibility.REDACTED, finalVisibility(3, true, false))
            assertEquals(UpdateVisibility.REDACTED, finalVisibility(3, false, true))
        }
    }

    @Test
    fun staleResultIsDiscardedOnDevice() {
        RustParsers.loadOrThrow()
        val operation = 5
        val sessionEpoch = 2_600_001L
        val routeEpoch = 2_600_001L
        assertTrue(RustContract.moveToEpochs(sessionEpoch, routeEpoch))
        val before = telemetryRow(operation)
        val stale = RustContract.Request(
            requestId = 2_600_003L,
            operation = operation,
            sessionEpoch = sessionEpoch - 1L,
            routeEpoch = routeEpoch,
            data = naturalInput(),
        )
        val staleResponse = RustContract.dispatch(stale)
        assertEquals(stale.requestId, staleResponse.requestId)
        assertEquals(RustContract.Outcome.Cancelled, staleResponse.outcome)
        val afterStale = telemetryRow(operation)
        assertTrue("the stale request must be counted", afterStale.dispatched > before.dispatched)
        assertTrue("the stale request must be counted as stale", afterStale.stale > before.stale)
        assertEquals("a stale result must never be delivered", before.delivered, afterStale.delivered)
        assertEquals("a stale result must not apply a write", before.writeApplied, afterStale.writeApplied)

        // The current generation still delivers, so the discard is driven by the epoch alone.
        val fresh = RustContract.Request(
            requestId = 2_600_004L,
            operation = operation,
            sessionEpoch = sessionEpoch,
            routeEpoch = routeEpoch,
            data = naturalInput(),
        )
        val freshResponse = RustContract.dispatch(fresh)
        assertEquals(fresh.requestId, freshResponse.requestId)
        val freshOutcome = freshResponse.outcome
        assertTrue("the current generation must deliver: $freshOutcome", freshOutcome is RustContract.Outcome.Ok)
        assertTrue((freshOutcome as RustContract.Outcome.Ok).body.isNotEmpty())
        val afterFresh = telemetryRow(operation)
        assertTrue("the delivered result must be counted", afterFresh.delivered > afterStale.delivered)
        assertEquals("a delivered result is not stale", afterStale.stale, afterFresh.stale)
    }

    @Test
    fun writeIsNotReplayedAcrossJournalReopen() {
        RustParsers.loadOrThrow()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "native-boundary-write-journal")
        val journal = File(dir, "applied-keys.txt")
        try {
            dir.deleteRecursively()
            val key = "favorite:boundary:42"
            val operation = 5
            val sessionEpoch = 2_600_101L
            val routeEpoch = 2_600_101L
            assertTrue(RustContract.openWriteJournal(journal.absolutePath))
            assertTrue(RustContract.moveToEpochs(sessionEpoch, routeEpoch))

            val before = telemetryRow(operation)
            val first = RustContract.dispatch(
                RustContract.Request(
                    requestId = 2_600_101L,
                    operation = operation,
                    sessionEpoch = sessionEpoch,
                    routeEpoch = routeEpoch,
                    data = naturalInput(),
                    idempotencyKey = key,
                ),
            )
            assertEquals(2_600_101L, first.requestId)
            val firstOutcome = first.outcome
            assertTrue("the first write must apply: $firstOutcome", firstOutcome is RustContract.Outcome.Ok)
            assertTrue(
                "the applied write must return a body",
                (firstOutcome as RustContract.Outcome.Ok).body.isNotEmpty(),
            )
            val afterFirst = telemetryRow(operation)
            assertEquals("the first write must be recorded as applied", before.writeApplied + 1L, afterFirst.writeApplied)
            assertEquals("the first write must not be refused", before.writeRefused, afterFirst.writeRefused)

            // Reopen the journal from disk: this drops the in-memory key set and keeps only what
            // was durably written, so the refusal below proves persistence across a reopen.
            assertTrue(RustContract.openWriteJournal(journal.absolutePath))
            val replay = RustContract.dispatch(
                RustContract.Request(
                    requestId = 2_600_102L,
                    operation = operation,
                    sessionEpoch = sessionEpoch,
                    routeEpoch = routeEpoch,
                    data = naturalInput(),
                    idempotencyKey = key,
                ),
            )
            assertEquals(2_600_102L, replay.requestId)
            assertEquals("a replayed write must still be refused", RustContract.Outcome.Empty, replay.outcome)
            val afterReplay = telemetryRow(operation)
            assertEquals("a replayed write must not apply twice", afterFirst.writeApplied, afterReplay.writeApplied)
            assertEquals("the refusal must be counted", afterFirst.writeRefused + 1L, afterReplay.writeRefused)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun badFrameAndUnsupportedOperationReturnTypedOutcomes() {
        RustParsers.loadOrThrow()
        val sessionEpoch = 2_600_201L
        val routeEpoch = 2_600_201L
        assertTrue(RustContract.moveToEpochs(sessionEpoch, routeEpoch))

        val badRequestId = RustContract.dispatch(
            RustContract.Request(
                requestId = 0L,
                operation = 5,
                sessionEpoch = sessionEpoch,
                routeEpoch = routeEpoch,
            ),
        )
        assertEquals(0L, badRequestId.requestId)
        assertEquals(RustContract.Outcome.ProtocolError, badRequestId.outcome)

        val badOperation = RustContract.dispatch(
            RustContract.Request(
                requestId = 2_600_201L,
                operation = -1,
                sessionEpoch = sessionEpoch,
                routeEpoch = routeEpoch,
            ),
        )
        assertEquals(2_600_201L, badOperation.requestId)
        assertEquals(RustContract.Outcome.ProtocolError, badOperation.outcome)

        val unsupported = RustContract.dispatch(
            RustContract.Request(
                requestId = 2_600_202L,
                operation = 999_999,
                sessionEpoch = sessionEpoch,
                routeEpoch = routeEpoch,
            ),
        )
        assertEquals(2_600_202L, unsupported.requestId)
        assertEquals(RustContract.Outcome.Unsupported, unsupported.outcome)
    }

    @Test
    fun legacyForbiddenFlagTracksAndResetsCleanly() {
        RustParsers.loadOrThrow()
        val sessionEpoch = 2_600_301L
        val routeEpoch = 2_600_301L
        assertTrue(RustContract.moveToEpochs(sessionEpoch, routeEpoch))
        RustContract.resetTelemetry()
        val legacyBefore = RustContract.legacyCounts()
        RustContract.setLegacyForbidden(true)
        try {
            assertTrue(RustContract.legacyViolation())
            // An unknown operation makes the native core return nothing, so Kotlin would take
            // over. With the mode armed that must throw instead of silently running old code.
            var threw = false
            try {
                RustParsers.request(999_999, { int(1) }) { int() }
            } catch (error: IllegalStateException) {
                threw = true
            }
            assertTrue("legacy execution must fail while the mode is armed", threw)
            val legacyAfter = RustContract.legacyCounts()
            assertTrue(
                "the legacy execution must be counted",
                (legacyAfter[999_999] ?: 0L) > (legacyBefore[999_999] ?: 0L),
            )

            // Native dispatch still succeeds while the legacy path is forbidden.
            val response = RustContract.dispatch(
                RustContract.Request(
                    requestId = 2_600_301L,
                    operation = 5,
                    sessionEpoch = sessionEpoch,
                    routeEpoch = routeEpoch,
                    data = naturalInput(),
                ),
            )
            assertTrue(
                "native dispatch must work while legacy is forbidden",
                response.outcome is RustContract.Outcome.Ok,
            )

            val beforeReset = checkNotNull(RustContract.telemetry())
            assertTrue("dispatch must be counted before the reset", beforeReset.dispatched > 0L)
            RustContract.resetTelemetry()
            val afterReset = checkNotNull(RustContract.telemetry())
            assertEquals(0L, afterReset.dispatched)
            assertEquals(0L, afterReset.elapsedNanos)
            assertTrue("all telemetry rows must be cleared", afterReset.operations.isEmpty())
            assertTrue("resetting telemetry must not disarm the legacy guard", RustContract.legacyViolation())
        } finally {
            RustContract.setLegacyForbidden(false)
        }
        assertFalse("the legacy guard must be disarmed after the test", RustContract.legacyViolation())
    }
}
