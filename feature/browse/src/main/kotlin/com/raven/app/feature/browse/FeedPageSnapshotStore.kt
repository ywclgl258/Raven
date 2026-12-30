package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Anonymous first pages only. Callers verify visibility and session before each access. */
class FeedPageSnapshotStore(
    private val directory: File,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    internal data class SnapshotPage(
        val items: List<MediaItem>,
        val serverTitle: String? = null,
        val currentPage: Int = 1,
        val nextPage: Int? = null,
        val nextCursor: String? = null,
        val hasMore: Boolean = false,
    )

    internal fun snapshotOf(paging: BrowseFeedPaging) = SnapshotPage(
        items = paging.items,
        serverTitle = paging.title,
        currentPage = paging.page,
        nextPage = paging.nextPage,
        nextCursor = paging.cursor,
        hasMore = paging.hasMore,
    )

    private data class Envelope(
        val scope: String,
        val siteId: String,
        val requestSignature: String,
        val pluginVersion: Long,
        val authEpoch: Long,
        val savedAtMs: Long,
        val page: SnapshotPage,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    internal fun read(
        scope: String,
        request: FeedRequest,
        plugin: SitePlugin?,
        pluginVersion: Long,
        authEpoch: Long,
    ): SnapshotPage? {
        if (!isEligible(request, plugin)) return null
        val signature = requestSignature(request)
        val file = snapshotFile(scope, request.siteId, signature)
        if (!file.isFile || file.length() !in 1L..MAX_SNAPSHOT_BYTES) {
            if (file.isFile) file.delete()
            return null
        }
        val envelope = try {
            decodeEnvelope(file.readText(Charsets.UTF_8))
        } catch (error: Exception) {
            RavenLog.i(TAG, "Discarding unreadable feed page snapshot (${error.javaClass.simpleName})")
            file.delete()
            return null
        }
        val ageMs = clockMs() - envelope.savedAtMs
        val valid = envelope.scope == scope &&
            envelope.siteId == request.siteId.value &&
            envelope.requestSignature == signature &&
            envelope.pluginVersion == pluginVersion &&
            envelope.authEpoch == authEpoch &&
            ageMs in 0L..ttlMs &&
            envelope.page.items.isNotEmpty()
        if (!valid) {
            file.delete()
            return null
        }
        return envelope.page
    }

    internal fun write(
        scope: String,
        request: FeedRequest,
        plugin: SitePlugin?,
        pluginVersion: Long,
        authEpoch: Long,
        page: SnapshotPage,
    ) {
        if (!isEligible(request, plugin)) return
        val signature = requestSignature(request)
        if (page.items.isEmpty()) {
            snapshotFile(scope, request.siteId, signature).delete()
            return
        }
        val encoded = try {
            encodeEnvelope(
                Envelope(
                    scope = scope,
                    siteId = request.siteId.value,
                    requestSignature = signature,
                    pluginVersion = pluginVersion,
                    authEpoch = authEpoch,
                    savedAtMs = clockMs(),
                    page = page,
                ),
            )
        } catch (error: Exception) {
            RavenLog.w(TAG, "Failed to encode feed page snapshot (${error.javaClass.simpleName})")
            return
        }
        runCatching {
            AtomicFiles.writeSnapshot(snapshotFile(scope, request.siteId, signature), encoded, MAX_SNAPSHOT_BYTES, MAX_SNAPSHOT_FILES)
        }.onFailure { error ->
            RavenLog.w(TAG, "Failed to write feed page snapshot (${error.javaClass.simpleName})")
        }
    }

    fun clearSite(siteIdValue: String) {
        if (!directory.isDirectory) return
        val prefix = "${sanitize(siteIdValue)}__"
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix)) file.delete()
        }
    }

    fun clearAll() {
        if (!directory.isDirectory) return
        directory.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    private fun isEligible(
        request: FeedRequest,
        plugin: SitePlugin?,
    ): Boolean {
        if (plugin == null) return false
        val descriptor = plugin.descriptor
        val profile = descriptor.networkProfile
        val restrictedSections = descriptor.sections
            .filter { it.requiresAuth || it.accountList != null }
            .map { it.id }
        val restrictedCategories = descriptor.sections
            .filter { (it.requiresAuth || it.accountList != null) && !it.category.isNullOrBlank() }
            .mapNotNull { it.category }
        return checkNotNull(RustParsers.request(877, {
            text("PAGE_SNAPSHOT")
            flag(plugin.id == request.siteId)
            flag(request.cursor != null)
            flag(!request.query.isNullOrBlank())
            flag(profile.disableFeedSnapshot)
            flag(profile.requiresAuthGate)
            flag(plugin.authProvider.requiresAuthGate)
            text(request.section.orEmpty())
            text(request.category.orEmpty())
            strings(restrictedSections)
            strings(restrictedCategories)
        }) { flag() }) { "Rust feed page snapshot policy (op 877) unavailable" }
    }

    private fun encodeEnvelope(envelope: Envelope): String {
        val feedPage = FeedPage(
            items = envelope.page.items,
            nextPage = envelope.page.nextPage,
            nextCursor = envelope.page.nextCursor,
            hasMore = envelope.page.hasMore,
            title = envelope.page.serverTitle,
        )
        val root = buildJsonObject {
            put("scope", envelope.scope)
            put("siteId", envelope.siteId)
            put("requestSignature", envelope.requestSignature)
            put("pluginVersion", envelope.pluginVersion)
            put("authEpoch", envelope.authEpoch)
            put("savedAtMs", envelope.savedAtMs)
            put("currentPage", envelope.page.currentPage)
            put("feedPage", json.encodeToJsonElement(FeedPage.serializer(), feedPage))
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun decodeEnvelope(raw: String): Envelope {
        val root = json.parseToJsonElement(raw).jsonObject
        val feedPage = json.decodeFromJsonElement(FeedPage.serializer(), root.getValue("feedPage"))
        val currentPage = root["currentPage"]?.jsonPrimitive?.intOrNull ?: 1
        return Envelope(
            scope = root.getValue("scope").jsonPrimitive.content,
            siteId = root.getValue("siteId").jsonPrimitive.content,
            requestSignature = root.getValue("requestSignature").jsonPrimitive.content,
            pluginVersion = requireNotNull(root.getValue("pluginVersion").jsonPrimitive.longOrNull),
            authEpoch = requireNotNull(root.getValue("authEpoch").jsonPrimitive.longOrNull),
            savedAtMs = requireNotNull(root.getValue("savedAtMs").jsonPrimitive.longOrNull),
            page = SnapshotPage(
                items = feedPage.items,
                serverTitle = feedPage.title,
                currentPage = currentPage,
                nextPage = feedPage.nextPage,
                nextCursor = feedPage.nextCursor,
                hasMore = feedPage.hasMore,
            ),
        )
    }

    private fun requestSignature(request: FeedRequest): String = json.encodeToString(
        FeedRequest.serializer(),
        request.copy(page = request.page.coerceAtLeast(1), cursor = null),
    )

    private fun snapshotFile(scope: String, siteId: SiteId, signature: String): File {
        val digest = StorageRootManager.sha256Hex("$scope|$signature").take(24)
        return File(directory, "${sanitize(siteId.value)}__${sanitize(scope)}__$digest.json")
    }

    private fun sanitize(raw: String): String =
        raw.replace(UNSAFE_CHAR_REGEX, "_").ifEmpty { "default" }

    companion object {
        private const val TAG = "FeedPageSnapshotStore"
        internal const val SCOPE_EXPLORE = "explore"
        internal const val SCOPE_CHANNEL = "channel"
        private const val DEFAULT_TTL_MS = 24L * 60L * 60L * 1_000L
        private const val MAX_SNAPSHOT_FILES = 48
        private const val MAX_SNAPSHOT_BYTES = 384L * 1024L
        private val UNSAFE_CHAR_REGEX = Regex("[^A-Za-z0-9._-]")
    }
}
