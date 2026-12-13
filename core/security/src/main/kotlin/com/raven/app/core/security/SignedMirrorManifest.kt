package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.validatedOriginHost
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec

/** Origins become bare DNS names only after the signature over the original UTF-8 bytes verifies. */
data class MirrorPatch(val hosts: List<String>, val apiHosts: List<String>, val disabledReason: String?)

class SignedMirrorManifest private constructor(val publishedAt: Long, val entries: Map<SiteId, MirrorPatch>) {
    companion object {
        const val MAX_BYTES = 64 * 1024
        const val MAX_SIGNATURE_BYTES = 512
        private val manifestFields = setOf("schemaVersion", "publishedAt", "entries")
        private val patchFields = setOf("hosts", "apiHosts", "disabledReason")

        fun verify(bytes: ByteArray, signature: ByteArray, publicKeyDer: ByteArray): SignedMirrorManifest {
            require(bytes.size in 1..MAX_BYTES && signature.size in 256..MAX_SIGNATURE_BYTES)
            try {
                verifyManifestSignature(bytes, signature, publicKeyDer)
                return decode(bytes)
            } catch (invalid: Exception) {
                throw IllegalArgumentException("Invalid signed mirror manifest", invalid)
            }
        }

        private fun decode(bytes: ByteArray): SignedMirrorManifest {
            val root = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
            require(root != null && root.keys == manifestFields)
            require(root["schemaVersion"].toString() == "1")
            val published = root["publishedAt"].toString().toLongOrNull()
            require(published != null && published > 0L)
            val entries = root["entries"] as? JsonObject ?: error("Expected site map")
            val patches = buildMap(entries.size) {
                for ((name, value) in entries) {
                    val id = SiteId(name)
                    require(id.isLive)
                    put(id, decodePatch(value as? JsonObject ?: error("Expected mirror patch")))
                }
            }
            return SignedMirrorManifest(published, patches)
        }

        private fun decodePatch(patch: JsonObject): MirrorPatch {
            require(patch.keys.all { it in patchFields })
            val reason = patch["disabledReason"]?.takeUnless { it == JsonNull }?.let {
                require(it is JsonPrimitive && it.isString && it.content.length in 1..256)
                require(it.content.isNotBlank() && it.content.none(Char::isISOControl))
                it.content
            }
            return MirrorPatch(origins(patch, "hosts"), origins(patch, "apiHosts"), reason)
        }

        private fun origins(patch: JsonObject, key: String): List<String> {
            val field = patch[key] ?: return emptyList()
            require(field is JsonArray && field.size <= 16)
            val hosts = field.map { entry ->
                require(entry is JsonPrimitive && entry.isString)
                validatedOriginHost(entry.content)
            }
            require(hosts.distinct().size == hosts.size)
            return hosts
        }
    }
}

fun verifyManifestSignature(bytes: ByteArray, signature: ByteArray, publicKeyDer: ByteArray) {
    require(signature.size in 256..SignedMirrorManifest.MAX_SIGNATURE_BYTES)
    try {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKeyDer)) as RSAPublicKey
        require(key.modulus.bitLength() in 2048..4096)
        require(Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update(bytes)
            verify(signature)
        }) { "Manifest signature rejected" }
    } catch (invalid: java.security.GeneralSecurityException) {
        throw IllegalArgumentException("Invalid signature or public key", invalid)
    }
}
