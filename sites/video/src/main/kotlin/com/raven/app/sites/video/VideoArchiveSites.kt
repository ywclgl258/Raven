package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageRoutes
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoCardFields
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document

class JavGuruSitePlugin(http: HttpClientAdapter) : SitePlugin by VideoArchive(http, GuruRoutes)
class XasiatSitePlugin(http: HttpClientAdapter) : SitePlugin by VideoArchive(http, XasiatRoutes)

private abstract class VideoRoutes(
    site: SiteId,
    name: String,
    host: String,
    sections: List<SiteSectionSpec>,
    mediaDomains: Set<String>,
) : SitePageRoutes(
    SiteDescriptor(
        id = site, displayName = name, primaryKind = MediaKind.VIDEO, defaultHost = host,
        sections = sections,
        capabilities = setOf(
            SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH,
            SiteCapability.RELATED, SiteCapability.CHALLENGE_VERIFICATION,
        ),
        networkProfile = SiteNetworkProfile(
            referer = "https://$host/", mediaReferer = "https://$host/",
            mediaDomains = mediaDomains + host.removePrefix("www."), useBrowserChallengeHtml = true,
        ),
    ),
) {
    val base = descriptor.baseUrl
    private val whitespaceRegex = Regex("\\s+")
    protected val emptySearchMarkers = listOf(
        "no results", "no videos", "nothing found", "nothing matched", "there is no data in this list",
        "沒有找到", "没有找到", "找不到", "暫無", "暂无",
    )
    open fun resolvePlayback(http: HttpClientAdapter, page: VideoHtmlPage, detail: VideoDetail, sourceId: String?) = flowOf(detail)
    open fun acceptsUrl(expected: String, actual: String): Boolean = resolve(actual) == resolve(expected)

    protected fun isInterstitial(html: String): Boolean =
        html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)

    protected fun normalizeSearchTerm(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(whitespaceRegex, "-").trim('-')

    open fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(119, html)?.let { return it }
        if (isInterstitial(html)) return false
        return html.contains("list-videos", ignoreCase = true) ||
            html.contains("thumb-holder", ignoreCase = true) ||
            html.contains("video-item", ignoreCase = true) ||
            html.contains("grid1", ignoreCase = true) ||
            html.contains("inside-article", ignoreCase = true) ||
            html.contains("<article", ignoreCase = true) ||
            html.contains("entry-title", ignoreCase = true) ||
            html.contains("wp-content", ignoreCase = true) ||
            html.contains("no-results", ignoreCase = true) ||
            html.contains("empty-content", ignoreCase = true) ||
            emptySearchMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun video(url: String) = resolve(url) as? ResolvedLink.Video
    fun feed(section: String, page: Int, query: String? = null) =
        ResolvedLink.Feed(FeedRequest(descriptor.id, section, page = page, query = query))
}

private object GuruRoutes : VideoRoutes(
    SiteId.JAV_GURU, "JAV.GURU", "jav.guru", listOf(SiteSectionSpec("latest", "最新发布")),
    mediaDomains = setOf("cdn.javguru.cc") + GuruMirror.entries.flatMap { it.domains },
) {
    private val playback = JavGuruPlayback(descriptor)

    override fun resolvePlayback(http: HttpClientAdapter, page: VideoHtmlPage, detail: VideoDetail, sourceId: String?): Flow<VideoDetail> {
        // JavGuruPlayback accepts nodes only. Adapt the native picker fields without parsing markup.
        val picker = page.snippet(14) {
            val nodes = Document(page.location)
            repeat(count(8)) {
                nodes.appendElement("a").attr("class", "wp-btn-iframe__shortcode")
                    .attr("data-localize", text()).text("STREAM " + text())
            }
            while (hasRemaining()) nodes.appendElement("script").appendChild(DataNode(text()))
            nodes
        }
        if (picker == null) throw SiteException.ParseError("未能解析 JAV.GURU 播放线路", descriptor.id)
        return playback.resolve(http, picker, detail, sourceId)
    }

    override fun feedUrl(request: FeedRequest): String? {
        if (request.section !in listOf(null, "latest") && request.query.isNullOrBlank()) return null
        VideoFeedRoute.JavGuru.url(request, base)?.let { return it }
        val page = if (request.page > 1) "page/${request.page}/" else ""
        val query = request.query?.trim().orEmpty()
        return "$base/$page" + if (query.isBlank()) "" else "?s=${HtmlUrlCleaner.encodeQueryParam(query)}"
    }

    override fun acceptsUrl(expected: String, actual: String): Boolean {
        if (super.acceptsUrl(expected, actual)) return true
        val expectedTerm = searchTerm(expected) ?: return false
        val actualTerm = searchTerm(actual) ?: return false
        return expectedTerm == actualTerm
    }

    private fun searchTerm(url: String): Pair<String, Int>? {
        val uri = descriptor.pageUriOrNull(url) ?: return null
        val path = uri.rawPath.trim('/').split('/').filter(String::isNotEmpty)
        val query = VideoSiteSupport.queryParam(uri, "s")?.takeIf(String::isNotBlank)
            ?: if (path.firstOrNull() == "search" && path.size >= 2) {
                HtmlUrlCleaner.decodePathSegment(path[1])
            } else {
                null
            }
            ?: return null
        val page = path.indexOf("page").takeIf { it >= 0 && it + 1 < path.size }
            ?.let { path.getOrNull(it + 1)?.toIntOrNull() }
            ?: path.lastOrNull()?.toIntOrNull()?.takeIf { path.size > 1 && path[path.size - 2] == "page" }
            ?: 1
        return normalizeSearchTerm(query) to page
    }

    override fun parse(uri: URI): ResolvedLink? {
        val path = uri.rawPath.trim('/').split('/').filter(String::isNotEmpty)
        val query = VideoSiteSupport.queryParam(uri, "s")
        if (path.isEmpty()) return feed("latest", 1, query)
        if (path.size == 2 && path.first() == "page") {
            return path.last().toIntOrNull()?.takeIf { it > 0 }?.let { feed("latest", it, query) }
        }
        val id = path.first().toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
        if (path.size > 2) return null
        return ResolvedLink.Video(descriptor.id, id, "$base/${path.joinToString("/")}/")
    }
}

