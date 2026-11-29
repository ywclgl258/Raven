@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class VideoCacheSpanRecord(val position: Long, val length: Long)

@Serializable
internal data class VideoCacheEntryRecord(
    val key: String,
    val contentLength: Long = 0L,
    val hlsMetadata: String? = null,
    val legacyHlsMetadata: String? = null,
    val redirectedUri: String? = null,
    val spans: List<VideoCacheSpanRecord> = emptyList(),
)

@Serializable
internal data class VideoCacheManifest(val entries: List<VideoCacheEntryRecord> = emptyList()) {
    val totalBytes: Long get() = entries.sumOf { entry -> entry.spans.sumOf { it.length } }
}

/** One imported offline video, ready to be surfaced as a completed download. */
data class ImportedVideo(
    val cacheKey: String,
    val totalBytes: Long,
    val quality: String,
)

/**
 * Packs an offline video (progressive or HLS) out of the Media3 `SimpleCache` and back in.
 *
 * Video downloads have no standalone playable file: progressive downloads live as spans under
 * `site:media:quality`, HLS downloads carry a metadata-bearing `downloadId` key plus
 * `downloadId|hls|<uri>` part keys. Both are exported as a self-describing header plus the raw
 * span bytes and re-imported through `Cache.startFile` / `commitFile`.
 */
