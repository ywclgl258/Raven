package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.filterDirectory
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
        return entries.filterDirectory(query)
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
        return nativeCatalog(html) ?: parseCatalog(html)
    }

    internal fun nativeCatalog(html: String): Pair<List<DirectoryEntry>, List<DirectoryEntry>>? =
        RustParsers.parseText(139, html) {
            val base = RouvideoSitePlugin.BASE_URL
            val categories = mutableListOf<DirectoryEntry>()
            val series = mutableListOf<DirectoryEntry>()
            while (hasRemaining()) {
                val route = int().also { require(it in 0..2) }
                val isSeries = route == 1
                val key = text()
                val title = text()
                val cover = VideoSiteSupport.resolveAbsolute(base, text())
                val count = long().takeIf { it >= 0 }?.toInt()
                val id = if (isSeries) RouvideoSitePlugin.extractSeriesId(key) ?: continue else key
                val url = when (route) {
                    1 -> "$base/s/$id"
                    2 -> "$base/t/${HtmlUrlCleaner.encodePathSegment(id)}"
                    else -> "$base/v?tag=${HtmlUrlCleaner.encodeQueryParam(id)}"
                }
                val entries = if (isSeries) series else categories
                entries.add(
                    DirectoryEntry(
                        siteId = SiteId.ROUVIDEO,
                        id = id,
                        title = title,
                        url = url,
                        kind = if (isSeries) SearchScope.TAG else SearchScope.ALL,
                        coverUrl = cover,
                        itemCount = count,
                    ),
                )
            }
            categories to series.distinctBy { it.id }
        }

    internal fun parseCatalog(html: String): Pair<List<DirectoryEntry>, List<DirectoryEntry>> {
        val base = RouvideoSitePlugin.BASE_URL
        val doc = Jsoup.parse(html, "$base/cat")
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
            .ifEmpty { parseTagEntries(doc.select("a[href^='/t/']"), base, path = true) }
        return categories to series
    }

    private fun parseTagEntries(anchors: Elements, base: String, path: Boolean = false): List<DirectoryEntry> =
        anchors.mapNotNull { a ->
            val href = a.attr("href")
            val tag = if (path) {
                val encoded = href.removePrefix("/t/").substringBefore('?').substringBefore('#').trimEnd('/')
                HtmlUrlCleaner.decodePathSegment(encoded).trim()
                    .takeUnless { '/' in it || it == "." || it == ".." } ?: return@mapNotNull null
            } else {
                val encoded = href.substringAfter("tag=", "").substringBefore('&').substringBefore('#')
                HtmlUrlCleaner.decodeUrlComponent(encoded).trim()
            }
            if (tag.isBlank()) return@mapNotNull null
            val img = a.selectFirst("img")
            val thumb = listOf(img?.attr("src"), img?.attr("data-src"))
                .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
            val count = a.select("span").mapNotNull { VideoSiteSupport.parseCount(it.text()) }.firstOrNull()?.toInt()
            DirectoryEntry(
                siteId = SiteId.ROUVIDEO,
                id = tag,
                title = HtmlUrlCleaner.cleanText(a.text()).ifBlank { tag },
                url = if (path) "$base/t/${HtmlUrlCleaner.encodePathSegment(tag)}"
                    else "$base/v?tag=${HtmlUrlCleaner.encodeQueryParam(tag)}",
                kind = SearchScope.ALL,
                coverUrl = VideoSiteSupport.resolveAbsolute(base, thumb),
                itemCount = count,
            )
        }.distinctBy { it.id }

    override fun directorySections(): List<SiteSectionSpec> =
        RouvideoSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
