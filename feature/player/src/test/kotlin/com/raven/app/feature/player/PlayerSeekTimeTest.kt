package com.raven.app.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSeekTimeTest {
    @Test
    fun missingUnitsAreZeroButAnEmptyJumpIsNotARewind() {
        assertNull(seekTimeMillis("", "", "", 60_000))
        assertEquals(0L, seekTimeMillis("", "", "0", 60_000))
        assertEquals(5_000L, seekTimeMillis("", "", "05", 60_000))
        assertEquals(3_662_000L, seekTimeMillis("1", "1", "2", 4_000_000))
    }

    @Test
    fun invalidUnitsAndEndOfStreamAreRejected() {
        assertNull(seekTimeMillis("", "60", "", 7_200_000))
        assertNull(seekTimeMillis("", "01", "60", 300_000))
        assertNull(seekTimeMillis("", "01", "30", 90_000))
        assertNull(seekTimeMillis("-1", "00", "01", 90_000))
        assertNull(seekTimeMillis("", "abc", "01", 90_000))
        assertNull(seekTimeMillis("", "00", "00", 0))
    }
}
