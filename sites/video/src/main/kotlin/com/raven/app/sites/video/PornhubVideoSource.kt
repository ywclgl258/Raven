package com.raven.app.sites.video

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.Jsoup

internal fun buildPornhubVideoSource(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
): VideoSource = object : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val key = PornhubSitePlugin.extractViewKey(url)
            ?: throw SiteException.ParseError("无法识别 Pornhub 视频地址", siteId = SiteId.PORNHUB)
        val target = "${PornhubSitePlugin.BASE_URL}/view_video.php?viewkey=$key"
        val (_, html) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.PORNHUB,
            url = target,
            rateLimitBackoffMs = rateLimitBackoffMs,
        )
        val native = NativePlayerPage.Pornhub.parse(html, target, PornhubSitePlugin.BASE_URL)
        val doc by lazy(LazyThreadSafetyMode.NONE) { Jsoup.parse(html, target) }
        val rawStreams = native?.streams ?: PornhubSitePlugin.extractStreams(doc)
        val streams = if (rawStreams.isNotEmpty() && rawStreams.all { PornhubParser.isGetMediaEndpoint(it.url) }) {
            resolveGetMediaEndpoints(http, rateLimitBackoffMs, rawStreams, target).ifEmpty { rawStreams }
        } else {
            rawStreams
        }
        if (streams.isEmpty()) {
            throw SiteException.ParseError("详情页没有播放地址，可能需要登录或站点已改版", siteId = SiteId.PORNHUB)
        }
        return native?.copy(streams = streams, downloadStreams = streams.filterNot { it.isHls })
            ?: PornhubSitePlugin.parseDetail(doc, target, PornhubSitePlugin.BASE_URL, streams)
    }
}

private suspend fun resolveGetMediaEndpoints(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
    endpoints: List<VideoStream>,
    refererUrl: String,
): List<VideoStream> {
    val resolved = coroutineScope {
        val permits = Semaphore(3)
        endpoints.distinctBy { it.url }.map { ep ->
            async { permits.withPermit { loadEndpoint(http, rateLimitBackoffMs, ep, refererUrl) } }
        }.awaitAll().flatten()
    }
    return resolved.distinctBy { it.label }.sortedWith(
        compareByDescending<VideoStream> { it.isHls }
            .thenByDescending { VideoSiteSupport.parseStreamHeight(it.label) },
    )
}

private suspend fun loadEndpoint(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
    ep: VideoStream,
    refererUrl: String,
): List<VideoStream> = suspendRunCatching {
    val (_, body) = VideoSiteSupport.fetchApiText(
        http = http,
        siteId = SiteId.PORNHUB,
        url = ep.url,
        headers = mapOf("Referer" to refererUrl),
        allowCache = false,
        rateLimitBackoffMs = rateLimitBackoffMs,
    )
    PornhubParser.parseGetMediaJson(body)
}.onFailure { error ->
    RavenLog.w("VideoSource", "Stream endpoint unavailable (${error.javaClass.simpleName})")
}.getOrNull().orEmpty()
