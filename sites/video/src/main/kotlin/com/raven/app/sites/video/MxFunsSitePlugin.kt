package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl
import java.net.URI
import java.util.Locale

class MxFunsSitePlugin(http: HttpClientAdapter) : SitePlugin by MxFuns(http) {
    companion object {
        internal val searchSlugRegex = Regex("^([^-]*(?:-(?!---------)[^-]*)*)----------(\\d*)---$")
        internal val emptyMarkers = listOf(
            "没有找到", "沒有找到", "找不到", "暂无", "暫無", "无结果", "無結果",
            "no results", "nothing found", "not found",
        )
        private val whitespaceRegex = Regex("\\s+")

        internal fun normalizeSearch(raw: String): String =
            raw.trim().lowercase(Locale.ROOT).replace(whitespaceRegex, " ").replace(" ", "-").trim('-')

        internal fun playerParser(link: AnimeLink) = SitePageParser(138) {
            text(link.series)
            text(link.source)
            int(link.episode)
        }

        internal fun nativePlayerUrl(html: String, link: AnimeLink, frame: ByteArray? = null): String? =
            playerParser(link).decode(html, frame) {
                if (hasRemaining()) NativeVideoResult(text()) else NativeVideoResult.invalid(138)
            }?.value

        internal fun recognizesPage(html: String): Boolean {
            VideoSiteParsing.recognizesPage(121, html)?.let { return it }
            if (html.contains("Just a moment", ignoreCase = true) ||
                html.contains("Checking your browser", ignoreCase = true) ||
                html.contains("cf-mitigated", ignoreCase = true) ||
                html.contains("系统安全验证", ignoreCase = true)
            ) return false
            return html.contains("data-original", ignoreCase = true) ||
                html.contains("/anime/", ignoreCase = true) ||
                html.contains("/type/", ignoreCase = true) ||
                html.contains("playlist", ignoreCase = true) ||
                html.contains("player_aaaa", ignoreCase = true) ||
                html.contains("class=\"pagination", ignoreCase = true) ||
                html.contains("<h1", ignoreCase = true) ||
                emptyMarkers.any { html.contains(it, ignoreCase = true) }
        }
    }
}