private object XasiatRoutes : VideoRoutes(
    SiteId.XASIAT, "Xasiat", "www.xasiat.com",
    listOf("latest-updates" to "最新更新", "most-popular" to "热门", "top-rated" to "高分")
        .map { (key, title) -> SiteSectionSpec(key, title, groupTitle = "分区") },
    mediaDomains = setOf("pic.xascdn.li"),
) {
    override fun acceptsUrl(expected: String, actual: String): Boolean {
        if (super.acceptsUrl(expected, actual)) return true
        val expectedFeed = resolve(expected) as? ResolvedLink.Feed ?: return false
        val actualFeed = resolve(actual) as? ResolvedLink.Feed ?: return false
        val expectedQuery = expectedFeed.request.query ?: return false
        val actualQuery = actualFeed.request.query ?: return false
        return expectedFeed.request.page == actualFeed.request.page &&
            normalizeSearchTerm(expectedQuery) == normalizeSearchTerm(actualQuery)
    }

    override fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        val section = request.section ?: descriptor.sections.first().id
        if (query == "." || query == "..") return null
        VideoFeedRoute.Xasiat.url(request, base) {
            text(descriptor.sections.firstOrNull { it.id == section }?.id.orEmpty())
        }?.let { return it }
        val path = if (query.isNotBlank()) "search/${HtmlUrlCleaner.encodePathSegment(query)}"
            else descriptor.sections.find { it.id == section }?.id ?: return null
        return "$base/$path/" + if (request.page > 1) "${request.page}/" else ""
    }

    override fun parse(uri: URI): ResolvedLink? {
        val path = uri.rawPath.trim('/').split('/').filter(String::isNotEmpty)
        if (path.isEmpty()) return feed("latest-updates", 1)
        if (path.first() == "videos" && path.size in 2..3) {
            val id = path[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            return ResolvedLink.Video(descriptor.id, id.toString(), "$base/${path.joinToString("/")}/")
        }
        val search = path.first() == "search"
        val query = if (search) HtmlUrlCleaner.decodePathSegment(path.getOrNull(1) ?: return null) else null
        val section = if (search) "latest-updates" else descriptor.sections.find { it.id == path.first() }?.id ?: return null
        val count = if (search) 2 else 1
        if (path.size == count) return feed(section, 1, query)
        if (path.size != count + 1) return null
        return path.last().toIntOrNull()?.takeIf { it > 0 }?.let { feed(section, it, query) }
    }
}

