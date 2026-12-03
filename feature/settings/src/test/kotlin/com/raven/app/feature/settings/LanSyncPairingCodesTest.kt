package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanSyncErrorCode
import com.raven.app.feature.settings.lansync.LanSyncException
import com.raven.app.feature.settings.lansync.LanSyncPairingCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.SecureRandom

class LanSyncPairingCodesTest {
    @Test
    fun `one reservation can consume a code and the code cannot be reused`() {
        val codes = LanSyncPairingCodes(SecureRandom())
        val owner = Any()
        codes.open(owner)
        val attempt = codes.reserve(owner)
        assertError(LanSyncErrorCode.RATE_LIMITED) { codes.reserve(owner) }
        codes.consume(attempt)
        codes.release(attempt)
        assertEquals("", codes.currentPin())
        assertError(LanSyncErrorCode.PAIRING_CODE_EXPIRED) { codes.reserve(owner) }
        assertError(LanSyncErrorCode.PAIRING_CODE_EXPIRED) { codes.consume(attempt) }
    }

    @Test
    fun `rotation expiration and session close invalidate reserved codes`() {
        var now = 0L
        val codes = LanSyncPairingCodes(SecureRandom()) { now }
        val owner = Any()
        codes.open(owner)
        val old = codes.reserve(owner)
        codes.rotate()
        assertNotEquals(old.code.pin, codes.currentPin())
        assertError(LanSyncErrorCode.PAIRING_CODE_EXPIRED) { codes.consume(old) }
        codes.release(old)

        val expired = codes.reserve(owner)
        now += LanSyncPairingCodes.PIN_VALIDITY_MS
        assertEquals("", codes.currentPin())
        assertError(LanSyncErrorCode.PAIRING_CODE_EXPIRED) { codes.consume(expired) }
        codes.release(expired)
        codes.rotate()
        val stopped = codes.reserve(owner)
        codes.close(owner)
        assertError(LanSyncErrorCode.PAIRING_CODE_EXPIRED) { codes.consume(stopped) }
    }

    @Test
    fun `abandoned attempts spend the rolling budget even across rotation and restart`() {
        var now = 0L
        val codes = LanSyncPairingCodes(SecureRandom()) { now }
        val firstOwner = Any()
        codes.open(firstOwner)
        repeat(LanSyncPairingCodes.MAX_ATTEMPTS) {
            codes.release(codes.reserve(firstOwner))
            codes.rotate()
        }
        codes.close(firstOwner)
        val nextOwner = Any()
        codes.open(nextOwner)
        assertError(LanSyncErrorCode.RATE_LIMITED) { codes.reserve(nextOwner) }
        now += LanSyncPairingCodes.ATTEMPT_WINDOW_MS
        val attempt = codes.reserve(nextOwner)
        codes.consume(attempt)
        codes.release(attempt)
        assertEquals("", codes.currentPin())
    }

    private fun assertError(expected: LanSyncErrorCode, block: () -> Unit) {
        assertEquals(expected, assertThrows(LanSyncException::class.java, block).errorCode)
    }
}
