package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.sites.video.R34vSitePlugin.Companion.BASE_URL
import com.raven.app.sites.video.R34vSitePlugin.Companion.DESCRIPTOR
import com.raven.app.sites.video.R34vSitePlugin.Companion.inspectPageRestriction
import org.jsoup.nodes.Document

internal class R34vVideoSource(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long,
) : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail = loadDetail(url, allowCache = true)

    override suspend fun refreshDownloadStreams(url: String): List<VideoStream> {
        val detail = loadDetail(url, allowCache = false)
        return (detail.downloadStreams + detail.streams).distinct()
    }

    private suspend fun loadDetail(url: String, allowCache: Boolean): VideoDetail {
        val target = VideoSiteSupport.resolveAbsolute(BASE_URL, url)
            .takeIf { resolved ->
                val parsed = UrlSanitizer.parseUriOrNull(resolved)
                parsed != null && UrlSanitizer.isHttpsUrl(resolved) && DESCRIPTOR.matchesHost(parsed.host.orEmpty())
            }
            ?: throw SiteException.ParseError("无法识别 Rule34Video 视频地址", siteId = SiteId.R34V)
        val (response, html) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.R34V,
            url = target,
            allowCache = allowCache,
            rateLimitBackoffMs = rateLimitBackoffMs,
        )
        inspectPageRestriction(
            response = response,
            html = html,
            hasExpectedContent = html.contains("flashvars"),
            authRequiredMessage = "此视频需要登录后观看",
        )?.let { throw it }
        return NativePlayerPage.R34v.parse(html, target, BASE_URL) ?: R34vParser.parseDetail(html, target, BASE_URL)
    }
}

private val downloadQualityRegex = Regex("(\\d{3,4})p?\\.mp4", RegexOption.IGNORE_CASE)
private val qualityTextRegex = Regex("\\d{3,4}p", RegexOption.IGNORE_CASE)

internal fun parseR34vPlaybackStreams(fv: Map<String, String>, baseUrl: String): List<VideoStream> {
    val streamKeys = listOf("video_url", "video_alt_url", "video_alt_url2", "video_alt_url3", "video_alt_url4")
    return streamKeys.mapNotNull { key ->
        val rawUrl = fv[key]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, rawUrl)
        if (resolved.isBlank()) return@mapNotNull null
        val label = HtmlUrlCleaner.cleanText(fv["${key}_text"].orEmpty()).ifBlank { "原画" }
        val isHls = resolved.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        VideoStream(
            quality = label,
            label = label,
            url = resolved,
            isHls = isHls,
            mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
        )
    }.distinctBy { it.label }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }
}

internal fun parseR34vDownloadStreams(doc: Document, baseUrl: String): List<VideoStream> =
    r34vDownloads(doc.select("a[href*=download=true]").map { a ->
        val href = a.attr("href")
        val label = downloadQualityRegex.find(href)?.groupValues?.get(1)?.let { "${it}p" }
            ?: qualityTextRegex.find(a.text())?.value
            ?: "原画"
        href to label
    }, baseUrl)

internal fun r34vDownloads(candidates: List<Pair<String, String>>, baseUrl: String): List<VideoStream> =
    candidates.mapNotNull { (href, label) ->
        val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, href)
        val uri = UrlSanitizer.parseUriOrNull(resolved) ?: return@mapNotNull null
        if (VideoSiteSupport.queryParam(uri, "download") != "true") return@mapNotNull null
        VideoStream(
            quality = label,
            label = label,
            url = resolved,
            isHls = false,
            mimeTypeHint = "video/mp4",
            isSiteDownload = true,
        )
    }.distinctBy { it.label }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }
