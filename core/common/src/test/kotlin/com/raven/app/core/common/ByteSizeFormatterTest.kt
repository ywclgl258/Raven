package com.raven.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ByteSizeFormatterTest {
    @Test
    fun formatsZeroNegativeAndRawBytes() {
        assertEquals("0 B", formatByteSize(-10L))
        assertEquals("0 B", formatByteSize(0L))
        assertEquals("1 B", formatByteSize(1L))
        assertEquals("512 B", formatByteSize(512L))
        assertEquals("1023 B", formatByteSize(1_023L))
    }

    @Test
    fun formatsScaledUnitsWithHalfUpRoundingAndRollover() {
        assertEquals("1 KB", formatByteSize(1_024L))
        assertEquals("1.5 KB", formatByteSize(1_536L))
        assertEquals("100 KB", formatByteSize(100L * 1_024L))
        assertEquals("100 KB", formatByteSize((99.96 * 1_024.0).toLong()))
        assertEquals("1 MB", formatByteSize(1_024L * 1_024L - 1L))
        assertEquals("2.4 GB", formatByteSize((2.4 * 1_024.0 * 1_024.0 * 1_024.0).toLong()))
        assertEquals("1 TB", formatByteSize(1L shl 40))
        assertEquals("1 PB", formatByteSize(1L shl 50))
        assertEquals("8192 PB", formatByteSize(Long.MAX_VALUE))
    }
}
