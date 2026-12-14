@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.cast

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.ContentMetadata
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.playback.HlsDownloadSupport
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.playback.readOnlyCacheDataSource
import com.raven.app.core.media.playback.tryMediaOperation
import java.io.File
import java.io.IOException
import okhttp3.Call

internal class LanCastMediaOpener private constructor(
    override val rootUri: String,
    override val isHls: Boolean,
    private val key: String? = null,
    private val lengthFor: (String) -> Long = { UNKNOWN },
    private val createSource: ((Call) -> Unit) -> DataSource,
) : LanCastSourceOpener {
    private val calls = mutableSetOf<Call>()
    private var closed = false

    override fun knownLength(uri: String): Long = lengthFor(uri)

    override fun open(uri: String, position: Long, length: Long): LanCastByteSource {
        synchronized(calls) {
            if (closed) throw IOException("投屏已断开")
        }
        var activeCall: Call? = null
        val source = createSource { call ->
            synchronized(calls) {
                if (closed) {
                    call.cancel()
                } else {
                    calls.add(call)
                    activeCall = call
                }
            }
        }
        val builder = DataSpec.Builder().setUri(uri).setPosition(position).setLength(length)
        if (key != null) builder.setKey(key)
        fun closeSource() {
            try {
                source.close()
            } finally {
                synchronized(calls) { activeCall?.let(calls::remove) }
            }
        }
        try {
            val opened = source.open(builder.build())
            val headers = source.responseHeaders
            val contentRange = header(headers, "Content-Range")
            val total = lengthFor(uri).takeIf { it >= 0 }
                ?: rangeTotal(contentRange)
                ?: header(headers, "Content-Length")?.toLongOrNull()?.takeIf { it >= 0 && contentRange == null }
                ?: opened.takeIf { it >= 0 && position == 0L && length < 0 }
                ?: UNKNOWN
            val lengthFromTotal = if (total >= 0) (total - position).coerceAtLeast(0) else UNKNOWN
            val available = listOf(opened, lengthFromTotal, length).filter { it >= 0 }.minOrNull() ?: UNKNOWN
            return object : LanCastByteSource {
                override val availableLength = available
                override val totalLength = total
                override val contentType = header(headers, "Content-Type")
                override val resolvedUri = source.uri?.toString()

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = source.read(buffer, offset, length)

                override fun close() = closeSource()
            }
        } catch (error: Throwable) {
            tryMediaOperation("LanCast", "Could not close relay data source after open failure", ::closeSource)
            if (error is HttpDataSource.InvalidResponseCodeException && error.responseCode == 416) {
                throw LanCastRangeException(rangeTotal(header(error.headerFields, "Content-Range")) ?: UNKNOWN)
            }
            if (error is IOException && DataSourceException.isCausedByPositionOutOfRange(error)) {
                throw LanCastRangeException(lengthFor(uri))
            }
            throw error
        }
    }

    override fun close() {
        synchronized(calls) {
            closed = true
            calls.forEach { it.cancel() }
            calls.clear()
        }
    }

    companion object {
        private const val UNKNOWN = LanCastByteSource.UNKNOWN_LENGTH
        private const val OFFLINE_PROGRESSIVE_URI = "https://raven.local/offline"

        fun prepare(
            context: Context,
            caches: DownloadCaches,
            transport: MediaTransportDataSourceFactory,
            source: LanCastSource,
        ): LanCastMediaOpener = when (source) {
            is LanCastSource.LocalFile -> {
                val uri = source.path.toUri()
                val file = when (uri.scheme) {
                    "file" -> uri.path?.let(::File)
                    null -> File(source.path)
                    "content" -> null
                    else -> throw IOException("不支持的本地视频地址")
                }
                if (file != null && (!file.isFile || !file.canRead())) throw IOException("本地视频文件不可用")
                val factory = DefaultDataSource.Factory(context.applicationContext)
                val localUri = file?.let(Uri::fromFile) ?: uri
                val length = file?.length() ?: context.contentResolver.openAssetFileDescriptor(localUri, "r")
                    ?.use { it.length } ?: UNKNOWN
                LanCastMediaOpener(
                    rootUri = localUri.toString(),
                    isHls = false,
                    lengthFor = { length },
                ) { factory.createDataSource() }
            }
            is LanCastSource.Cached -> {
                val cache = caches.readCompleteDownloadCache(source.cacheKey, source.sourceRoot)
                    ?: throw IOException("离线缓存不完整，无法投屏")
                val manifest = HlsDownloadSupport.hlsUri(cache, source.cacheKey)
                val hls = manifest != null
                val factory = readOnlyCacheDataSource(cache)
                val prefix = HlsDownloadSupport.cachePrefix(source.cacheKey)
                if (hls) factory.setCacheKeyFactory(HlsDownloadSupport.cacheKeyFactory(source.cacheKey))
                LanCastMediaOpener(
                    rootUri = manifest ?: OFFLINE_PROGRESSIVE_URI,
                    isHls = hls,
                    key = source.cacheKey.takeUnless { hls },
                    lengthFor = { uri ->
                        val key = if (hls) prefix + uri else source.cacheKey
                        ContentMetadata.getContentLength(cache.getContentMetadata(key))
                    },
                ) { factory.createDataSource() }
            }
            is LanCastSource.Remote -> {
                if (!LanCastHlsPlaylist.isHttpUrl(source.url)) throw IOException("在线投屏地址无效")
                val siteId = source.siteId ?: transport.resolvePlugin(null, source.url)?.id
                val hls = source.isHls || transport.resolveMimeTypeHint(siteId, source.url, source.mimeType) ==
                    androidx.media3.common.MimeTypes.APPLICATION_M3U8
                LanCastMediaOpener(source.url, hls) { capture ->
                    transport.createLanCastDataSource(siteId, source.headers, capture).createDataSource()
                }
            }
        }

        private fun rangeTotal(contentRange: String?): Long? =
            contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

        private fun header(headers: Map<String, List<String>>, name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }
}