private class MxFuns(http: HttpClientAdapter) : AnimeSite(
    http, SiteId.MXFUNS, "MX动漫", "www.mxfuns.com",
    listOf(
        SiteSectionSpec("1", "日漫"), SiteSectionSpec("2", "国漫"), SiteSectionSpec("5", "动画"),
        SiteSectionSpec("24", "剧场"), SiteSectionSpec("4", "特摄"), SiteSectionSpec("3", "美漫"),
    ),
    setOf(
        "as.cfhls.top", "v.fengbao14.com", "v.lzcdn31.com", "cdn.yzzy31-play.com",
        "cdn.yzzyvip-29.com", "vip.ffzy-plays.com", "cdn.ryplay12.com",
    ),
) {
    override fun feedUrl(request: FeedRequest): String? {
        VideoFeedRoute.MxFuns.url(request, base) {
            text(section(request.section)?.id.orEmpty())
        }?.let { return it }
        val query = request.query?.trim().orEmpty()
        val page = request.page.takeIf { it > 1 }?.toString().orEmpty()
        if (query.isNotEmpty()) {
            val term = HtmlUrlCleaner.encodePathSegment(query).replace("-", "%2D")
            return "$base/search/$term----------$page---.html"
        }
        val type = section(request.section)?.id ?: return null
        val suffix = if (page.isEmpty()) "" else "-$page"
        return "$base/type/$type$suffix.html"
    }

    override fun listing(uri: URI): FeedRequest? {
        val raw = uri.rawPath.orEmpty().split('/').filter(String::isNotEmpty)
        if (raw.isEmpty()) return FeedRequest(id, descriptor.sections.first().id)
        if (raw.size != 2 || !raw[1].endsWith(".html")) return null
        val rawSlug = raw[1].removeSuffix(".html")
        if (raw[0] == "search") {
            val match = MxFunsSitePlugin.searchSlugRegex.matchEntire(rawSlug) ?: return null
            val term = HtmlUrlCleaner.decodeUrlComponent(match.groupValues[1]).trim()
            if (term.isBlank()) return null
            val page = match.groupValues[2].ifBlank { "1" }
            return FeedRequest(id, query = term, page = page.positiveInt() ?: return null)
        }
        if (raw[0] != "type") return null
        val path = VideoSiteSupport.pathSegments(uri)
        val slug = path.last().removeSuffix(".html")
        val type = section(slug.substringBefore('-')) ?: return null
        return FeedRequest(id, type.id, page = slug.substringAfter('-', "1").positiveInt() ?: return null)
    }

    private fun String.positiveInt() = toIntOrNull()?.takeIf { it > 0 }

    override fun videoLink(uri: URI): AnimeLink? {
        val path = VideoSiteSupport.pathSegments(uri)
        if (path.firstOrNull() != "anime" || !path.last().endsWith(".html")) return null
        val key = path[1].removeSuffix(".html")
        if (key.isBlank() || !key.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return null
        if (path.size == 2) return AnimeLink(key)
        if (path.size != 5 || path[2] != "play") return null
        val line = path[3].positiveInt() ?: return null
        return AnimeLink(key, line.toString(), path.last().removeSuffix(".html").positiveInt() ?: return null)
    }

    override fun videoUrl(link: AnimeLink): String {
        val part = if (link.source.isBlank()) "" else "/play/${link.source}/${link.episode}"
        return "$base/anime/${link.series}$part.html"
    }

    private fun acceptsUrl(expected: String, actual: String): Boolean {
        if (resolve(actual) == resolve(expected)) return true
        val expectedFeed = resolve(expected) as? ResolvedLink.Feed ?: return false
        val actualFeed = resolve(actual) as? ResolvedLink.Feed ?: return false
        val expectedQuery = expectedFeed.request.query ?: return false
        val actualQuery = actualFeed.request.query ?: return false
        return expectedFeed.request.page == actualFeed.request.page &&
            MxFunsSitePlugin.normalizeSearch(expectedQuery) == MxFunsSitePlugin.normalizeSearch(actualQuery)
    }

    private suspend fun page(url: String, cache: Boolean = true, parser: SitePageParser? = null): VideoHtmlPage =
        http.fetchVideoPage(
            descriptor, url, cache,
            recognizesPage = MxFunsSitePlugin::recognizesPage,
            acceptsUrl = { actual -> acceptsUrl(url, actual) },
            parser = parser,
        ).also { page ->
            if (page.html.contains("<title", ignoreCase = true) && page.snippet(15) { flag() } == true) {
                throw SiteException.Forbidden(true, "MX动漫需要访问验证", id)
            }
        }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = requireFeedUrl(request)
        val query = request.query?.trim().orEmpty()
        val parser = if (query.isEmpty()) VideoBrowse.MxFuns else VideoBrowse.MxFunsSearch
        val response = page(url, parser = parser.listingParser)
        val cached = response.fromCache
        val native = parser.parse(response.html, response.baseUrl, response.frame) { card ->
            val uri = descriptor.pageUriOrNull(card.links.first().href) ?: return@parse null
            val link = videoLink(uri)?.takeIf { it.source.isEmpty() } ?: return@parse null
            val title = card.title.ifBlank { card.fallback }.ifBlank { return@parse null }
            val raw = card.images.firstOrNull { it.isNotBlank() }.orEmpty()
            val poster = descriptor.publicMediaUrl(base, raw.replace("//upload/", "/upload/")).orEmpty()
            MediaItem(
                id, link.series, videoUrl(link), MediaKind.VIDEO, title, poster,
                dateLabel = card.dates.firstOrNull(),
            )
        }
        if (native == null) throw SiteException.ParseError("未找到 MX 动漫列表", id)
        val pages = lastPage(native.links, request)
        return numberedFeedPage(native.items, request.page, pages, request.query ?: section(request.section)?.title, cached)
    }

    override suspend fun series(key: String): AnimeSeries {
        val url = videoUrl(AnimeLink(key))
        val parser = SitePageParser(185)
        val page = page(url, parser = parser)
        val series = parser.decode(page.html, page.frame) {
            val title = text()
            val poster = descriptor.publicMediaUrl(base, text()).orEmpty()
            val description = text()
            val names = buildMap<String, String> { repeat(count(8)) { put(text(), text()) } }
            val anchors = List(count(8)) { text() to text() }
            val rawBase = if (hasRemaining()) text() else ""
            val linkBase = if (rawBase.isBlank()) page.location else VideoSiteSupport.resolveAbsolute(page.location, rawBase)
            val links = anchors.mapNotNull { (raw, label) ->
                val target = VideoSiteSupport.resolveAbsolute(linkBase, raw)
                descriptor.pageUriOrNull(target)?.let { it to label }
            }
            val item = MediaItem(id, key, url, MediaKind.VIDEO, title, poster)
            AnimeSeries(item, description, episodeList(key, names, links), preferredLine = "优质")
        }
        if (series == null) {
            throw SiteException.ParseError("未找到番剧标题", id)
        }
        return series
    }

    private fun episodeList(key: String, names: Map<String, String>, links: List<Pair<URI, String>>): List<Episode> {
        val episodes = RustParsers.request(133, {
            text(key)
            int(names.size)
            names.forEach { (number, line) ->
                text(number)
                text(line)
            }
            int(links.size)
            links.forEach { (uri, label) ->
                strings(VideoSiteSupport.pathSegments(uri))
                text(label)
            }
        }) { episodes(key) }
        if (episodes == null) throw SiteException.ParseError("番剧选集解析失败", id)
        return episodes
    }

    override suspend fun stream(link: AnimeLink): VideoStream? {
        val response = page(videoUrl(link), cache = false, parser = MxFunsSitePlugin.playerParser(link))
        val url = MxFunsSitePlugin.nativePlayerUrl(response.html, link, response.frame)
        return if (url.isNullOrEmpty()) null else media(url)
    }
}