private class VideoArchive(private val http: HttpClientAdapter, override val linkResolver: VideoRoutes) :
    SitePlugin, FeedSource, SearchSource, VideoSource {
    override val descriptor = linkResolver.descriptor
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this
    override val videoSource: VideoSource = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val first = descriptor.sections.first()
        val request = FeedRequest(id, first.id, language = language)
        return VideoSiteSupport.buildHomeFeed(id, first.title, loadFeed(request), request)
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = linkResolver.requireFeedUrl(request)
        val page = try {
            http.fetchVideoPage(
                descriptor, url, true,
                recognizesPage = linkResolver::recognizesPage,
                acceptsUrl = { linkResolver.acceptsUrl(url, it) },
                parser = parser.listingParser.takeIf { request.query.isNullOrBlank() },
            )
        } catch (notFound: SiteException.NotFound) {
            if (!request.query.isNullOrBlank()) {
                return FeedPage(items = emptyList(), totalPages = 1, title = request.query)
            }
            throw notFound
        }
        val query = request.query?.trim().orEmpty()
        val empty = if (query.isNotEmpty()) page.emptyListing(menu = false) else null
        val native = empty ?: parser.parse(page.html, page.baseUrl, page.frame) { nativeCard(it, page.baseUrl) }
        if (native == null) throw SiteException.ParseError("未找到可识别的视频列表", id)
        val section = request.section ?: descriptor.sections.first().id
        val title = request.query ?: descriptor.sections.firstOrNull { it.id == section }?.title
        return numberedFeedPage(native.items, request.page, linkResolver.lastPage(native.links, request), title, page.fromCache)
    }

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    private val parser = if (linkResolver === GuruRoutes) VideoBrowse.JavGuru else VideoBrowse.Xasiat

    private fun nativeCard(card: VideoBrowseCard, location: String): MediaItem? {
        val (link, work) = card.links.firstNotNullOfOrNull { link ->
            linkResolver.video(link.href)?.let { link to it }
        } ?: return null
        val title = card.title.ifBlank { link.title }.ifBlank { card.fallback }.ifBlank { link.label }
        if (title.isBlank()) return null
        val cover = card.images.firstNotNullOfOrNull { descriptor.publicMediaUrl(location, it) }
        return MediaItem(
            id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover.orEmpty(),
            durationSeconds = card.duration, extra = card.extra,
        )
    }

    override suspend fun loadVideoDetail(url: String): VideoDetail = playbackDetails(url).last()

    override fun playbackDetails(url: String): Flow<VideoDetail> = discover(url, null)

    override suspend fun retryPlaybackSource(url: String, sourceId: String): VideoDetail? {
        if (linkResolver !== GuruRoutes || GuruMirror.entries.none { it.name == sourceId }) return null
        return discover(url, sourceId).last()
    }

    private fun discover(url: String, sourceId: String?): Flow<VideoDetail> = flow {
        val work = linkResolver.video(url) ?: throw SiteException.Unsupported("无效的视频链接", id)
        val page = http.fetchVideoPage(
            descriptor, work.canonicalUrl, false,
            recognizesPage = linkResolver::recognizesPage,
            acceptsUrl = { linkResolver.video(it)?.id == work.id },
        )
        val native = parser.detail(page.withResolvedBase()) { nativeCard(it, page.baseUrl) }
        if (native == null || native.covers.size != 3) throw SiteException.ParseError("未找到视频标题", id)
        val meta = native.schema
        val title = VideoCardFields.title(native.title, meta?.title)
        if (title.isBlank()) throw SiteException.ParseError("未找到视频标题", id)
        val (image, poster, still) = native.covers
        val cover = listOf(image, meta?.thumbnailUrl, poster, still)
            .firstNotNullOfOrNull { descriptor.publicMediaUrl(page.location, it) }
        val item = MediaItem(
            id, work.id, work.canonicalUrl, MediaKind.VIDEO, title, cover.orEmpty(),
            durationSeconds = meta?.durationSeconds, views = meta?.views, dateLabel = meta?.uploadDate,
        )
        val streams = streams(page, work.id)
        val players = if (streams.isEmpty()) listOf(ExternalPlayerLink("打开原网页", work.canonicalUrl)) else emptyList()
        val detail = VideoDetail(
            item, meta?.description.orEmpty(), streams, externalPlayers = players,
            related = native.related.asSequence().filter { it.id != work.id }.take(24).toList(),
        )
        emitAll(linkResolver.resolvePlayback(http, page, detail, sourceId))
    }

    private fun streams(page: VideoHtmlPage, workId: String): List<VideoStream> {
        val sources = page.snippet(13) {
            buildList<NativeVideoSource> {
                repeat(count(4)) { addAll(videoSources()) }
                repeat(count(4)) { addAll(configSources(text())) }
                while (hasRemaining()) {
                    val work = VideoSiteSupport.resolveAbsolute(page.location, text())
                    val content = text()
                    if (linkResolver.video(work)?.id == workId) add(NativeVideoSource(content))
                }
            }
        }
        if (sources == null) throw SiteException.ParseError("未能解析视频来源", id)
        return sources.mapNotNull { source ->
            val url = descriptor.publicMediaUrl(page.location, source.url) ?: return@mapNotNull null
            nativeVideoStream(url, source.declaredType, source.quality)
        }.distinctBy { it.url }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.label) }
    }

    private fun configSources(data: String): List<NativeVideoSource> =
        checkNotNull(RustParsers.parseText(128, data) {
            buildList<NativeVideoSource> {
                while (hasRemaining()) {
                    val url = JsExtractor.unescapeJsString(text())
                    val quality = JsExtractor.unescapeJsString(text())
                    add(NativeVideoSource(url, quality = quality))
                }
            }
        }) { "Rust op 128 unavailable" }
}
