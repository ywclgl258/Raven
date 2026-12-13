@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.raven.app.core.media.playback

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.StorageLayout
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One imported offline video, ready to be surfaced as a completed download. */
data class ImportedVideo(
    val cacheKey: String,
    val totalBytes: Long,
    val quality: String,
)

/**
 * Packs offline Media3 spans with a manifest. A download uses its primary cache key and may
 * also have adaptive stream entries such as `downloadId|hls|<uri>`.
 */
class VideoCachePackager(
    private val caches: DownloadCaches,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    fun isCached(cacheKey: String, sourceRoot: String): Boolean =
        cacheKey.isNotBlank() && caches.isCached(cacheKey, sourceRoot)

    fun totalBytes(cacheKey: String, sourceRoot: String): Long =
        manifestFor(cacheKey, sourceRoot)?.totalBytes ?: 0L

    suspend fun export(cacheKey: String, sourceRoot: String, target: File, expectedBytes: Long = 0L): Boolean =
        withContext(dispatchers.io) {
            val manifest = manifestFor(cacheKey, sourceRoot) ?: return@withContext false
            if (expectedBytes != 0L && manifest.totalBytes != expectedBytes) return@withContext false
            BufferedOutputStream(target.outputStream(), BUFFER_BYTES).use { out ->
                writeHeader(out, manifest)
                copySpansOut(caches.readCache(cacheKey, sourceRoot), manifest, out)
            }
            true
        }

    /** Validates and stages the selected package before publishing cache spans and their download record. */
    suspend fun import(
        packageFile: File,
        expectedKey: String,
        expectedBytes: Long,
        layout: StorageLayout,
        publish: suspend (ImportedVideo) -> Unit,
    ): Boolean = withContext(dispatchers.io) {
        packageFile.inputStream().use { source ->
            val input = DataInputStream(source.buffered(BUFFER_BYTES))
            val (manifest, primary) = readHeader(input, source.channel.size(), expectedKey, expectedBytes)
                ?: return@withContext false
            val context = currentCoroutineContext()
            context.ensureActive()
            val target = caches.downloadCache(layout.root.absolutePath)
            VideoCacheImport(target, layout.root, context).use { staged ->
                try {
                    staged.stage(input, manifest, primary)
                    context.ensureActive()
                    withContext(NonCancellable) {
                        staged.commit(manifest, primary)
                        publish(ImportedVideo(primary.key, manifest.totalBytes, primary.key.substringAfterLast(':', "")))
                    }
                } catch (failure: Throwable) {
                    staged.rollback(failure)
                    throw failure
                }
            }
        }
        true
    }

    private fun manifestFor(cacheKey: String, sourceRoot: String): VideoCacheManifest? {
        if (!validVideoCacheKey(cacheKey)) return null
        val cache = caches.readCompleteDownloadCache(cacheKey, sourceRoot) ?: return null
        val prefix = "$cacheKey|"
        val keys = cache.keys.asSequence()
            .filter { key -> key == cacheKey || key.startsWith(prefix) }
            .take(VIDEO_CACHE_MAX_KEYS + 1)
            .sorted()
            .toList()
        if (keys.size !in 1..VIDEO_CACHE_MAX_KEYS) return null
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
        val manifest = VideoCacheManifest(entries)
        return manifest.takeIf { it.validate(cacheKey, it.totalBytes) != null }
    }

    private suspend fun copySpansOut(cache: SimpleCache, manifest: VideoCacheManifest, out: OutputStream) {
        val source = readOnlyCacheDataSource(cache)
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
            tryMediaOperation("VideoCachePackager", "Could not close exported cache source", source::close)
        }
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

    private fun readHeader(
        input: DataInputStream,
        packageBytes: Long,
        expectedKey: String,
        expectedBytes: Long,
    ): Pair<VideoCacheManifest, VideoCacheEntryRecord>? {
        return try {
            val magic = ByteArray(MAGIC.size)
            input.readFully(magic)
            if (!magic.contentEquals(MAGIC)) return null
            val length = input.readInt()
            if (length !in 1..MAX_HEADER_BYTES) return null
            val payloadBytes = packageBytes - MAGIC.size - Int.SIZE_BYTES - length
            if (payloadBytes !in 1..VIDEO_CACHE_MAX_BYTES || (expectedBytes != 0L && expectedBytes != payloadBytes)) return null
            val body = ByteArray(length)
            input.readFully(body)
            val manifest = json.decodeFromString(VideoCacheManifest.serializer(), body.toString(Charsets.UTF_8))
            val primary = manifest.validate(expectedKey, payloadBytes) ?: return null
            manifest to primary
        } catch (_: EOFException) {
            RavenLog.w("VideoCachePackager", "Incomplete video cache header")
            null
        } catch (_: SerializationException) {
            RavenLog.w("VideoCachePackager", "Cannot decode video cache manifest")
            null
        }
    }

    private companion object {
        val MAGIC = ByteArray(8)
        private const val MAX_HEADER_BYTES = 8 * 1024 * 1024
        private const val BUFFER_BYTES = 64 * 1024
    }
}
