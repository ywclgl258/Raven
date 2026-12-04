@file:Suppress("UnsafeOptInUsageError")

package com.raven.app.core.media.playback

import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import com.raven.app.core.common.log.RavenLog
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

/** Stages only cache holes. Existing spans can be reused only when their bytes match. */
internal class VideoCacheImport(
    private val cache: SimpleCache,
    private val root: File,
    private val context: CoroutineContext,
) : AutoCloseable {
    private class StagedSpan(val hole: CacheSpan, val length: Long) {
        lateinit var file: File
        var installed: File? = null
    }

    private val spans = ArrayList<StagedSpan>()
    private val metadata = LinkedHashMap<String, ContentMetadataMutations>()
    private var stagingDir: File? = null
    private val buffer = ByteArray(64 * 1024)
    private val comparisonBuffer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(buffer.size) }

    fun stage(input: DataInputStream, manifest: VideoCacheManifest, primary: VideoCacheEntryRecord) {
        for (entry in manifest.entries) {
            context.ensureActive()
            val oldLength = ContentMetadata.getContentLength(cache.getContentMetadata(entry.key))
            val length = contentLength(entry, primary)
            if (oldLength >= 0L && (entry.spans.last().end > oldLength || (length > 0L && length != oldLength))) {
                throw IOException("本地视频缓存长度与传入包不符")
            }
            for (span in entry.spans) stageRange(input, entry.key, span)
        }
        if (input.read() != -1) throw IOException("离线视频包大小与清单不符")
    }

    private fun stageRange(input: DataInputStream, key: String, span: VideoCacheSpanRecord) {
        var position = span.position
        while (position < span.end) {
            context.ensureActive()
            val remaining = span.end - position
            val cached = cache.startReadWriteNonBlocking(key, position, remaining)
                ?: throw IOException("本地正在写入同一视频缓存")
            val length = if (cached.isOpenEnded) remaining else minOf(remaining, cached.position + cached.length - position)
            if (cached.isCached) {
                compare(input, cached, position, length)
            } else {
                val pending = StagedSpan(cached, length).also { spans.add(it) }
                pending.file = File(stagingFolder(), "${spans.size}.span")
                pending.file.outputStream().use { out ->
                    readBytes(input, length) { count -> out.write(buffer, 0, count) }
                }
            }
            position += length
        }
    }

    private fun compare(input: DataInputStream, cached: CacheSpan, position: Long, length: Long) {
        val file = cached.file ?: throw IOException("本地视频缓存文件丢失")
        val comparison = comparisonBuffer
        RandomAccessFile(file, "r").use { existing ->
            existing.seek(position - cached.position)
            readBytes(input, length) { count ->
                existing.readFully(comparison, 0, count)
                for (index in 0 until count) {
                    if (buffer[index] != comparison[index]) throw IOException("本地视频缓存与传入包内容不符")
                }
            }
        }
    }

    private inline fun readBytes(input: DataInputStream, length: Long, consume: (Int) -> Unit) {
        var remaining = length
        while (remaining > 0L) {
            context.ensureActive()
            val count = minOf(buffer.size.toLong(), remaining).toInt()
            input.readFully(buffer, 0, count)
            consume(count)
            remaining -= count
        }
    }

    private fun stagingFolder(): File {
        stagingDir?.let { return it }
        val folder = File(root, ".raven-video-import-${UUID.randomUUID()}")
        if (!folder.mkdir()) throw IOException("无法创建离线视频暂存目录")
        stagingDir = folder
        return folder
    }

    fun commit(manifest: VideoCacheManifest, primary: VideoCacheEntryRecord) = synchronized(cache) {
        for (span in spans) {
            val file = cache.startFile(span.hole.key, span.hole.position, span.length)
            if (!span.file.renameTo(file)) throw IOException("无法提交离线视频分片")
            span.installed = file
            cache.commitFile(file, span.length)
        }
        // Cached bytes may have been removed by the user or the download worker during staging.
        for (entry in manifest.entries) {
            if (entry.spans.any { !cache.isCached(entry.key, it.position, it.length) }) {
                throw IOException("本地视频缓存已更改，请重试")
            }
            applyMetadata(entry, primary)
        }
    }

    private fun applyMetadata(entry: VideoCacheEntryRecord, primary: VideoCacheEntryRecord) {
        val previous = cache.getContentMetadata(entry.key)
        val oldLength = ContentMetadata.getContentLength(previous)
        val length = contentLength(entry, primary)
        val changes = ContentMetadataMutations()
        val restore = ContentMetadataMutations()
        if (length > 0L && length != oldLength) {
            ContentMetadataMutations.setContentLength(changes, length)
            ContentMetadataMutations.setContentLength(restore, oldLength)
        }
        fun updateText(key: String, value: String?) {
            val old = previous.get(key, null as String?)
            if (old == value) return
            if (value == null) changes.remove(key) else changes.set(key, value)
            if (old == null) restore.remove(key) else restore.set(key, old)
        }
        updateText(HlsDownloadSupport.METADATA_KEY, entry.hlsMetadata)
        updateText(HlsDownloadSupport.LEGACY_METADATA_KEY, entry.legacyHlsMetadata)
        updateText(ContentMetadata.KEY_REDIRECTED_URI, entry.redirectedUri)
        if (changes.editedValues.isEmpty() && changes.removedValues.isEmpty()) return
        metadata[entry.key] = restore
        cache.applyContentMetadataMutations(entry.key, changes)
    }

    private fun contentLength(entry: VideoCacheEntryRecord, primary: VideoCacheEntryRecord): Long =
        if (entry === primary && entry.hlsMetadata == null && entry.legacyHlsMetadata == null && entry.contentLength <= 0L) {
            entry.spans.last().end
        } else {
            entry.contentLength
        }

    fun rollback(failure: Throwable) = synchronized(cache) {
        for ((key, restore) in metadata) {
            rollbackStep(failure) { cache.applyContentMetadataMutations(key, restore) }
        }
        val installed = spans.filter { it.installed != null }.groupBy { it.hole.key }
        for ((key, entries) in installed) {
            rollbackStep(failure) {
                val files = entries.mapTo(HashSet()) { it.installed }
                for (span in cache.getCachedSpans(key)) {
                    if (span.file in files) cache.removeSpan(span)
                }
            }
            for (entry in entries) {
                val file = requireNotNull(entry.installed)
                if (file.exists() && !file.delete()) {
                    failure.addSuppressed(IOException("无法删除未提交的离线视频分片"))
                    RavenLog.w("VideoCacheImport", "Could not delete uncommitted video span")
                }
            }
        }
    }

    private inline fun rollbackStep(failure: Throwable, restore: () -> Unit) {
        runCatching(restore).onFailure { error ->
            if (error !== failure) failure.addSuppressed(error)
            RavenLog.w("VideoCacheImport", "Could not roll back imported video cache data", error)
        }
    }

    override fun close() {
        try {
            spans.forEach { cache.releaseHoleSpan(it.hole) }
        } finally {
            if (stagingDir?.deleteRecursively() == false) RavenLog.w("VideoCacheImport", "Could not remove import staging")
        }
    }
}
