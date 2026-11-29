package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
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
        private val forbiddenSuffixes = setOf("localhost", "local", "internal", "lan", "onion")

        fun verify(bytes: ByteArray, signature: ByteArray, publicKeyDer: ByteArray): SignedMirrorManifest {
            require(bytes.size in 1..MAX_BYTES && signature.size in 256..MAX_SIGNATURE_BYTES)
            try {
                val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKeyDer)) as RSAPublicKey
                require(key.modulus.bitLength() in 2048..4096)
                require(Signature.getInstance("SHA256withRSA").run {
                    initVerify(key)
                    update(bytes)
                    verify(signature)
                }) { "Mirror signature rejected" }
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
                originHost(entry.content)
            }
            require(hosts.distinct().size == hosts.size)
            return hosts
        }

        private fun originHost(origin: String): String {
            val uri = URI(origin)
            val host = requireNotNull(uri.host)
            require(uri.scheme == "https" && uri.rawAuthority == host)
            require(uri.rawPath.isEmpty() || uri.rawPath == "/")
            require(uri.rawQuery == null && uri.rawFragment == null && host.length <= 253)
            val labels = host.split('.')
            require(labels.size >= 2 && labels.all(::isDnsLabel))
            val tld = labels.last()
            require(tld.all { it in 'a'..'z' } && tld !in forbiddenSuffixes)
            return host
        }

        private fun isDnsLabel(label: String): Boolean =
            label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
    }
}
