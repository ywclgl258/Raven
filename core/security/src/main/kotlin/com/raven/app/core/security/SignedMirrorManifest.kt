package com.raven.app.core.security

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.validatedOriginHost

/** Origins become bare DNS names only after the signature over the original UTF-8 bytes verifies. */
data class MirrorPatch(val hosts: List<String>, val apiHosts: List<String>, val disabledReason: String?)

class SignedMirrorManifest private constructor(val publishedAt: Long, val entries: Map<SiteId, MirrorPatch>) {
    companion object {
        const val MAX_BYTES = 64 * 1024
        const val MAX_SIGNATURE_BYTES = 512
        private const val MIN_ENTRY_BYTES = 20
        private const val MIN_HOST_BYTES = 4

        fun verify(bytes: ByteArray, signature: ByteArray, publicKeyDer: ByteArray): SignedMirrorManifest {
            try {
                require(bytes.size in 1..MAX_BYTES && signature.size in 256..MAX_SIGNATURE_BYTES)
                val result = RustParsers.request(771, {
                    int(1)
                    bytes(bytes)
                    bytes(signature)
                    bytes(publicKeyDer)
                }) {
                    val ok = int()
                    if (ok != 1) {
                        NativeManifest(0, 0L, emptyList(), text())
                    } else {
                        val publishedAt = long()
                        val entryCount = count(MIN_ENTRY_BYTES)
                        val entries = List(entryCount) {
                            val name = text()
                            val hosts = List(count(MIN_HOST_BYTES)) { text() }
                            val apiHosts = List(count(MIN_HOST_BYTES)) { text() }
                            val hasReason = int()
                            require(hasReason in 0..1)
                            val reason = if (hasReason == 1) {
                                text()
                            } else {
                                text()
                                null
                            }
                            NativeEntry(name, hosts, apiHosts, reason)
                        }
                        NativeManifest(1, publishedAt, entries, null)
                    }
                }
                if (result == null) throw IllegalStateException("Rust manifest verification (op 771) unavailable")
                if (result.ok != 1) throw IllegalArgumentException("Invalid signed mirror manifest")
                val patches = buildMap(result.entries.size) {
                    for (entry in result.entries) {
                        val id = SiteId(entry.name)
                        require(id.isLive)
                        put(
                            id,
                            MirrorPatch(
                                hosts = origins(entry.hosts),
                                apiHosts = origins(entry.apiHosts),
                                disabledReason = entry.reason,
                            ),
                        )
                    }
                }
                return SignedMirrorManifest(result.publishedAt, patches)
            } catch (invalid: Exception) {
                throw IllegalArgumentException("Invalid signed mirror manifest", invalid)
            }
        }

        private fun origins(entries: List<String>): List<String> {
            val hosts = entries.map(::validatedOriginHost)
            require(hosts.distinct().size == hosts.size)
            return hosts
        }
    }

    private class NativeManifest(
        val ok: Int,
        val publishedAt: Long,
        val entries: List<NativeEntry>,
        val message: String?,
    )

    private class NativeEntry(
        val name: String,
        val hosts: List<String>,
        val apiHosts: List<String>,
        val reason: String?,
    )
}

private class NativeSignatureResult(val ok: Int, val message: String?)

fun verifyManifestSignature(bytes: ByteArray, signature: ByteArray, publicKeyDer: ByteArray) {
    require(signature.size in 256..SignedMirrorManifest.MAX_SIGNATURE_BYTES)
    val result = RustParsers.request(771, {
        int(0)
        bytes(bytes)
        bytes(signature)
        bytes(publicKeyDer)
    }) {
        val ok = int()
        if (ok == 1) NativeSignatureResult(1, null) else NativeSignatureResult(0, text())
    }
    if (result == null) throw IllegalStateException("Rust manifest verification (op 771) unavailable")
    if (result.ok != 1) {
        val message = result.message
        throw IllegalArgumentException(if (message != null) message else "Invalid signature or public key")
    }
}
