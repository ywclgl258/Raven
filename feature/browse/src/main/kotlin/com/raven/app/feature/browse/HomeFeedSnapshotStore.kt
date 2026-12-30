package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.sitespi.SitePlugin
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Bounded disk cache for public, non-incognito, non-authenticated [HomeFeed] snapshots,
 * enabling Stale-While-Revalidate instant rendering on cold start and site switches.
 *
 * Strictly enforces:
 * - Zero disk I/O when `key.incognito` is active.
 * - Zero disk I/O for hidden Private Space sites (`!isPublicVisible`).
 * - Zero disk I/O when an authenticated site session exists (`hasAccountSession`).
 * - Respects [com.raven.app.core.model.SiteNetworkProfile.disableFeedSnapshot] (e.g., `ExHentai`)
 *   and `requiresAuthGate`, plus restricted auth-only sections.
 */
class HomeFeedSnapshotStore(
    private val directory: File,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private class SnapshotEnvelope(
        val siteId: String,
        val language: String,
        val kind: String?,
        val pluginVersion: Long,
        val authEpoch: Long,
        val savedAtMs: Long,
        val feed: HomeFeed,
    )

    internal fun read(
        key: HomeFeedKey,
        plugin: SitePlugin?,
        isPublicVisible: Boolean,
        hasAccountSession: Boolean,
    ): HomeFeed? {
        if (!isBaseEligible(key, plugin, isPublicVisible, hasAccountSession)) return null
        val file = snapshotFile(key)
        if (!file.isFile) return null
        val length = file.length()
        if (length <= 0L || length > MAX_SNAPSHOT_BYTES) {
            deleteQuietly(file)
            return null
        }
        val envelope = try {
            decodeEnvelope(file.readText(Charsets.UTF_8))
        } catch (error: Exception) {
            RavenLog.i(TAG, "Discarding unreadable home snapshot (${error.javaClass.simpleName})")
            deleteQuietly(file)
            return null
        }
        val ageMs = clockMs() - envelope.savedAtMs
        val valid = envelope.siteId == key.siteId.value &&
            envelope.language == key.language.name &&
            envelope.kind == key.kind?.name &&
            envelope.pluginVersion == key.pluginVersion &&
            envelope.authEpoch == key.authEpoch &&
            ageMs in 0L..ttlMs &&
            isFeedEligible(plugin, envelope.feed)
        if (!valid) {
            deleteQuietly(file)
            return null
        }
        return envelope.feed.copy(fromCache = true)
    }

    internal fun write(
        key: HomeFeedKey,
        plugin: SitePlugin?,
        feed: HomeFeed,
        isPublicVisible: Boolean,
        hasAccountSession: Boolean,
    ) {
        if (!isBaseEligible(key, plugin, isPublicVisible, hasAccountSession)) return
        if (!isFeedEligible(plugin, feed)) return
        val encoded = try {
            encodeEnvelope(
                SnapshotEnvelope(
                    siteId = key.siteId.value,
                    language = key.language.name,
                    kind = key.kind?.name,
                    pluginVersion = key.pluginVersion,
                    authEpoch = key.authEpoch,
                    savedAtMs = clockMs(),
                    feed = feed.copy(fromCache = false),
                ),
            ).toByteArray(Charsets.UTF_8)
        } catch (error: Exception) {
            RavenLog.w(TAG, "Failed to encode home snapshot (${error.javaClass.simpleName})")
            return
        }
        if (encoded.isEmpty() || encoded.size > MAX_SNAPSHOT_BYTES) return
        try {
            if (!directory.isDirectory && !directory.mkdirs()) return
            val target = snapshotFile(key)
            val temp = File.createTempFile("home-snap-", ".tmp", directory)
            try {
                temp.writeBytes(encoded)
                if (!temp.renameTo(target)) {
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) {
                        RavenLog.i(TAG, "Skipped snapshot replace for ${key.siteId.value}")
                    }
                }
            } finally {
                if (temp.exists()) deleteQuietly(temp)
            }
            pruneDirectory()
        } catch (error: Exception) {
            RavenLog.i(TAG, "Failed to persist home snapshot (${error.javaClass.simpleName})")
        }
    }

    fun clearSite(siteIdValue: String) {
        val prefix = sanitizeToken(siteIdValue) + "__"
        directory.listFiles()?.forEach { file ->
            if (file.name.startsWith(prefix)) deleteQuietly(file)
        }
    }

    private fun isBaseEligible(
        key: HomeFeedKey,
        plugin: SitePlugin?,
        isPublicVisible: Boolean,
        hasAccountSession: Boolean,
    ): Boolean {
        if (plugin == null) return false
        val profile = plugin.descriptor.networkProfile
        return checkNotNull(RustParsers.request(877, {
            text("DISK")
            flag(key.incognito)
            flag(isPublicVisible)
            flag(hasAccountSession)
            flag(profile.disableFeedSnapshot)
            flag(profile.requiresAuthGate)
            flag(plugin.authProvider.requiresAuthGate)
        }) { flag() }) { "Rust home snapshot eligibility (op 877) unavailable" }
    }

    private fun isFeedEligible(plugin: SitePlugin?, feed: HomeFeed): Boolean {
        if (plugin == null) return false
        val hasItems = feed.primaryFeedPage?.items?.isNotEmpty() == true ||
            feed.sections.any { it.items.isNotEmpty() } ||
            feed.heroItems.isNotEmpty()
        val restricted = plugin.descriptor.sections.filter { it.requiresAuth }.map { it.id }
        val requested = buildList {
            feed.primaryFeedRequest?.section?.let(::add)
            feed.sections.mapNotNullTo(this) { it.seeAllRequest?.section }
        }
        return checkNotNull(RustParsers.request(877, {
            text("SNAPSHOT")
            flag(hasItems)
            strings(restricted)
            strings(requested)
        }) { flag() }) { "Rust home snapshot content policy (op 877) unavailable" }
    }

    private fun snapshotFile(key: HomeFeedKey): File {
        val site = sanitizeToken(key.siteId.value)
        val lang = sanitizeToken(key.language.name)
        val kind = key.kind?.let { "__" + sanitizeToken(it.name) }.orEmpty()
        return File(directory, "${site}__${lang}${kind}.json")
    }

    private fun pruneDirectory() {
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".json") } ?: return
        if (files.size <= MAX_SNAPSHOT_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_SNAPSHOT_FILES)
            .forEach(::deleteQuietly)
    }

    private fun encodeEnvelope(envelope: SnapshotEnvelope): String {
        val root = buildJsonObject {
            put("siteId", envelope.siteId)
            put("language", envelope.language)
            if (envelope.kind != null) put("kind", envelope.kind) else put("kind", JsonNull)
            put("pluginVersion", envelope.pluginVersion)
            put("authEpoch", envelope.authEpoch)
            put("savedAtMs", envelope.savedAtMs)
            put("feed", json.encodeToJsonElement(HomeFeed.serializer(), envelope.feed))
        }
        return json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), root)
    }

    private fun decodeEnvelope(raw: String): SnapshotEnvelope {
        val root = json.parseToJsonElement(raw).jsonObject
        return SnapshotEnvelope(
            siteId = root.getValue("siteId").jsonPrimitive.content,
            language = root.getValue("language").jsonPrimitive.content,
            kind = (root["kind"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull,
            pluginVersion = requireNotNull(root.getValue("pluginVersion").jsonPrimitive.longOrNull),
            authEpoch = requireNotNull(root.getValue("authEpoch").jsonPrimitive.longOrNull),
            savedAtMs = requireNotNull(root.getValue("savedAtMs").jsonPrimitive.longOrNull),
            feed = json.decodeFromJsonElement(HomeFeed.serializer(), root.getValue("feed")),
        )
    }

    private fun deleteQuietly(file: File) {
        if (!file.delete() && file.exists()) {
            RavenLog.i(TAG, "Unable to remove stale snapshot ${file.name}")
        }
    }

    companion object {
        private const val TAG = "HomeSnapshot"
        const val DEFAULT_TTL_MS: Long = 6L * 60L * 60L * 1_000L
        /** One slot per live site plus its alternate media streams; typical files are well under 100 KiB. */
        const val MAX_SNAPSHOT_FILES: Int = 48
        const val MAX_SNAPSHOT_BYTES: Int = 256 * 1024

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        private fun sanitizeToken(raw: String): String =
            raw.map { ch -> if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_' }.joinToString("")
    }
}
