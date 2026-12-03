package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanSyncQrCodec
import com.raven.app.feature.settings.lansync.LanSyncQrPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSyncQrCodecTest {

    @Test
    fun `v2 QR round trips the exact peer identity and one-time code`() {
        val payload = LanSyncQrPayload(
            host = "192.168.1.42",
            port = 45874,
            pin = "482910",
            deviceId = "0123456789abcdef",
        )
        val uri = LanSyncQrCodec.encode(payload)
        assertTrue(uri.startsWith("raven-lan://v2?"))

        val keys = uri.substringAfter('?').split('&').map { it.substringBefore('=') }
        assertEquals(setOf("host", "port", "pin", "id"), keys.toSet())

        val decoded = LanSyncQrCodec.decode(uri)
        assertEquals(payload, decoded)
    }

    @Test
    fun `decode rejects legacy and malformed pairing links`() {
        val valid = "raven-lan://v2?host=192.168.1.10&port=45874&pin=123456&id=0123456789abcdef"
        assertNull(LanSyncQrCodec.decode(valid.replace("://v2", "://v1")))
        assertNull(LanSyncQrCodec.decode(valid.replace("raven-lan://", "https://")))
        assertNull(LanSyncQrCodec.decode(valid.replace("192.168.1.10", "8.8.8.8")))
        assertNull(LanSyncQrCodec.decode(valid.replace("45874", "80")))
        assertNull(LanSyncQrCodec.decode(valid.replace("123456", "1234")))
        assertNull(LanSyncQrCodec.decode(valid.replace("123456", "１２３４５６")))
        assertNull(LanSyncQrCodec.decode(valid.substringBefore("&id=")))
        assertNull(LanSyncQrCodec.decode(valid + "&id=another-device"))
        assertNull(LanSyncQrCodec.decode(valid + "&cookie=abc"))
    }

    @Test
    fun `ZXing offline QR matrix encoding round-trips cleanly through ARGB pixel decoding`() {
        val original = LanSyncQrPayload(
            host = "10.0.0.15",
            port = 45874,
            pin = "739201",
            deviceId = "abcdef0123456789",
        )
        val uri = LanSyncQrCodec.encode(original)
        val matrix = LanSyncQrCodec.encodeToMatrix(uri, preferredSize = 256)
        assertNotNull(matrix)
        matrix!!

        val pixels = IntArray(matrix.size * matrix.size) { index ->
            if (matrix.modules[index]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val decodedUri = LanSyncQrCodec.decodeFromArgbPixels(pixels, matrix.size, matrix.size)
        assertEquals(uri, decodedUri)
        assertEquals(original, LanSyncQrCodec.decode(decodedUri!!))
    }
}
