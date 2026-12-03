package com.raven.app.core.media.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.ravenSiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.WebVttSpriteParser
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.roundToInt

/** Owns the seek preview sources and cache for one loaded video. */
class SeekPreviewController internal constructor(
    private val context: Context,
    private val http: HttpClientAdapter,
    private val siteId: SiteId,
    private val localDecoder: LocalSeekPreviewDecoder?,
    private val dispatchers: AppDispatchers,
) {
    val hasLocalDecoder: Boolean get() = localDecoder != null

    private val mutex = Mutex()
    // Both preview sources share the same frame limit.
    private val frames = LruCache<FrameKey, Bitmap>(MAX_CACHED_FRAMES)
    private var trackUrl: String? = null
    private var track: Track? = null
    private var sheet: SpriteSheet? = null
    private var closed = false

    /** Returns null when the player should show just the scrub time. */
    suspend fun frameAt(positionMs: Long, durationMs: Long, vttUrl: String?): Bitmap? =
        withContext(dispatchers.io) {
            val clampedPositionMs = positionMs.coerceIn(0L, if (durationMs > 0L) durationMs - 1L else Long.MAX_VALUE)
            mutex.withLock {
                if (closed) return@withLock null
                localDecoder?.let { decoder ->
                    val framePosition = LocalSeekPreviewDecoder.framePosition(clampedPositionMs, Long.MAX_VALUE)
                    val key = FrameKey.Local(framePosition)
                    frames.get(key)?.let { return@withLock it }
                    val bitmap = decoder.frameAt(framePosition)
                    if (bitmap != null) {
                        frames.put(key, bitmap)
                        return@withLock bitmap
                    }
                }
                if (vttUrl.isNullOrBlank()) return@withLock null
                if (trackUrl != vttUrl) {
                    sheet = null
                    track = loadTrack(vttUrl)
                    trackUrl = vttUrl
                }
                val currentTrack = track ?: return@withLock null
                val cue = currentTrack.timeline.cueAt(clampedPositionMs) ?: return@withLock null
                val spriteUrl = currentTrack.baseUrl.resolve(cue.spriteUrl) ?: return@withLock null
                val key = FrameKey.Sprite(spriteUrl, cue.rect)
                frames.get(key)?.let { return@withLock it }
                if (sheet?.url != spriteUrl) {
                    sheet = null
                    sheet = SpriteSheet(spriteUrl, loadSheet(spriteUrl))
                }
                val bitmap = sheet?.bitmap ?: return@withLock null
                crop(bitmap, cue.rect)?.also { frames.put(key, it) }
            }
        }

    suspend fun close() = withContext(NonCancellable + dispatchers.io) {
        mutex.withLock {
            if (closed) return@withLock
            closed = true
            frames.clear()
            sheet = null
            track = null
            localDecoder?.close()
        }
    }

    private suspend fun loadTrack(url: String): Track? {
        if (url.toHttpUrlOrNull() == null) return null
        val response = suspendRunCatching {
            http.execute(
                SiteHttpRequest(
                    url = url,
                    siteId = siteId,
                    kind = SiteRequestKind.MEDIA,
                    headers = mapOf("Accept" to "text/vtt, */*;q=0.8"),
                    allowCache = false,
                ),
            )
        }.getOrNull() ?: return null
        if (!response.isSuccessful) return null
        val responseUrl = response.finalUrl.toHttpUrlOrNull() ?: return null
        return Track(responseUrl, WebVttSpriteParser.parse(response.bodyText()))
    }

    private suspend fun loadSheet(url: HttpUrl): Bitmap? {
        val request = ImageRequest.Builder(context)
            .data(url.toString())
            .ravenSiteId(siteId)
            .size(Size.ORIGINAL)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        // VTT coordinates are in source pixels, so a sampled image has incompatible bounds.
        if (result.isSampled) return null
        return (result.image as? BitmapImage)?.bitmap
    }

    private fun crop(sprite: Bitmap, rect: WebVttSpriteParser.SpriteRect): Bitmap? {
        if (!rect.fitsWithin(sprite.width, sprite.height)) return null
        val scale = minOf(1f, PREVIEW_WIDTH.toFloat() / rect.width, PREVIEW_HEIGHT.toFloat() / rect.height)
        val width = (rect.width * scale).roundToInt().coerceAtLeast(1)
        val height = (rect.height * scale).roundToInt().coerceAtLeast(1)
        val frame = createBitmap(width, height)
        Canvas(frame).drawBitmap(
            sprite,
            Rect(rect.x, rect.y, rect.x + rect.width, rect.y + rect.height),
            Rect(0, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return frame
    }

    private data class Track(val baseUrl: HttpUrl, val timeline: WebVttSpriteParser.Timeline)
    private data class SpriteSheet(val url: HttpUrl, val bitmap: Bitmap?)

    private sealed interface FrameKey {
        data class Local(val positionMs: Long) : FrameKey
        data class Sprite(val url: HttpUrl, val rect: WebVttSpriteParser.SpriteRect) : FrameKey
    }

    companion object {
        internal const val PREVIEW_WIDTH = 160
        internal const val PREVIEW_HEIGHT = 90
        private const val MAX_CACHED_FRAMES = 12
    }
}
