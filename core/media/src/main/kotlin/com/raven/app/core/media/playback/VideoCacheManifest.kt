package com.raven.app.core.media.playback

import kotlinx.serialization.Serializable

internal const val VIDEO_CACHE_MAX_KEYS = 4096
internal const val VIDEO_CACHE_MAX_BYTES = 64L * 1024L * 1024L * 1024L

@Serializable
internal data class VideoCacheSpanRecord(val position: Long, val length: Long) {
    val end: Long get() = position + length
}

@Serializable
internal data class VideoCacheEntryRecord(
    val key: String,
    val contentLength: Long = 0L,
    val hlsMetadata: String? = null,
    val legacyHlsMetadata: String? = null,
    val redirectedUri: String? = null,
    val spans: List<VideoCacheSpanRecord> = emptyList(),
) {
    fun covers(position: Long, length: Long): Boolean {
        if (position < 0L || length <= 0L || position > Long.MAX_VALUE - length) return false
        val end = position + length
        val first = spans.binarySearchBy(position) { it.position }
        var index = if (first >= 0) first else -first - 2
        var cursor = position
        while (index in spans.indices) {
            val span = spans[index++]
            if (span.position > cursor) return false
            cursor = span.end
            if (cursor >= end) return true
        }
        return false
    }
}

@Serializable
internal data class VideoCacheManifest(val entries: List<VideoCacheEntryRecord> = emptyList()) {
    val totalBytes: Long get() = entries.sumOf { entry -> entry.spans.sumOf { it.length } }

    /** Returns the selected primary entry once every key, byte range, and snapshot has been checked. */
    fun validate(expectedKey: String, payloadBytes: Long): VideoCacheEntryRecord? {
        if (!validVideoCacheKey(expectedKey) || payloadBytes !in 1..VIDEO_CACHE_MAX_BYTES) return null
        if (entries.size !in 1..VIDEO_CACHE_MAX_KEYS) return null
        val prefix = "$expectedKey|"
        val indexed = HashMap<String, VideoCacheEntryRecord>(entries.size)
        var remaining = payloadBytes
        for (entry in entries) {
            if (entry.key != expectedKey && !(entry.key.startsWith(prefix) && entry.key.length > prefix.length)) return null
            if (entry.key.any(Char::isISOControl) || indexed.put(entry.key, entry) != null) return null
            if (entry.key != expectedKey && (entry.hlsMetadata != null || entry.legacyHlsMetadata != null)) return null
            if (entry.contentLength < -1L || entry.spans.isEmpty()) return null
            var end = 0L
            for (span in entry.spans) {
                if (span.position < end || span.length !in 1..remaining || span.position > Long.MAX_VALUE - span.length) {
                    return null
                }
                end = span.end
                remaining -= span.length
            }
            if (entry.contentLength > 0L && end > entry.contentLength) return null
        }
        if (remaining != 0L) return null
        val primary = indexed[expectedKey] ?: return null
        val snapshots = listOfNotNull(primary.hlsMetadata, primary.legacyHlsMetadata)
        if (snapshots.isEmpty()) {
            val length = primary.contentLength.takeIf { it > 0 } ?: primary.spans.last().end
            return primary.takeIf { it.covers(0, length) }
        }
        if (!primary.covers(0, 1)) return null
        val snapshotsValid = snapshots.all { raw ->
            HlsDownloadSupport.validateSnapshot(raw, expectedKey) { key, position, length ->
                indexed[key]?.covers(position, length) == true
            }
        }
        return primary.takeIf { snapshotsValid }
    }
}

// The pipe separates a download from its stream keys. It must not appear in a primary key.
internal fun validVideoCacheKey(key: String): Boolean = key.isNotBlank() && '|' !in key && key.none(Char::isISOControl)
