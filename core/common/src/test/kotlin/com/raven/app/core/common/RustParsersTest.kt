package com.raven.app.core.common

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RustParsersTest {
    @Test
    fun invalidIndexFramesNeverSelectAnUnrelatedRecord() {
        fun frame(vararg ints: Int): RustParsers.Frame {
            val data = ByteBuffer.allocate(ints.size * Int.SIZE_BYTES)
            ints.forEach { data.putInt(it) }
            data.rewind()
            return RustParsers.Frame(data)
        }
        assertThrows(IllegalArgumentException::class.java) { frame(2, 0).indices(2) }
        assertThrows(IllegalArgumentException::class.java) { frame(1, -1).indices(2) }
        assertThrows(IllegalArgumentException::class.java) { frame(1, 2).indices(2) }
        assertThrows(IllegalArgumentException::class.java) { frame(Int.MAX_VALUE).text() }
    }

    @Test
    fun countsFailedDecodingSeparatelyFromMissingNativeResults() {
        if (!RustParsers.available) return
        fun count() = RustParsers.rejectedFrames()[12] ?: 0
        val before = count()
        assertNull(RustParsers.request(12, { int(1) }) { int() })
        assertEquals(before, count())
        assertNull(RustParsers.request(12, { int(1); strings(listOf("x")) }) { int() })
        assertEquals(before + 1, count())
        assertEquals(listOf(0), RustParsers.request(12, { int(1); strings(listOf("x")) }) { indices(1).toList() })
        assertEquals(before + 1, count())
    }

    @Test
    fun rejectedBatchesAndInvalidUnicodeDoNotDisableTheNextCall() {
        val enabled = RustParsers.available
        val invalid = "\uD800"
        assertNull(RustParsers.parseText(11, invalid) { text() })
        assertNull(RustParsers.request(12, { text(invalid) }) { int() })
        assertNull(RustParsers.request(12, { text("x".repeat(2 shl 20)) }) { int() })
        assertNull(RustParsers.request(12, { int(1) }) { int() })
        assertNull(RustParsers.parseText(11, "Title") { long() })
        assertNull(RustParsers.parseText(11, "Title") { int() })
        val result = RustParsers.request(12, {
            int(2)
            strings(listOf("a", "b", "c"))
            strings(listOf("c", "a", "d"))
        }) { indices(6).toList() }
        assertEquals(if (enabled) listOf(0, 3, 1, 5) else null, result)
        assertEquals(enabled, RustParsers.available)
    }
}
