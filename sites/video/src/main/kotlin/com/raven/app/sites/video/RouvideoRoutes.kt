package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.pageUriOrNull
import org.jsoup.nodes.Document

/**
 * rou.video feed/detail URL construction, id extraction, and pager helpers.
 */
internal object RouvideoRoutes {
    fun resolveFeedUrl(request: FeedRequest, baseUrl: String = RouvideoSitePlugin.BASE_URL): String {
        VideoFeedRoute.Rouvideo.url(request, baseUrl)?.let { return it }
        val base = baseUrl.trimEnd('/')
        val page = request.page.coerceAtLeast(1)
        fun paged(url: String): String = appendPageQuery(url, page)

        val query = request.query?.trim().orEmpty()
        val category = request.category?.trim().orEmpty()
        val section = request.section?.trim().orEmpty()

        if (query.isNotEmpty()) {
            return when (request.scope) {
                SearchScope.TAG -> if (RouvideoModels.seriesIdOnlyRegex.matches(query)) {
                    paged("$base/s/${HtmlUrlCleaner.encodePathSegment(query)}")
                } else {
                    paged("$base/v?tag=${HtmlUrlCleaner.encodeQueryParam(query)}")
                }
                else -> paged("$base/search?q=${HtmlUrlCleaner.encodeQueryParam(query)}")
            }
        }
        if (category.isNotEmpty()) {
            if (section == "t") return paged("$base/t/${HtmlUrlCleaner.encodePathSegment(category)}")
            return paged("$base/v?tag=${HtmlUrlCleaner.encodeQueryParam(category)}")
        }
        val path = section.ifBlank { "home" }.trim('/')
        return paged("$base/$path")
    }

    fun feedTitle(request: FeedRequest): String {
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) {
            return if (request.scope == SearchScope.TAG) {
                if (RouvideoModels.seriesIdOnlyRegex.matches(query)) "系列影片" else "标签 · $query"
            } else {
                query
            }
        }
        val cat = request.category?.trim().orEmpty()
        if (cat.isNotEmpty()) return cat
        val sec = request.section?.trim().orEmpty()
        return RouvideoSitePlugin.DESCRIPTOR.sections.firstOrNull { it.id == sec }?.title ?: "全部影片"
    }

    fun canonicalVideoUrl(raw: String, baseUrl: String = RouvideoSitePlugin.BASE_URL): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("/")) "${baseUrl.trimEnd('/')}$raw" else raw.trim()
        val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!RouvideoSitePlugin.DESCRIPTOR.matchesHost(host)) return null
        val match = RouvideoModels.videoPathRegex.find(uri.rawPath.orEmpty()) ?: return null
        return "${baseUrl.trimEnd('/')}/v/${match.groupValues[1]}"
    }

    fun extractSeriesId(raw: String, baseUrl: String = RouvideoSitePlugin.BASE_URL): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("/")) "${baseUrl.trimEnd('/')}$raw" else raw.trim()
        val uri = UrlSanitizer.parseUriOrNull(candidate) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!RouvideoSitePlugin.DESCRIPTOR.matchesHost(host)) return null
        return RouvideoModels.seriesPathRegex.find(uri.rawPath.orEmpty())?.groupValues?.get(1)
    }

    fun totalPages(doc: Document, currentPage: Int): Int {
        RouvideoCatalog.pages(doc)?.let { return it.coerceAtLeast(currentPage) }
        return totalPages(doc.location(), doc.select("a[href*=page=]").eachAttr("abs:href"), currentPage)
    }

    fun totalPages(location: String, links: List<String>, currentPage: Int): Int {
        val site = RouvideoSitePlugin.DESCRIPTOR
        val current = site.pageUriOrNull(location) ?: return currentPage
        val filters = VideoSiteSupport.parseQueryParams(current) - "page"
        return links.mapNotNull { link ->
            val uri = site.pageUriOrNull(link) ?: return@mapNotNull null
            val params = VideoSiteSupport.parseQueryParams(uri)
            if (uri.rawPath != current.rawPath || params - "page" != filters) return@mapNotNull null
            params["page"]?.singleOrNull()?.toIntOrNull()
        }.maxOrNull()?.coerceAtLeast(currentPage) ?: currentPage
    }

    fun resolveTagUrl(query: String, page: Int, baseUrl: String = RouvideoSitePlugin.BASE_URL): String =
        appendPageQuery("${baseUrl.trimEnd('/')}/v?tag=${HtmlUrlCleaner.encodeQueryParam(query)}", page.coerceAtLeast(1))

    private val emptyMarkers = listOf(
        "沒有結果", "没有结果", "沒有找到", "没有找到", "找不到", "暫無影片", "暂无影片", "No results",
    )

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(123, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("href=\"/v/") || html.contains("href='/v/") ||
            html.contains("href=\"/t/") || html.contains("href='/t/") ||
            html.contains("/s/") || html.contains("/cat") ||
            html.contains("tag=") || html.contains("rou.video/v/") ||
            RouvideoCatalog.recognizes(html) || emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun looksEmpty(doc: Document): Boolean {
        if (RouvideoParser.parseCards(doc, RouvideoSitePlugin.BASE_URL).isNotEmpty()) return false
        val text = doc.text()
        return RouvideoCatalog.isEmpty(doc) || emptyMarkers.any { text.contains(it, ignoreCase = true) }
    }
}