@OptIn(UnstableApi::class)
class VideoCachePackager(
    private val caches: DownloadCaches,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    fun isCached(cacheKey: String, sourceRoot: String): Boolean =
        cacheKey.isNotBlank() && runCatching { caches.isCached(cacheKey, sourceRoot) }.getOrDefault(false)

    fun totalBytes(cacheKey: String, sourceRoot: String): Long =
        manifestFor(cacheKey, sourceRoot)?.totalBytes ?: 0L

    suspend fun export(cacheKey: String, sourceRoot: String, target: File): Boolean =
        withContext(dispatchers.io) {
            val manifest = manifestFor(cacheKey, sourceRoot) ?: return@withContext false
            BufferedOutputStream(target.outputStream(), BUFFER_BYTES).use { out ->
                writeHeader(out, manifest)
                copySpansOut(caches.readCache(cacheKey, sourceRoot), manifest, out)
            }
            true
        }

    /** Imports a package produced by [export]; returns null when the header is invalid. */
    suspend fun import(packageFile: File): ImportedVideo? = withContext(dispatchers.io) {
        val header = DataInputStream(packageFile.inputStream().buffered(BUFFER_BYTES)).use { readHeader(it) }
            ?: return@withContext null
        packageFile.inputStream().buffered(BUFFER_BYTES).use { raw ->
            skipHeader(raw)
            val target = caches.downloadCache("")
            for (entry in header.entries) {
                currentCoroutineContext().ensureActive()
                importEntry(target, entry, raw)
            }
            for (entry in header.entries) {
                applyMetadata(target, entry)
            }
        }
        val primary = header.entries.firstOrNull() ?: return@withContext null
        ImportedVideo(
            cacheKey = primary.key,
            totalBytes = header.totalBytes,
            quality = primary.key.substringAfterLast(':').takeIf { ':' in primary.key }.orEmpty(),
        )
    }

    private fun manifestFor(cacheKey: String, sourceRoot: String): VideoCacheManifest? {
        if (cacheKey.isBlank()) return null
        val cache = caches.readCompleteDownloadCache(cacheKey, sourceRoot) ?: return null
        val keys = cache.keys
            .filter { key -> key == cacheKey || key.startsWith("$cacheKey|") }
            .sorted()
            .take(MAX_KEYS)
        if (keys.isEmpty()) return null
        val entries = keys.mapNotNull { key ->
            val spans = cache.getCachedSpans(key)
                .filter { span -> span.length > 0L && span.file?.isFile == true }
                .map { VideoCacheSpanRecord(it.position, it.length) }
                .sortedBy { it.position }
            if (spans.isEmpty()) return@mapNotNull null
            val metadata = cache.getContentMetadata(key)
            VideoCacheEntryRecord(
                key = key,
                contentLength = ContentMetadata.getContentLength(metadata).coerceAtLeast(0L),
                hlsMetadata = metadata.get(HlsDownloadSupport.METADATA_KEY, "")?.takeIf(String::isNotBlank),
                legacyHlsMetadata = metadata.get(HlsDownloadSupport.LEGACY_METADATA_KEY, "")?.takeIf(String::isNotBlank),
                redirectedUri = ContentMetadata.getRedirectedUri(metadata)?.toString(),
                spans = spans,
            )
        }
        if (entries.isEmpty()) return null
        val manifest = VideoCacheManifest(entries)
        if (manifest.totalBytes !in 1..MAX_PACKAGE_BYTES) return null
        return manifest
    }

    @OptIn(UnstableApi::class)
    private suspend fun copySpansOut(cache: SimpleCache, manifest: VideoCacheManifest, out: OutputStream) {
        val source = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(null)
            .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
            .createDataSource()
        val buffer = ByteArray(BUFFER_BYTES)
        try {
            for (entry in manifest.entries) {
                for (span in entry.spans) {
                    currentCoroutineContext().ensureActive()
                    val spec = DataSpec.Builder()
                        .setUri("https://raven.local/cache-export")
                        .setKey(entry.key)
                        .setPosition(span.position)
                        .setLength(span.length)
                        .build()
                    source.open(spec)
                    var remaining = span.length
                    while (remaining > 0L) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read < 0) throw IOException("离线视频缓存提前结束")
                        out.write(buffer, 0, read)
                        remaining -= read
                    }
                    source.close()
                }
            }
        } finally {
            runCatching { source.close() }
        }
    }

    private suspend fun importEntry(target: SimpleCache, entry: VideoCacheEntryRecord, input: InputStream) {
        if (entry.key.isBlank() || entry.spans.isEmpty()) {
            throw IOException("离线视频缓存条目无效")
        }
        var cursor = 0L
        for (span in entry.spans) {
            if (span.length <= 0L || span.position != cursor) throw IOException("离线视频分片不连续")
            cursor += span.length
        }
        if (entry.contentLength > 0L && cursor > entry.contentLength) throw IOException("离线视频分片越界")
        val existing = target.getCachedSpans(entry.key)
        val alreadyComplete = existing.size == entry.spans.size && existing.all { cached ->
            val expected = entry.spans.firstOrNull { it.position == cached.position && it.length == cached.length }
            expected != null && cached.file?.isFile == true && cached.file?.length() == cached.length
        }
        if (alreadyComplete) {
            skip(input, cursor)
            return
        }
        if (existing.isNotEmpty()) target.removeResource(entry.key)
        for (span in entry.spans) {
            currentCoroutineContext().ensureActive()
            val file = target.startFile(entry.key, span.position, span.length)
            DataOutputStream(BufferedOutputStream(file.outputStream(), BUFFER_BYTES)).use { out ->
                var remaining = span.length
                val buffer = ByteArray(BUFFER_BYTES)
                while (remaining > 0L) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw IOException("离线视频包提前结束")
                    out.write(buffer, 0, read)
                    remaining -= read
                }
                out.flush()
            }
            target.commitFile(file, span.length)
        }
    }

    private fun applyMetadata(target: SimpleCache, entry: VideoCacheEntryRecord) {
        val mutations = ContentMetadataMutations()
        if (entry.contentLength > 0L) ContentMetadataMutations.setContentLength(mutations, entry.contentLength)
        entry.hlsMetadata?.let { mutations.set(HlsDownloadSupport.METADATA_KEY, it) }
        entry.legacyHlsMetadata?.let { mutations.set(HlsDownloadSupport.LEGACY_METADATA_KEY, it) }
        entry.redirectedUri?.let { ContentMetadataMutations.setRedirectedUri(mutations, android.net.Uri.parse(it)) }
        target.applyContentMetadataMutations(entry.key, mutations)
    }

    private fun writeHeader(out: OutputStream, manifest: VideoCacheManifest) {
        val body = json.encodeToString(VideoCacheManifest.serializer(), manifest).toByteArray(Charsets.UTF_8)
        if (body.size !in 1..MAX_HEADER_BYTES) throw IOException("离线视频清单超限")
        out.write(MAGIC)
        DataOutputStream(out).apply {
            writeInt(body.size)
            write(body)
            flush()
        }
    }

    private fun readHeader(input: DataInputStream): VideoCacheManifest? {
        val magic = ByteArray(MAGIC.size)
        input.readFully(magic)
        if (!magic.contentEquals(MAGIC)) return null
        val length = input.readInt()
        if (length !in 1..MAX_HEADER_BYTES) return null
        val body = ByteArray(length)
        input.readFully(body)
        val manifest = json.decodeFromString(VideoCacheManifest.serializer(), body.toString(Charsets.UTF_8))
        if (manifest.entries.size !in 1..MAX_KEYS) return null
        if (manifest.totalBytes !in 1..MAX_PACKAGE_BYTES) return null
        return manifest
    }

    private fun skipHeader(input: InputStream) {
        val header = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        header.readFully(magic)
        if (!magic.contentEquals(MAGIC)) throw IOException("离线视频包标识无效")
        val length = header.readInt()
        if (length !in 1..MAX_HEADER_BYTES) throw IOException("离线视频包头长度无效")
        var remaining = length.toLong()
        val buffer = ByteArray(BUFFER_BYTES)
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("离线视频包头提前结束")
            remaining -= read
        }
    }

    private fun skip(input: InputStream, bytes: Long) {
        var remaining = bytes
        val buffer = ByteArray(BUFFER_BYTES)
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("离线视频包提前结束")
            remaining -= read
        }
    }

    private companion object {
        val MAGIC = ByteArray(8) { 0 }
        private const val MAX_HEADER_BYTES = 8 * 1024 * 1024
        private const val MAX_KEYS = 4096
        private const val MAX_PACKAGE_BYTES: Long = 64L * 1024 * 1024 * 1024
        private const val BUFFER_BYTES = 64 * 1024
    }
}
