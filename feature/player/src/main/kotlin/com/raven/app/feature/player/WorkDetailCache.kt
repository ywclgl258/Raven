package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.LruCache
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Keep fresh streams in memory only. Disk snapshots can paint metadata while the source resolves. */
class WorkDetailCache(
    private val directory: File? = null,
    private val streamFreshTtlMs: Long = DEFAULT_STREAM_FRESH_TTL_MS,
    private val diskTtlMs: Long = DEFAULT_DISK_TTL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    sealed interface Hit {
        data class StreamFresh(val detail: VideoDetail) : Hit
        data class MetadataOnly(val detail: VideoDetail) : Hit
    }

    private data class MemoryKey(
        val siteId: SiteId,
        val url: String,
        val authEpoch: Long,
        val pluginVersion: Long,
    )

    private data class MemoryEntry(
        val detail: VideoDetail,
        val savedAtMs: Long,
    )

    @Serializable
    private data class DiskEnvelope(
        val siteId: String,
        val url: String,
        val pluginVersion: Long,
        val authEpoch: Long,
        val savedAtMs: Long,
        val detail: VideoDetail,
    )

    private val memory = LruCache<MemoryKey, MemoryEntry>(maxEntries = MAX_MEMORY_ENTRIES, ttlMs = streamFreshTtlMs, clockMs = clockMs)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun read(
        siteId: SiteId,
        url: String,
        authEpoch: Long,
        pluginVersion: Long,
        incognito: Boolean,
        allowDisk: Boolean,
    ): Hit? {
        if (siteId.isLocal || url.isBlank()) return null
        if (incognito) {
            memory.remove(MemoryKey(siteId, url, authEpoch, pluginVersion))
            clearDiskSite(siteId)
            return null
        }
        val now = clockMs()
        val memKey = MemoryKey(siteId, url, authEpoch, pluginVersion)
        memory.get(memKey)?.let { entry ->
            if (now - entry.savedAtMs in 0L..streamFreshTtlMs &&
                (entry.detail.streams.isNotEmpty() || entry.detail.externalPlayers.isNotEmpty())
            ) {
                return Hit.StreamFresh(entry.detail)
            }
            memory.remove(memKey)
        }
        if (!allowDisk) return null
        val file = snapshotFile(siteId, url) ?: return null
        if (!file.isFile || file.length() !in 1L..MAX_SNAPSHOT_BYTES) return null
        val envelope = runCatching {
            json.decodeFromString(DiskEnvelope.serializer(), file.readText())
        }.onFailure { err ->
            RavenLog.i(TAG, "Discarding unreadable work detail snapshot (${err.javaClass.simpleName})")
            file.delete()
        }.getOrNull() ?: return null
        val valid = envelope.siteId == siteId.value &&
            envelope.url == url &&
            envelope.pluginVersion == pluginVersion &&
            envelope.authEpoch == authEpoch &&
            now - envelope.savedAtMs in 0L..diskTtlMs
        if (!valid) {
            file.delete()
            return null
        }
        return Hit.MetadataOnly(envelope.detail.withoutTransientStreams())
    }

    fun write(
        siteId: SiteId,
        url: String,
        authEpoch: Long,
        pluginVersion: Long,
        detail: VideoDetail,
        incognito: Boolean,
        allowDisk: Boolean,
    ) {
        if (siteId.isLocal || url.isBlank()) return
        if (incognito) {
            memory.remove(MemoryKey(siteId, url, authEpoch, pluginVersion))
            clearDiskSite(siteId)
            return
        }
        val now = clockMs()
        if (detail.streams.isNotEmpty() || detail.externalPlayers.isNotEmpty()) {
            memory.put(MemoryKey(siteId, url, authEpoch, pluginVersion), MemoryEntry(detail, now))
        }
        if (!allowDisk || directory == null) return
        val target = snapshotFile(siteId, url) ?: return
        runCatching {
            val encoded = json.encodeToString(
                DiskEnvelope.serializer(),
                DiskEnvelope(
                    siteId = siteId.value,
                    url = url,
                    pluginVersion = pluginVersion,
                    authEpoch = authEpoch,
                    savedAtMs = now,
                    detail = detail.withoutTransientStreams(),
                ),
            )
            AtomicFiles.writeSnapshot(target, encoded, MAX_SNAPSHOT_BYTES, MAX_SNAPSHOT_FILES)
        }.onFailure { err ->
            RavenLog.w(TAG, "Failed to write work detail snapshot (${err.javaClass.simpleName})")
        }
    }

    fun updateRefreshedStreams(
        siteId: SiteId,
        url: String,
        authEpoch: Long,
        pluginVersion: Long,
        streams: List<VideoStream>,
    ) {
        if (streams.isEmpty()) return
        val memKey = MemoryKey(siteId, url, authEpoch, pluginVersion)
        val existing = memory.get(memKey) ?: return
        memory.put(memKey, MemoryEntry(existing.detail.copy(streams = streams), clockMs()))
    }

    fun clearDiskSite(siteId: SiteId) {
        val dir = directory ?: return
        if (!dir.isDirectory) return
        val prefix = "${sanitizeSite(siteId)}__"
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix)) file.delete()
        }
    }

    private fun VideoDetail.withoutTransientStreams(): VideoDetail = copy(
        streams = emptyList(),
        downloadStreams = emptyList(),
        externalPlayers = emptyList(),
        item = item.copy(previewUrl = null),
        related = related.map { it.copy(previewUrl = null) },
        seekPreviewVttUrl = null,
    )

    private fun snapshotFile(siteId: SiteId, url: String): File? {
        val dir = directory ?: return null
        val digest = StorageRootManager.sha256Hex(url).take(24)
        return File(dir, "${sanitizeSite(siteId)}__$digest.json")
    }

    private fun sanitizeSite(siteId: SiteId): String =
        siteId.value.replace(UNSAFE_CHAR_REGEX, "_").ifEmpty { "site" }

    companion object {
        private const val TAG = "WorkDetailCache"
        private const val MAX_MEMORY_ENTRIES = 24
        private const val MAX_SNAPSHOT_FILES = 64
        private const val MAX_SNAPSHOT_BYTES = 384L * 1024L
        const val DEFAULT_STREAM_FRESH_TTL_MS: Long = 5L * 60L * 1_000L
        const val DEFAULT_DISK_TTL_MS: Long = 7L * 24L * 60L * 60L * 1_000L
        private val UNSAFE_CHAR_REGEX = Regex("[^A-Za-z0-9._-]")
    }
}
