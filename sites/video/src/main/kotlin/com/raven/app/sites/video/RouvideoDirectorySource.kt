package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import org.jsoup.Jsoup

/**
 * rou.video category / series directory source.
 */
internal class RouvideoDirectorySource(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long,
) : DirectorySource {
    override fun loadedOnly(section: String) = true

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        if (page > 1) return emptyList()
        if (section != "category" && section != "series") return emptyList()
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
        val entries = if (section == "series") {
            doc.select("a[href^='/s/'], a[href*='rou.video/s/']").mapNotNull { a ->
                val href = a.attr("href")
                val id = RouvideoSitePlugin.extractSeriesId(href) ?: return@mapNotNull null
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
        } else {
            val primary = doc.select("a[href*=series?tag=]").mapNotNull { a ->
                val encoded = a.attr("href").substringAfter("tag=", "").substringBefore('&')
                if (encoded.isBlank()) return@mapNotNull null
                val tag = HtmlUrlCleaner.decodeUrlComponent(encoded)
                val img = a.selectFirst("img")
                val thumb = listOf(img?.attr("src"), img?.attr("data-src"))
                    .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
                val count = a.select("span").mapNotNull { VideoSiteSupport.parseCount(it.text()) }.firstOrNull()?.toInt()
                DirectoryEntry(
                    siteId = SiteId.ROUVIDEO,
                    id = tag,
                    title = HtmlUrlCleaner.cleanText(a.text()).ifBlank { tag },
                    url = "$base/v?tag=$encoded",
                    kind = SearchScope.ALL,
                    coverUrl = VideoSiteSupport.resolveAbsolute(base, thumb),
                    itemCount = count,
                )
            }.distinctBy { it.id }
            if (primary.isNotEmpty()) {
                primary
            } else {
                doc.select("a[href*=tag=]").mapNotNull { a ->
                    val encoded = a.attr("href").substringAfter("tag=", "").substringBefore('&')
                    val tag = HtmlUrlCleaner.decodeUrlComponent(encoded)
                    if (tag.isBlank()) return@mapNotNull null
                    val img = a.selectFirst("img")
                    val thumb = listOf(img?.attr("src"), img?.attr("data-src"))
                        .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
                    val count = a.select("span").mapNotNull { VideoSiteSupport.parseCount(it.text()) }.firstOrNull()?.toInt()
                    DirectoryEntry(
                        siteId = SiteId.ROUVIDEO,
                        id = tag,
                        title = HtmlUrlCleaner.cleanText(a.text()).ifBlank { tag },
                        url = VideoSiteSupport.resolveAbsolute(base, a.attr("href")),
                        kind = SearchScope.ALL,
                        coverUrl = VideoSiteSupport.resolveAbsolute(base, thumb),
                        itemCount = count,
                    )
                }.distinctBy { it.id }
            }
        }
        val q = query?.trim().orEmpty()
        return if (q.isEmpty()) {
            entries
        } else {
            entries.filter { it.title.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
        }
    }

    override fun directorySections(): List<SiteSectionSpec> =
        RouvideoSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
