@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/** Copies spans without replacing the destination cache's identity or matching entries. */
internal suspend fun copyDownloadCacheSpans(
    source: SimpleCache,
    target: SimpleCache,
    io: CoroutineDispatcher,
    onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit,
) {
    val migration = currentCoroutineContext()
    val destination = CacheDataSource.Factory()
        .setCache(target)
        .setUpstreamDataSourceFactory(readOnlyCacheDataSource(source))
        .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
    val keys = source.keys.toList()
    val totalBytes = keys.sumOf { key ->
        migration.ensureActive()
        source.copyableSpans(key).sumOf { it.length }
    }
    val verifyBuffer = ByteArray(64 * 1024)
    var copiedBytes = 0L
    for (key in keys) {
        migration.ensureActive()
        val length = ContentMetadata.getContentLength(source.getContentMetadata(key))
        val previousLength = ContentMetadata.getContentLength(target.getContentMetadata(key))
        check(length <= 0L || previousLength <= 0L || length == previousLength) {
            "同一视频的缓存长度不一致，已停止迁移"
        }
        val spans = source.copyableSpans(key)
        if (spans.isNotEmpty()) {
            if (length > 0L && previousLength == length && spansMatch(source, target, key, spans, verifyBuffer)) {
                copiedBytes += spans.sumOf { it.length }
                onProgress(copiedBytes, totalBytes)
            } else {
                migration.ensureActive()
                if (previousLength > 0L || target.getCachedSpans(key).isNotEmpty()) target.removeResource(key)
                for (span in spans) {
                    migration.ensureActive()
                    val spec = DataSpec.Builder()
                        .setUri("https://raven.local/cache-copy")
                        .setKey(key)
                        .setPosition(span.position)
                        .setLength(span.length)
                        .build()
                    copyCacheSpan(CacheWriter(destination.createDataSource(), spec, null, null), io)
                    copiedBytes += span.length
                    onProgress(copiedBytes, totalBytes)
                }
            }
        }
        migration.ensureActive()
        copyMetadata(source, target, key, length)
    }
}

private fun SimpleCache.copyableSpans(key: String): List<CacheSpan> =
    getCachedSpans(key).filter { span -> span.length > 0L && span.file?.isFile == true }

private suspend fun spansMatch(
    source: SimpleCache,
    target: SimpleCache,
    key: String,
    spans: List<CacheSpan>,
    buffer: ByteArray,
): Boolean {
    val migration = currentCoroutineContext()
    return spans.all { span ->
        migration.ensureActive()
        val from = digestCachedSpan(source, key, span, buffer)
        val to = digestCachedSpan(target, key, span, buffer)
        from != null && to != null && from.contentEquals(to)
    }
}

private suspend fun digestCachedSpan(cache: SimpleCache, key: String, span: CacheSpan, buffer: ByteArray): ByteArray? {
    val source = readOnlyCacheDataSource(cache).createDataSource()
    val migration = currentCoroutineContext()
    return try {
        tryMediaOperation("DownloadCache", "Could not verify cache span during migration") {
            if (!cache.isCached(key, span.position, span.length)) return null
            val spec = DataSpec.Builder()
                .setUri("https://raven.local/cache-verify")
                .setKey(key)
                .setPosition(span.position)
                .setLength(span.length)
                .build()
            source.open(spec)
            val digest = MessageDigest.getInstance("SHA-256")
            var remaining = span.length
            while (remaining > 0L) {
                migration.ensureActive()
                val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read == C.RESULT_END_OF_INPUT || read <= 0) return null
                digest.update(buffer, 0, read)
                remaining -= read
            }
            digest.digest()
        }
    } finally {
        tryMediaOperation("DownloadCache", "Could not close cache verification source", source::close)
    }
}

private suspend fun copyCacheSpan(writer: CacheWriter, io: CoroutineDispatcher) = coroutineScope {
    val copy = async(io) { runInterruptible { writer.cache() } }
    try {
        copy.await()
    } finally {
        // Wait for the writer to exit before releasing the migration lock.
        if (!copy.isCompleted) writer.cancel()
    }
}

private fun copyMetadata(source: SimpleCache, target: SimpleCache, key: String, length: Long) {
    val metadata = source.getContentMetadata(key)
    val mutations = ContentMetadataMutations()
    if (length > 0L) ContentMetadataMutations.setContentLength(mutations, length)
    for (metadataKey in listOf(HlsDownloadSupport.METADATA_KEY, HlsDownloadSupport.LEGACY_METADATA_KEY)) {
        metadata.get(metadataKey, "")?.takeIf { it.isNotBlank() }?.let { mutations.set(metadataKey, it) }
    }
    ContentMetadata.getRedirectedUri(metadata)?.let { ContentMetadataMutations.setRedirectedUri(mutations, it) }
    target.applyContentMetadataMutations(key, mutations)
}
