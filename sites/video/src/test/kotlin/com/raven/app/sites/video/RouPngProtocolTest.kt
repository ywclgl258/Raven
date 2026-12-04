package com.raven.app.sites.video

import kotlin.io.encoding.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouPngProtocolTest {
    @Test
    fun `rou png protocol unwraps deflated and plain roUd chunks and detects media mime`() {
        val m3u8 = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6.0,\nseg0.ts\n#EXT-X-ENDLIST\n".toByteArray(Charsets.UTF_8)
        val wrappedDeflated = RouPngProtocol.wrap(m3u8, deflate = true)
        assertTrue(RouPngProtocol.isWrapped(wrappedDeflated))

        val unwrapped = RouPngProtocol.unwrap(wrappedDeflated)
        assertNotNull(unwrapped)
        assertArrayEquals(m3u8, unwrapped)
        assertEquals("application/vnd.apple.mpegurl", RouPngProtocol.detectContentType(unwrapped!!))

        // Uncompressed flag=0 MPEG-TS segment (sync byte 0x47, length >= 189)
        val tsSegment = ByteArray(376) { idx -> if (idx % 188 == 0) 0x47 else (idx and 0xFF).toByte() }
        val wrappedPlain = RouPngProtocol.wrap(tsSegment, deflate = false)
        val unwrappedTs = RouPngProtocol.unwrap(wrappedPlain)
        assertArrayEquals(tsSegment, unwrappedTs)
        assertEquals("video/mp2t", RouPngProtocol.detectContentType(unwrappedTs!!))

        val hook = RouPngProtocol.transportHook
        val wrappedPrefix = wrappedDeflated.copyOf(hook.responseProbeBytes)
        assertTrue(hook.shouldBufferResponse(wrappedPrefix, contentLength = null))
        assertFalse(hook.shouldBufferResponse(wrappedPrefix.dropLast(1).toByteArray(), contentLength = 1L))
        assertFalse(hook.shouldBufferResponse(ByteArray(hook.responseProbeBytes), contentLength = 1L))

        // Transport hook checks
        assertTrue(RouPngProtocol.transportHook.isHlsUrl("https://rou.video/api/hls/abc123"))
        assertTrue(RouPngProtocol.transportHook.requiresFullResponseUnwrap("https://rn221.xyz/seg.png"))
        val hookResult = RouPngProtocol.transportHook.unwrapMediaBytes("https://rn221.xyz/seg.png", wrappedDeflated)
        assertEquals("application/vnd.apple.mpegurl", hookResult?.contentType)

        // Plain non-PNG bytes return null
        assertNull(RouPngProtocol.unwrap("plain text".toByteArray()))
    }

    @Test
    fun `rou png protocol decodes ev payload from ssr html`() {
        val original = """{"videoUrl":"/api/hls/demo123","thumbVTTUrl":"/vtt/demo123.vtt"}"""
        val keyOffset = 7
        val shifted = ByteArray(original.length) { i -> ((original[i].code + keyOffset) and 0xFF).toByte() }
        val b64 = Base64.encode(shifted)
        val html = """<script>window.x = {ev:${'$'}R[12]={d:"$b64",k:$keyOffset}};</script>"""

        val extracted = RouPngProtocol.extractEvFromHtml(html)
        assertNotNull(extracted)
        assertEquals(b64, extracted!!.first)
        assertEquals(keyOffset, extracted.second)
        assertEquals(original, RouPngProtocol.decodeEv(extracted.first, extracted.second))
    }

    @Test
    fun `rou png protocol decodeEv handles byte wrap-around and UTF-8 text and detects BOM m3u8 and 188-byte TS`() {
        val utf8Payload = """{"title":"测试\u0000\u0001","url":"/api/hls/demo"}"""
        val keyOffset = 200
        val rawUtf8 = utf8Payload.toByteArray(Charsets.UTF_8)
        val shifted = ByteArray(rawUtf8.size) { i -> (((rawUtf8[i].toInt() and 0xFF) + keyOffset) and 0xFF).toByteByteMask() }
        assertEquals(utf8Payload, RouPngProtocol.decodeEv(Base64.encode(shifted), keyOffset))

        val bomM3u8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "#EXTM3U\n#EXT-X-ENDLIST\n".toByteArray(Charsets.UTF_8)
        assertEquals("application/vnd.apple.mpegurl", RouPngProtocol.detectContentType(bomM3u8))

        val singleTsPacket = ByteArray(188) { idx -> if (idx == 0) 0x47 else 0x11 }
        assertEquals("video/mp2t", RouPngProtocol.detectContentType(singleTsPacket))
    }

    private fun Int.toByteByteMask(): Byte = (this and 0xFF).toByte()
}
