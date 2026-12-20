package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import org.jsoup.Jsoup
import org.jsoup.select.Elements

/**
 * rou.video category / series directory source.
 */
internal class RouvideoDirectorySource(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long,
) : DirectorySource {
    private val catCache = LruCache<String, Pair<List<DirectoryEntry>, List<DirectoryEntry>>>(
        maxEntries = 1,
        ttlMs = 10L * 60L * 1_000L,
    )

    override fun loadedOnly(section: String) = true

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        if (page > 1) return emptyList()
        if (section != "category" && section != "series") return emptyList()
        val (categories, series) = catCache.getOrPutSuspend("cat") { fetchCatalog() }
        val entries = if (section == "series") series else categories
        val q = query?.trim().orEmpty()
        return if (q.isEmpty()) {
            entries
        } else {
            entries.filter { it.title.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
        }
    }

    private suspend fun fetchCatalog(): Pair<List<DirectoryEntry>, List<DirectoryEntry>> {
        val base = RouvideoSitePlugin.BASE_URL
        val url = "$base/cat"
        val (_, html) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.ROUVIDEO,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = RouvideoRoutes::recognizesPage,
        )
        val doc = Jsoup.parse(html, url)
        val series = doc.select("a[href^='/s/'], a[href*='rou.video/s/']").mapNotNull { a ->
            val id = RouvideoSitePlugin.extractSeriesId(a.attr("href")) ?: return@mapNotNull null
            val img = a.selectFirst("img")
            val thumb = listOf(img?.attr("src"), img?.attr("data-src"))
                .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
            val count = a.select("span").mapNotNull { VideoSiteSupport.parseCount(it.text()) }.firstOrNull()?.toInt()
            DirectoryEntry(
                siteId = SiteId.ROUVIDEO,
                id = id,
                title = HtmlUrlCleaner.cleanText(a.selectFirst("h3, h4")?.text().orEmpty().ifBlank { a.text() })
                    .ifBlank { "系列" },
                url = "$base/s/$id",
                kind = SearchScope.TAG,
                coverUrl = VideoSiteSupport.resolveAbsolute(base, thumb),
                itemCount = count,
            )
        }.distinctBy { it.id }
        val categories = parseTagEntries(doc.select("a[href*=series?tag=]"), base)
            .ifEmpty { parseTagEntries(doc.select("a[href*=tag=]"), base) }
        return categories to series
    }

    private fun parseTagEntries(anchors: Elements, base: String): List<DirectoryEntry> =
        anchors.mapNotNull { a ->
            val encoded = a.attr("href").substringAfter("tag=", "").substringBefore('&').substringBefore('#')
            if (encoded.isBlank()) return@mapNotNull null
            val tag = HtmlUrlCleaner.decodeUrlComponent(encoded).trim()
            if (tag.isBlank()) return@mapNotNull null
            val img = a.selectFirst("img")
            val thumb = listOf(img?.attr("src"), img?.attr("data-src"))
                .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
            val count = a.select("span").mapNotNull { VideoSiteSupport.parseCount(it.text()) }.firstOrNull()?.toInt()
            DirectoryEntry(
                siteId = SiteId.ROUVIDEO,
                id = tag,
                title = HtmlUrlCleaner.cleanText(a.text()).ifBlank { tag },
                url = "$base/v?tag=${HtmlUrlCleaner.encodeQueryParam(tag)}",
                kind = SearchScope.ALL,
                coverUrl = VideoSiteSupport.resolveAbsolute(base, thumb),
                itemCount = count,
            )
        }.distinctBy { it.id }

    override fun directorySections(): List<SiteSectionSpec> =
        RouvideoSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
