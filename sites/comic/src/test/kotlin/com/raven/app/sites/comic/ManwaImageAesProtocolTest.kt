package com.raven.app.sites.comic

import com.raven.app.core.common.MediaCbc
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun ManwaImageAesProtocol.encryptForTest(
    plain: ByteArray,
    aesKey: String = DEFAULT_AES_KEY,
    iv: ByteArray = ByteArray(16) { (it + 1).toByte() },
): ByteArray {
    val key = aesKey.toByteArray().copyOf(32)
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    return iv + cipher.doFinal(plain)
}

class ManwaImageAesProtocolTest {
    @Test
    fun legacyUnpaddedEnvelopeAndCompatibilityRetry() {
        val key = ManwaImageAesProtocol.LEGACY_2022_KEY.toByteArray()
        val plain = "GIF89a".toByteArray().copyOf(48)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
        val legacy = cipher.doFinal(plain)
        val hook = ManwaImageAesProtocol.createTransportHook({ ManwaImageAesProtocol.DEFAULT_AES_KEY }) { true }
        val url = "https://cdn.example/1.gif?v=20220724"
        assertArrayEquals(plain, hook.unwrapMediaBytes(url, legacy)?.bytes)
        assertArrayEquals(plain, hook.unwrapMediaBytes(url, ManwaImageAesProtocol.encryptForTest(plain))?.bytes)
        assertNull(hook.unwrapMediaBytes(url, legacy.copyOf(47)))
        assertNull(hook.unwrapMediaBytes(url, plain))
    }

    @Test
    fun paddedJceEnvelopesSupportAllKeyLengthsAndRejectInvalidPadding() {
        val iv = ByteArray(16) { it.toByte() }
        for (size in listOf(16, 24, 32)) {
            val key = ByteArray(size) { (size - it).toByte() }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            val plain = "original media data".toByteArray()
            val encrypted = cipher.doFinal(plain)
            assertArrayEquals(plain, MediaCbc.decrypt(key, iv, encrypted, true))
            encrypted[15] = (encrypted[15].toInt() xor 1).toByte()
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                MediaCbc.decrypt(key, iv, encrypted, true)
            }
        }
    }

    @Test
    fun `manwa image aes protocol roundtrips AES-CBC images, skips plain images, and parses js key`() {
        val fakeWebp = "RIFF\u0010\u0000\u0000\u0000WEBPVP8 demo-manwa-payload".toByteArray(Charsets.ISO_8859_1)
        val encrypted = ManwaImageAesProtocol.encryptForTest(fakeWebp)
        assertFalse(ManwaImageAesProtocol.isPlainImageBytes(encrypted))
        assertTrue(ManwaImageAesProtocol.isPlainImageBytes(fakeWebp))
        assertEquals("image/webp", ManwaImageAesProtocol.detectImageMime(fakeWebp))

        val decrypted = ManwaImageAesProtocol.decryptImage(encrypted)
        assertNotNull(decrypted)
        assertArrayEquals(fakeWebp, decrypted)
        // Plain images are never corrupted
        assertNull(ManwaImageAesProtocol.decryptImage(fakeWebp))

        val js = """window.CONFIG = { AES_KEY: "12345678-ABCD-EFGH-IJKL-MNOPQRSTUVWX" };"""
        val extractedKey = ManwaImageAesProtocol.extractAesKeyFromJs(js)
        assertEquals("12345678-ABCD-EFGH-IJKL-MNOPQRSTUVWX", extractedKey)

        val customEncrypted = ManwaImageAesProtocol.encryptForTest(fakeWebp, aesKey = requireNotNull(extractedKey))
        val hook = ManwaImageAesProtocol.createTransportHook(
            keyProvider = { extractedKey },
            urlMatcher = { url -> url.contains("/en_images/") },
        )
        assertTrue(hook.requiresFullResponseUnwrap("https://cdn.example.com/en_images/1.webp"))
        assertFalse(hook.requiresFullResponseUnwrap("https://cdn.example.com/static/cover.jpg"))

        val unwrapped = hook.unwrapMediaBytes("https://cdn.example.com/en_images/1.webp", customEncrypted)
        assertNotNull(unwrapped)
        assertEquals("image/webp", unwrapped!!.contentType)
        assertArrayEquals(fakeWebp, unwrapped.bytes)
        val plainJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        assertNull(hook.unwrapMediaBytes("https://cdn.example.com/en_images/plain.webp", fakeWebp))
        assertNull(hook.unwrapMediaBytes("https://cdn.example.com/en_images/plain.webp", plainJpeg))
    }
}
