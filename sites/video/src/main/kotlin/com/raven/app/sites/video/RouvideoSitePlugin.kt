package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jsoup.nodes.Document

/**
 * rou.video (`rou.video`) — TanStack Start SSR video site.
 *
 * Decodes `ev` base64 + byte-offset `-k` payload via [RouPngProtocol] -> `/api/hls/<id>`,
 * and exposes [RouPngProtocol.transportHook] on [mediaTransportHook] for PNG `roUd` unwrapping.
 */
class RouvideoSitePlugin @JvmOverloads constructor(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long = 1_000L,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    override val mediaTransportHook: MediaTransportHook = RouPngProtocol.transportHook

    override val feedSource: FeedSource = RouvideoFeedSource(http, rateLimitBackoffMs)

    override val searchSource: SearchSource = object : SearchSource {
        override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
        override suspend fun search(request: FeedRequest): FeedPage =
            feedSource.loadFeed(request)
        override val supportedScopes: Set<SearchScope> = setOf(SearchScope.ALL, SearchScope.TAG)
        override val supportedFilters: Set<AdvancedFilterField> = descriptor.supportedFilters
        override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
            listOf(FeedSort.NEWEST)
    }

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            val canonical = canonicalVideoUrl(url)
                ?: throw SiteException.ParseError("无法识别 rou.video 作品地址", siteId = SiteId.ROUVIDEO)
            val (_, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.ROUVIDEO,
                url = canonical,
                rateLimitBackoffMs = rateLimitBackoffMs,
            )
            val evInfo = extractEvPlaybackInfo(html, BASE_URL)
            if (evInfo.streams.isEmpty()) {
                throw SiteException.ParseError("详情页没有播放地址，站点可能已改版或该片需要会员", siteId = SiteId.ROUVIDEO)
            }
            val page = VideoHtmlPage(html, canonical, false)
            val fields = RouvideoParser.nativeFields(page)
                ?: throw SiteException.ParseError("rou.video 详情页解析失败", SiteId.ROUVIDEO)
            return RouvideoParser.parseDetail(fields, canonical, BASE_URL, evInfo.streams, evInfo.thumbVttUrl, evInfo)
        }
    }

    override val directorySource: DirectorySource = RouvideoDirectorySource(http, rateLimitBackoffMs)

    override val linkResolver: LinkResolver = RouvideoLinkResolver()

    companion object {
        const val BASE_URL: String = "https://rou.video"
        private val videoUrlRegex = Regex("\"videoUrl\"\\s*:\\s*\"([^\"]+)\"")
        private val thumbVttRegex = Regex("\"thumbVTTUrl\"\\s*:\\s*\"([^\"]+)\"")
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        val DESCRIPTOR: SiteDescriptor = RouvideoModels.DESCRIPTOR

        /**
         * Decodes TanStack Start `ev` base64 + byte-offset `-k` payload via [RouPngProtocol]
         * to extract `/api/hls/<id>`, optional `thumbVTTUrl`, and fallback video metadata.
         */
        internal fun extractEvPlaybackInfo(html: String, baseUrl: String = BASE_URL): EvPlaybackInfo {
            var videoPath: String? = null
            var vttPath: String? = null
            var evDuration: Int? = null
            var evViews: Long? = null
            var evDate: String? = null
            var evPoster: String? = null

            val ev = RouPngProtocol.extractEvFromHtml(html)
            if (ev != null) {
                val decoded = runCatching { RouPngProtocol.decodeEv(ev.first, ev.second) }.getOrNull()
                if (!decoded.isNullOrBlank()) {
                    val obj = runCatching { json.parseToJsonElement(decoded) as? JsonObject }.getOrNull()
                    if (obj != null) {
                        videoPath = (obj["videoUrl"] as? JsonPrimitive)?.contentOrNull
                        vttPath = (obj["thumbVTTUrl"] as? JsonPrimitive)?.contentOrNull
                        evDuration = (obj["duration"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
                            ?: VideoSiteSupport.parseDurationSeconds((obj["duration"] as? JsonPrimitive)?.contentOrNull)
                        evViews = (obj["views"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L }
                            ?: (obj["viewCount"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L }
                        evDate = VideoSiteSupport.extractDateLabel(
                            (obj["createdAt"] as? JsonPrimitive)?.contentOrNull
                                ?: (obj["publishedAt"] as? JsonPrimitive)?.contentOrNull,
                        )
                        evPoster = (obj["poster"] as? JsonPrimitive)?.contentOrNull
                            ?: (obj["coverUrl"] as? JsonPrimitive)?.contentOrNull
                    }
                    if (videoPath.isNullOrBlank()) {
                        videoPath = videoUrlRegex.find(decoded)?.groupValues?.get(1)?.let(JsExtractor::unescapeJsString)
                    }
                    if (vttPath.isNullOrBlank()) {
                        vttPath = thumbVttRegex.find(decoded)?.groupValues?.get(1)?.let(JsExtractor::unescapeJsString)
                    }
                }
            }

            if (videoPath.isNullOrBlank()) {
                videoPath = videoUrlRegex.find(html)?.groupValues?.get(1)?.let(JsExtractor::unescapeJsString)
            }
            if (vttPath.isNullOrBlank()) {
                vttPath = thumbVttRegex.find(html)?.groupValues?.get(1)?.let(JsExtractor::unescapeJsString)
            }

            val resolvedStreamUrl = VideoSiteSupport.resolveAbsolute(baseUrl, videoPath)
            val resolvedVttUrl = VideoSiteSupport.resolveAbsolute(baseUrl, vttPath).ifBlank { null }
            val streams = if (resolvedStreamUrl.isBlank()) {
                emptyList()
            } else {
                val isHls = RouPngProtocol.isRouHlsUrl(resolvedStreamUrl)
                listOf(
                    VideoStream(
                        quality = "auto",
                        label = "自动",
                        url = resolvedStreamUrl,
                        isHls = isHls,
                        mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
                    ),
                )
            }
            return EvPlaybackInfo(
                streams = streams,
                thumbVttUrl = resolvedVttUrl,
                durationSeconds = evDuration,
                views = evViews,
                dateLabel = evDate,
                posterUrl = evPoster,
            )
        }

        fun extractStreamsAndVtt(html: String, baseUrl: String = BASE_URL): Pair<List<VideoStream>, String?> {
            val info = extractEvPlaybackInfo(html, baseUrl)
            return info.streams to info.thumbVttUrl
        }

        fun resolveFeedUrl(request: FeedRequest, baseUrl: String = BASE_URL): String =
            RouvideoRoutes.resolveFeedUrl(request, baseUrl)

        fun feedTitle(request: FeedRequest): String =
            RouvideoRoutes.feedTitle(request)

        fun canonicalVideoUrl(raw: String, baseUrl: String = BASE_URL): String? =
            RouvideoRoutes.canonicalVideoUrl(raw, baseUrl)

        fun extractSeriesId(raw: String, baseUrl: String = BASE_URL): String? =
            RouvideoRoutes.extractSeriesId(raw, baseUrl)

        fun parseCards(doc: Document, baseUrl: String = BASE_URL): List<MediaItem> =
            RouvideoParser.parseCards(doc, baseUrl)

        fun parseDetail(
            doc: Document,
            canonicalUrl: String,
            baseUrl: String,
            streams: List<VideoStream>,
            seekPreviewVttUrl: String?,
        ): VideoDetail = RouvideoParser.parseDetail(doc, canonicalUrl, baseUrl, streams, seekPreviewVttUrl)

        internal fun parseDetail(
            doc: Document,
            canonicalUrl: String,
            baseUrl: String,
            streams: List<VideoStream>,
            seekPreviewVttUrl: String?,
            evInfo: EvPlaybackInfo?,
        ): VideoDetail = RouvideoParser.parseDetail(
            doc,
            canonicalUrl,
            baseUrl,
            streams,
            seekPreviewVttUrl,
            evInfo,
        )

        fun totalPages(doc: Document, currentPage: Int): Int = RouvideoRoutes.totalPages(doc, currentPage)

        fun looksEmpty(doc: Document): Boolean = RouvideoRoutes.looksEmpty(doc)
    }
}
