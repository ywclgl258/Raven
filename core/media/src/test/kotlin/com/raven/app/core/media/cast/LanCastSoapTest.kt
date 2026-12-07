package com.raven.app.core.media.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanCastSoapTest {
    @Test fun buildsPauseSeekAndPositionActions() {
        assertTrue(LanCastSoap.pause().contains("<u:Pause"))
        val seek = LanCastSoap.seek(3_725_000L)
        assertTrue(seek.contains("<u:Seek"))
        assertTrue(seek.contains("<Target>01:02:05</Target>"))
        assertTrue(LanCastSoap.getPositionInfo().contains("<u:GetPositionInfo"))
    }

    @Test fun parsesPositionAndDurationFromGetPositionInfo() {
        val xml = """
            <s:Envelope><s:Body><u:GetPositionInfoResponse>
              <TrackDuration>00:12:34</TrackDuration>
              <RelTime>00:01:02</RelTime>
            </u:GetPositionInfoResponse></s:Body></s:Envelope>
        """.trimIndent()
        assertEquals(62_000L, LanCastSoap.parsePositionMs(xml))
        assertEquals(754_000L, LanCastSoap.parseDurationMs(xml))
    }

    @Test fun rejectsMissingOrMalformedTimes() {
        assertNull(LanCastSoap.parsePositionMs("<xml/>"))
        assertNull(LanCastSoap.parsePositionMs("<RelTime>NOT_IMPLEMENTED</RelTime>"))
        assertNull(LanCastSoap.parseDurationMs("<TrackDuration></TrackDuration>"))
    }

    @Test fun volumeIsClampedAndEscaped() {
        assertTrue(LanCastSoap.setVolume(150).contains("<DesiredVolume>100</DesiredVolume>"))
        assertTrue(LanCastSoap.setVolume(-5).contains("<DesiredVolume>0</DesiredVolume>"))
    }
}
