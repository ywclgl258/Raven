package com.raven.app.sites.video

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
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeString
import java.net.URI
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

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

        internal fun recognizesPage(html: String): Boolean {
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

    private suspend fun document(url: String, cache: Boolean = true): Pair<Document, Boolean> {
        val result = http.fetchVideoDocument(
            descriptor, url, cache,
            recognizesPage = MxFunsSitePlugin::recognizesPage,
            acceptsUrl = { actual -> acceptsUrl(url, actual) },
        )
        if ("系统安全验证" in result.first.title()) throw SiteException.Forbidden(true, "MX动漫需要访问验证", id)
        return result
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val url = requireFeedUrl(request)
        val (doc, cached) = document(url)
        val query = request.query?.trim().orEmpty()
        val explicitEmpty = query.isNotEmpty() && run {
            val docText = doc.text()
            MxFunsSitePlugin.emptyMarkers.any { docText.contains(it, ignoreCase = true) }
        }
        val items = if (explicitEmpty) {
            emptyList()
        } else {
            val scope = doc.selectFirst(".stui-vodlist, .myui-vodlist, .vodlist, main, #content") ?: doc
            scope.select("a[href][data-original], a[href]:has(img)").mapNotNull(::card).distinctBy { it.id }
        }
        if (items.isEmpty() && (query.isEmpty() || !explicitEmpty)) {
            throw SiteException.ParseError("未找到 MX 动漫列表", id)
        }
        val pages = lastPage(doc.select("a[href]").eachAttr("abs:href"), request)
        return numberedFeedPage(items, request.page, pages, request.query ?: section(request.section)?.title, cached)
    }

    private fun cover(node: Element): String {
        val raw = node.attr("data-original").ifBlank { node.attr("src") }
        return descriptor.publicMediaUrl(base, raw.replace("//upload/", "/upload/")).orEmpty()
    }

    private fun card(node: Element): MediaItem? {
        val link = descriptor.pageUriOrNull(node.absUrl("href"))?.let(::videoLink) ?: return null
        if (link.source.isNotEmpty()) return null
        val image = node.selectFirst("img") ?: node
        val title = node.attr("title").ifBlank { image.attr("alt") }.ifBlank { return null }
        return MediaItem(
            id, link.series, videoUrl(link), MediaKind.VIDEO, title, cover(image),
            dateLabel = node.select("span b").last()?.text(),
        )
    }

    override suspend fun series(key: String): AnimeSeries {
        val url = videoUrl(AnimeLink(key))
        val doc = document(url).first
        val title = doc.selectFirst("h1")?.text()?.takeIf(String::isNotBlank)
            ?: throw SiteException.ParseError("未找到番剧标题", id)
        val poster = doc.selectFirst("img[data-original]")?.let(::cover).orEmpty()
        val item = MediaItem(id, key, url, MediaKind.VIDEO, title, poster)
        val names = doc.select("a[href^=#playlist]").associate {
            it.attr("href").removePrefix("#playlist") to it.ownText()
        }
        val episodes = doc.select("a[href*=/play/]").mapNotNull { a ->
            val link = descriptor.pageUriOrNull(a.absUrl("href"))?.let(::videoLink) ?: return@mapNotNull null
            if (link.series != key || link.source.isBlank() || a.text() == "立即播放") return@mapNotNull null
            val name = names[link.source].orEmpty().ifBlank { "线路 ${link.source}" }
            Episode(link, name, a.text().ifBlank { "第${link.episode}集" })
        }.distinctBy { it.link }
        val description = doc.selectFirst("p.desc")?.text().orEmpty().removePrefix("简介：")
        return AnimeSeries(item, description, episodes, preferredLine = "优质")
    }

    override suspend fun stream(link: AnimeLink): VideoStream? {
        val doc = document(videoUrl(link), cache = false).first
        val json = doc.select("script:not([src])").firstNotNullOfOrNull {
            JsExtractor.extractBraceObject(it.data(), "player_aaaa=")
        } ?: return null
        val player = parseJson(json)
        if (player.safeString("id") != link.series || player.safeString("sid") != link.source ||
            player.safeInt("nid") != link.episode
        ) return null
        val raw = player.safeString("url")
        val url = when (player.safeInt("encrypt")) {
            0 -> raw
            1 -> HtmlUrlCleaner.decodeUrlComponent(raw)
            else -> return null
        }
        return media(url)
    }
}
