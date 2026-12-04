package com.raven.app.core.media.playback

import android.os.SystemClock
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.network.awaitResponse
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8

/**
 * Real media CDN throughput prober using the shared pre-built `MEDIA` [OkHttpClient]
 * (zero per-request client construction).
 */
class MediaBandwidthProber(
    private val mediaClient: OkHttpClient,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    enum class StartupPolicy { BASELINE, BUDGETED }

    data class ProbeResult(
        val kbps: Int,
        val bytes: Long,
        val elapsedMs: Long,
        val httpStatus: Int,
        val isPlaylist: Boolean,
    ) {
        val trustedKbps: Int? get() = kbps.takeIf { !isPlaylist && bytes >= MIN_TRUSTED_BYTES && it > 0 }
        val recommendedQuality: String? get() = trustedKbps?.let(StreamSelector::recommendedLabel)
        val summary: String
            get() {
                val speed = trustedKbps
                val read = "HTTP $httpStatus · $bytes B / $elapsedMs ms"
                return when {
                    isPlaylist -> "$read · 已读取 HLS 播放列表，未测量媒体分片吞吐"
                    speed == null -> "$read · 样本不足，未测得媒体吞吐"
                    else -> {
                        val mbPerSec = String.format(Locale.US, "%.2f", speed / 8.0 / 1024.0)
                        "$read · 约 $speed kbps（$mbPerSec MB/s）"
                    }
                }
            }
    }

    suspend fun measureStartup(
        siteId: SiteId,
        stream: VideoStream,
        policy: StartupPolicy = StartupPolicy.BUDGETED,
    ): ProbeResult? {
        val hook = siteRegistryProvider().get(siteId)?.mediaTransportHook ?: MediaTransportHook.None
        if (stream.isHls || HlsDownloadSupport.isHlsUrl(stream.url, hook)) return null
        return try {
            when (policy) {
                StartupPolicy.BASELINE -> measure(siteId, stream, SAMPLE_BYTES)
                StartupPolicy.BUDGETED -> withTimeoutOrNull(STARTUP_TIMEOUT_MS) {
                    measure(siteId, stream, STARTUP_SAMPLE_BYTES)
                }
            }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun measure(
        siteId: SiteId,
        stream: VideoStream,
        limitBytes: Long = SAMPLE_BYTES,
    ): ProbeResult = withContext(dispatchers.io) {
        require(limitBytes > 0L) { "limitBytes must be positive" }
        val hook = siteRegistryProvider().get(siteId)?.mediaTransportHook ?: MediaTransportHook.None
        val playlistUrl = stream.isHls || HlsDownloadSupport.isHlsUrl(stream.url, hook)
        val requestBuilder = Request.Builder()
            .url(stream.url)
            .tag(
                SiteRequestTag::class.java,
                SiteRequestTag(
                    siteId = siteId,
                    siteRequest = SiteHttpRequest(
                        url = stream.url,
                        siteId = siteId,
                        kind = SiteRequestKind.MEDIA,
                        headers = stream.headers,
                    ),
                ),
            )
            .header("Cache-Control", "no-store")
        for ((name, value) in stream.headers) {
            if (!name.equals("Authorization", ignoreCase = true) && !name.equals("Cookie", ignoreCase = true)) {
                requestBuilder.header(name, value)
            }
        }
        if (!playlistUrl) {
            requestBuilder.header("Range", "bytes=0-${limitBytes - 1}")
        }
        val call = mediaClient.newCall(requestBuilder.build())
        val response = call.awaitResponse()
        response.use { res ->
            if (!res.isSuccessful) throw IOException("媒体探测 HTTP ${res.code}")
            val source = res.body?.source() ?: throw IOException("媒体没有响应体")
            val startedMs = clockMs()
            val playlist = playlistUrl ||
                HlsDownloadSupport.isHlsUrl(res.request.url.toString(), hook) ||
                LinkSpeedEstimator.isPlaylistContentType(res.header("Content-Type")) ||
                (limitBytes >= HLS_HEADER.size && source.rangeEquals(0, HLS_HEADER))
            val ctx = currentCoroutineContext()
            var total = 0L
            val buffer = ByteArray(64 * 1024)
            while (total < limitBytes) {
                ctx.ensureActive()
                val read = source.read(buffer, 0, minOf(buffer.size.toLong(), limitBytes - total).toInt())
                if (read < 0) break
                total += read
            }
            if (total == 0L) throw IOException("媒体没有返回任何字节")
            val elapsedMs = (clockMs() - startedMs).coerceAtLeast(1L)
            val kbps = ((total * 8L) / elapsedMs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            ProbeResult(
                kbps = kbps,
                bytes = total,
                elapsedMs = elapsedMs,
                httpStatus = res.code,
                isPlaylist = playlist,
            )
        }
    }

    companion object {
        const val SAMPLE_BYTES: Long = 1024L * 1024L
        const val MIN_TRUSTED_BYTES: Long = 128L * 1024L
        const val STARTUP_SAMPLE_BYTES: Long = MIN_TRUSTED_BYTES
        const val STARTUP_TIMEOUT_MS: Long = 2_000L
        private val HLS_HEADER = "#EXTM3U".encodeUtf8()
    }
}
