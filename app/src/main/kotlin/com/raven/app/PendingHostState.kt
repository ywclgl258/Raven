package com.raven.app

import android.os.Bundle
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.security.AndroidKeyStoreVaultCipher
import com.raven.app.core.security.VaultCipher
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Only actions already accepted by MainActivity may be saved. Sharing still requires confirmation. */
@Serializable
internal data class PendingHostState(
    val route: RavenRoute? = null,
    val sharedText: String? = null,
    val openActiveAudio: Boolean = false,
) {
    fun seal(cipher: VaultCipher): ByteArray? {
        if (route == null && sharedText == null && !openActiveAudio) return null
        val bytes = codec.encodeToString(serializer(), this).toByteArray()
        return try {
            cipher.encrypt(bytes, purpose)
        } finally {
            bytes.fill(0)
        }
    }

    companion object {
        private val codec = Json { ignoreUnknownKeys = true }
        private val purpose = "Raven.MainActivity.pending.v1".toByteArray()

        fun restore(cipher: VaultCipher, sealed: ByteArray): PendingHostState? = runCatching {
            val bytes = cipher.decrypt(sealed, purpose)
            try {
                codec.decodeFromString(serializer(), bytes.decodeToString())
            } finally {
                bytes.fill(0)
            }
        }.getOrNull()
    }
}

internal class PendingHostStateStorage(
    private val cacheDir: File,
    private val cipher: VaultCipher = AndroidKeyStoreVaultCipher("raven_pending_host_state_v1"),
) {
    private var spill: File? = null

    fun read(bundle: Bundle?): PendingHostState? {
        if (bundle == null) return null
        spill = bundle.getString(STATE_FILE)?.let { name ->
            runCatching { UUID.fromString(name) }.getOrNull()
                ?.takeIf { it.toString() == name }?.let { File(cacheDir, "pending-host-$it") }
        }
        val sealed = bundle.getByteArray(STATE_INLINE)
            ?: spill?.let { runCatching { it.readBytes() }.getOrNull() }
            ?: return null
        return PendingHostState.restore(cipher, sealed)
    }

    fun write(bundle: Bundle, state: PendingHostState) {
        discard()
        val sealed = runCatching { state.seal(cipher) }.getOrNull() ?: return
        if (sealed.size <= MAX_INLINE_BYTES) {
            bundle.putByteArray(STATE_INLINE, sealed)
            return
        }
        // Large shares must leave enough room in the Binder transaction for the navigation stack.
        val id = UUID.randomUUID().toString()
        val file = File(cacheDir, "pending-host-$id")
        runCatching { file.writeBytes(sealed) }.onSuccess {
            spill = file
            bundle.putString(STATE_FILE, id)
        }.onFailure { file.delete() }
    }

    fun discard() {
        spill?.delete()
        spill = null
    }

    private companion object {
        const val STATE_INLINE = "pending_host_state_v1"
        const val STATE_FILE = "pending_host_state_file"
        const val MAX_INLINE_BYTES = 64 * 1024
    }
}
