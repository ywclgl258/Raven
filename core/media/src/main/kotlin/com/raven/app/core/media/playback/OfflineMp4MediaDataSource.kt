@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.media.MediaDataSource
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.SimpleCache

/** Positional decoder reads from a complete cache entry without opening a network upstream. */
internal class OfflineMp4MediaDataSource(
    cache: SimpleCache,
    private val cacheKey: String,
    private val totalLength: Long,
) : MediaDataSource() {
    private val factory = readOnlyCacheDataSource(cache)

    override fun getSize(): Long = totalLength

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0L || position >= totalLength) return -1
        val toRead = minOf(size.toLong(), totalLength - position).toInt()
        val source = factory.createDataSource()
        return try {
            val spec = DataSpec.Builder()
                .setUri("https://raven.local/offline-preview")
                .setKey(cacheKey)
                .setPosition(position)
                .setLength(toRead.toLong())
                .build()
            source.open(spec)
            var totalRead = 0
            while (totalRead < toRead) {
                val read = source.read(buffer, offset + totalRead, toRead - totalRead)
                if (read == C.RESULT_END_OF_INPUT) break
                totalRead += read
            }
            if (totalRead == 0) -1 else totalRead
        } finally {
            tryMediaOperation("SeekPreview", "Could not close offline preview source", source::close)
        }
    }

    override fun close() = Unit
}
