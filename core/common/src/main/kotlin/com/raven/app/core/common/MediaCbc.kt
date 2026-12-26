package com.raven.app.core.common

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Existing media format only. The caller validates the image or trusted URL before use. */
object MediaCbc {
    fun decrypt(key: ByteArray, iv: ByteArray, ciphertext: ByteArray, padded: Boolean): ByteArray {
        require(iv.size == 16 && key.size in listOf(16, 24, 32))
        require(ciphertext.isNotEmpty() && ciphertext.size % 16 == 0)
        // Buffered legacy responses can exceed the 16 MiB JNI frame. Modern downloads use op 636.
        if (ciphertext.size > (16 shl 20) - 64) {
            val cipher = Cipher.getInstance(if (padded) "AES/CBC/PKCS5Padding" else "AES/CBC/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            return cipher.doFinal(ciphertext)
        }
        val plain = checkNotNull(RustParsers.largeRequest(779, {
            flag(padded)
            bytes(key)
            bytes(iv)
            bytes(ciphertext)
        }) { bytes() }) { "Media cipher unavailable" }
        require(plain.isNotEmpty()) { "Invalid media envelope" }
        return plain
    }
}
