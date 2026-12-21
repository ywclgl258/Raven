package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.filterDirectory
import org.jsoup.Jsoup

internal fun buildPornhubDirectorySource(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
): DirectorySource = object : DirectorySource {
    private val cache = LruCache<String, List<DirectoryEntry>>(maxEntries = 8, ttlMs = 15 * 60_000L)

    override fun loadedOnly(section: String) = true

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        if (page > 1) return emptyList()
        val (segment, kind, label) = when (section) {
            "categories" -> Triple("/categories/", SearchScope.ALL, "分类")
            "pornstars" -> Triple("/pornstar/", SearchScope.AUTHOR, "演员")
            "channels" -> Triple("/channels/", SearchScope.AUTHOR, "频道")
            else -> return emptyList()
        }
        val entries = cache.getOrPutSuspend(section) {
            val url = "${PornhubSitePlugin.BASE_URL}/$section"
            val (_, html) = VideoSiteSupport.fetchHtml(
                http = http,
                siteId = SiteId.PORNHUB,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
                recognizesPage = PornhubParser::recognizesPage,
            )
            PublicVideoDirectory.Pornhub.parse(html, url, kind, segment, label)?.let {
                return@getOrPutSuspend it.take(400)
            }
            val doc = Jsoup.parse(html, url)
            doc.select("a[href*=$segment]").mapNotNull { a ->
                val target = a.absUrl("href")
                val path = PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(target)?.rawPath ?: return@mapNotNull null
                val slug = path.substringAfter(segment, "").trimEnd('/')
                if (slug.isBlank() || slug.contains('/')) return@mapNotNull null
                val cardRoot = a.closest("li, div.category-wrapper, div.performerCard, div.channelCard") ?: a.parent()
                val title = HtmlUrlCleaner.cleanText(
                    a.attr("title").ifBlank { a.selectFirst("strong, span.title, .performerCardName")?.text().orEmpty() }
                        .ifBlank { a.text() },
                ).ifBlank { slug }
                val img = a.selectFirst("img") ?: cardRoot?.selectFirst("img")
                val thumbRaw = listOf(
                    img?.attr("data-thumb_url"),
                    img?.attr("data-src"),
                    img?.attr("data-image"),
                    img?.attr("src"),
                ).firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
                val countText = cardRoot?.selectFirst(".videoCount, .videosNumber, .videos, var")?.text()
                DirectoryEntry(
                    siteId = SiteId.PORNHUB,
                    id = slug,
                    title = title,
                    url = target,
                    subtitle = label,
                    kind = kind,
                    coverUrl = VideoSiteSupport.resolveAbsolute(PornhubSitePlugin.BASE_URL, thumbRaw),
                    itemCount = VideoSiteSupport.parseCount(countText)?.toInt(),
                )
            }.distinctBy { it.id }.take(400)
        }
        return entries.filterDirectory(query)
    }

    override fun directorySections(): List<SiteSectionSpec> =
        PornhubSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
