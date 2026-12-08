package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.appendPageQuery
import org.jsoup.Jsoup

internal fun buildPornhubDirectorySource(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
): DirectorySource = object : DirectorySource {
    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        val (path, segment, kind) = when (section) {
            "categories" -> Triple("/categories", "/categories/", SearchScope.ALL)
            "pornstars" -> Triple("/pornstars", "/pornstar/", SearchScope.AUTHOR)
            "channels" -> Triple("/channels", "/channels/", SearchScope.AUTHOR)
            else -> return emptyList()
        }
        val url = appendPageQuery("${PornhubSitePlugin.BASE_URL}$path", page)
        val (_, html) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.PORNHUB,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
        )
        val doc = Jsoup.parse(html, url)
        val entries = doc.select("a[href*=$segment]").mapNotNull { a ->
            val rawHref = a.attr("href")
            val slug = rawHref.substringAfter(segment).substringBefore('?').substringBefore('#').trimEnd('/')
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
                url = VideoSiteSupport.resolveAbsolute(PornhubSitePlugin.BASE_URL, rawHref),
                kind = kind,
                coverUrl = VideoSiteSupport.resolveAbsolute(PornhubSitePlugin.BASE_URL, thumbRaw),
                itemCount = VideoSiteSupport.parseCount(countText)?.toInt(),
            )
        }.distinctBy { it.id }.take(400)
        val q = query?.trim().orEmpty()
        return if (q.isEmpty()) {
            entries
        } else {
            entries.filter { it.title.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
        }
    }

    override fun directorySections(): List<SiteSectionSpec> =
        PornhubSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
