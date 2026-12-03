package com.raven.app

import android.os.Bundle
import android.util.AtomicFile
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
    val pendingMask: Int
        get() = (if (route != null) ROUTE else 0) or
            (if (sharedText != null) SHARE else 0) or (if (openActiveAudio) AUDIO else 0)

    fun retain(mask: Int): PendingHostState = PendingHostState(
        route = route.takeIf { mask and ROUTE != 0 },
        sharedText = sharedText.takeIf { mask and SHARE != 0 },
        openActiveAudio = openActiveAudio && mask and AUDIO != 0,
    )

    fun matchingMask(other: PendingHostState): Int {
        val matching = (if (route == other.route) ROUTE else 0) or
            (if (sharedText == other.sharedText) SHARE else 0) or (if (openActiveAudio == other.openActiveAudio) AUDIO else 0)
        return matching and pendingMask
    }

    fun seal(cipher: VaultCipher): ByteArray? {
        if (pendingMask == 0) return null
        val bytes = codec.encodeToString(serializer(), this).toByteArray()
        return try {
            cipher.encrypt(bytes, purpose)
        } finally {
            bytes.fill(0)
        }
    }

    companion object {
        private const val ROUTE = 1
        private const val SHARE = 2
        private const val AUDIO = 4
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
    private val spills = mutableSetOf<String>()

    fun read(bundle: Bundle?): PendingHostState? {
        if (bundle == null) return null
        val mask = bundle.getInt(STATE_MASK, ALL_PENDING)
        if (mask == 0) return null
        val fileId = bundle.getString(STATE_FILE)?.takeIf(::isFileId)
        if (fileId != null) spills.add(fileId)
        val sealed = bundle.getByteArray(STATE_INLINE)
            ?: fileId?.let { runCatching { file(it).readBytes() }.getOrNull() }
            ?: return null
        return PendingHostState.restore(cipher, sealed)?.retain(mask)
    }

    fun prepare(state: PendingHostState, ticket: Bundle? = null): Bundle? {
        if (state.pendingMask == 0) return Bundle()
        val sealed = state.seal(cipher) ?: return null
        if (ticket == null && sealed.size <= MAX_INLINE_BYTES) return Bundle().apply { putByteArray(STATE_INLINE, sealed) }

        // Binder also carries the navigation stack. Keep large encrypted records in the app cache.
        val id = ticket?.getString(STATE_FILE)?.takeIf(::isFileId) ?: UUID.randomUUID().toString()
        val destination = AtomicFile(file(id))
        val output = destination.startWrite()
        try {
            output.write(sealed)
            destination.finishWrite(output)
            check(destination.baseFile.length() == sealed.size.toLong())
            spills.add(id)
            return Bundle().apply { putString(STATE_FILE, id) }
        } catch (failure: Exception) {
            destination.failWrite(output)
            throw failure
        }
    }

    fun retainCheckpoints(vararg retained: Bundle?) {
        val ids = retained.mapNotNull { it?.getString(STATE_FILE) }
        val iterator = spills.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            if (id !in ids && (file(id).delete() || !file(id).exists())) iterator.remove()
        }
    }

    fun restoreCheckpoints(previous: Bundle?, ticket: Bundle?): RestoredCheckpoint? {
        val saved = read(previous)
        val incoming = read(ticket)
        if (incoming == null) return if (saved != null && previous != null) RestoredCheckpoint(saved, previous) else null
        if (saved == null) return RestoredCheckpoint(incoming, requireNotNull(ticket), includedTicket = true)

        val merged = PendingHostState(
            route = incoming.route ?: saved.route,
            sharedText = incoming.sharedText ?: saved.sharedText,
            openActiveAudio = incoming.openActiveAudio || saved.openActiveAudio,
        )
        val prepared = runCatching { prepare(merged) }.getOrNull()
        return if (prepared != null) RestoredCheckpoint(merged, prepared, includedTicket = true)
        else RestoredCheckpoint(saved, requireNotNull(previous))
    }

    data class RestoredCheckpoint(val state: PendingHostState, val bundle: Bundle, val includedTicket: Boolean = false)

    private fun file(id: String): File = File(cacheDir, "pending-host-$id")

    private fun isFileId(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    companion object {
        const val STATE_INLINE = "pending_host_state_v1"
        const val STATE_FILE = "pending_host_state_file"
        const val MAX_INLINE_BYTES = 64 * 1024
        private const val STATE_MASK = "pending_host_state_mask"
        private const val ALL_PENDING = 7

        fun newTicket(pendingMask: Int): Bundle = Bundle().apply {
            putString(STATE_FILE, UUID.randomUUID().toString())
            putInt(STATE_MASK, pendingMask)
        }

        fun writeSavedState(outState: Bundle, prepared: Bundle, pendingMask: Int) {
            if (pendingMask == 0) return
            outState.putAll(prepared)
            outState.putInt(STATE_MASK, pendingMask)
        }

        fun copySavedState(source: Bundle?): Bundle? {
            source ?: return null
            val inline = source.getByteArray(STATE_INLINE)
            val fileId = source.getString(STATE_FILE)
            if (inline == null && fileId == null) return null
            return Bundle().apply {
                inline?.let { putByteArray(STATE_INLINE, it) }
                fileId?.let { putString(STATE_FILE, it) }
                putInt(STATE_MASK, source.getInt(STATE_MASK, ALL_PENDING))
            }
        }
    }
}
