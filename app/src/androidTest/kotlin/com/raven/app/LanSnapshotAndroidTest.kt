package com.raven.app

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.common.RustParsers
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Independent Android JCE / GZIP peer for the two directions of the RVNL v2 snapshot contract. */
@RunWith(AndroidJUnit4::class)
class LanSnapshotAndroidTest {
    private fun <T : Any> call(
        operation: Int,
        write: RustParsers.Packet.() -> Unit,
        read: RustParsers.Frame.() -> T,
    ): T {
        val decode: RustParsers.Frame.() -> T = {
            assertEquals(0, int())
            read()
        }
        return checkNotNull(
            if (operation == 804 || operation in 814..815 || operation == 817) RustParsers.cryptoRequest(operation, write, decode)
            else RustParsers.request(operation, write, decode),
        )
    }

    /** Test the socket role and proof ordering with synthetic tags, independent of the device trust store. */
    private fun confirmTwoWaySession(host: Int, peer: Int) = runBlocking {
        listOf(host, peer).forEach { id -> call<Unit>(816, { int(id) }) {} }
        fun exchange(from: Int, to: Int, type: Int, payload: String) {
            val data = payload.toByteArray()
            call(804, { int(from); int(type); bytes(data) }) { Unit }
            call(805, { int(to); int(4096) }) {
                assertEquals(type, int())
                assertArrayEquals(data, bytes())
            }
        }
        exchange(host, peer, 1, JSONObject().put("protocolVersion", 2).put("authMode", "TRUSTED_ECDH")
            .put("clientDeviceId", "host").put("expectedServerDeviceId", "peer").put("syncMode", "TWO_WAY").toString())
        exchange(peer, host, 2, JSONObject().put("protocolVersion", 2).put("authMode", "TRUSTED_ECDH")
            .put("serverDeviceId", "peer").toString())
        val random = SecureRandom()
        val client = ByteArray(32).also(random::nextBytes)
        val server = ByteArray(32).also(random::nextBytes)
        fun prove(id: Int) = call(817, { int(id); bytes(client); bytes(server) }) { Unit }
        val confirmation = async(Dispatchers.IO) { prove(host) }
        prove(peer)
        call(804, { int(peer); int(4); bytes(server) }) { Unit }
        confirmation.await()
    }

    @Test
    fun authenticatedLoopbackInteroperatesWithAndroidInBothDirections() {
        RustParsers.loadOrThrow()
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        val plain = JSONObject().put("message", "回环".repeat(400_000)).toString().toByteArray()
        fun cipher(mode: Int, iv: ByteArray, sequence: Int) = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD("2|5|$sequence|host|peer".toByteArray())
        }

        val (listener, port) = call(800, { int(0); flag(true); int(1); int(12_000) }) { int() to int() }
        try {
            val host = call(802, { int(port); text("127.0.0.1"); flag(true) }) { int() }
            try {
                val peer = call(803, { int(listener) }) { int().also { assertEquals("127.0.0.1", text()) } }
                confirmTwoWaySession(host, peer)
                listOf(host, peer).forEach { id -> call<Unit>(806, { int(id); int(25_000) }) {} }
                call(814, { int(host); bytes(key); text("host"); text("peer"); int(1); bytes(plain) }) { Unit }
                val raw = call(805, { int(peer); int(17 shl 20) }) {
                    assertEquals(5, int())
                    bytes()
                }
                val envelope = JSONObject(raw.decodeToString())
                fun field(name: String) = Base64.decode(envelope.getString(name), Base64.NO_WRAP)
                val compressed = cipher(Cipher.DECRYPT_MODE, field("ivBase64"), 1).doFinal(field("ciphertextBase64"))
                GZIPInputStream(compressed.inputStream()).use { assertArrayEquals(plain, it.readBytes()) }

                val iv = ByteArray(12).also(SecureRandom()::nextBytes)
                val output = ByteArrayOutputStream()
                GZIPOutputStream(output).use { it.write(plain) }
                val body = cipher(Cipher.ENCRYPT_MODE, iv, 2).doFinal(output.toByteArray())
                val reply = JSONObject()
                    .put("ivBase64", Base64.encodeToString(iv, Base64.NO_WRAP))
                    .put("ciphertextBase64", Base64.encodeToString(body, Base64.NO_WRAP))
                    .toString().toByteArray()
                call(804, { int(peer); int(5); bytes(reply) }) { Unit }
                val decoded = call(815, { int(host); bytes(key); text("host"); text("peer"); int(2) }) {
                    assertEquals(5, int())
                    bytes()
                }
                assertArrayEquals(plain, decoded)
            } finally {
                call(801, { int(host) }) { Unit }
            }
        } finally {
            key.fill(0)
            call(801, { int(listener) }) { Unit }
        }
    }
}
