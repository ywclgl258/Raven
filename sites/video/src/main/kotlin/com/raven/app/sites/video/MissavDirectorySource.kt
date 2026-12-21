package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.filterDirectory
import org.jsoup.Jsoup

/**
 * MissAV genre / actress / maker directory source.
 */
internal class MissavDirectorySource(
    private val http: HttpClientAdapter,
    private val router: HostRouter,
    private val rateLimitBackoffMs: Long,
) : DirectorySource {
    private val countHintRegex = Regex("""\d[\d,.\s]*(?:部|videos?|影片)?""", RegexOption.IGNORE_CASE)

    override fun filterLoadedPages(section: String) = true

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        val (path, segment, kind) = when (section) {
            "genres" -> Triple("/genres", "/genres/", SearchScope.TAG)
            "actresses" -> Triple("/actresses", "/actresses/", SearchScope.AUTHOR)
            "makers" -> Triple("/makers", "/makers/", SearchScope.ALL)
            else -> return emptyList()
        }
        val baseUrl = MissavSitePlugin.BASE_URL
        val url = if (page > 1) "$baseUrl$path?page=$page" else "$baseUrl$path"
        val (response, html) = VideoSiteSupport.fetchHtmlWithMirror(
            http = http,
            router = router,
            siteId = SiteId.MISSAV,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = { body -> body.contains(segment, ignoreCase = true) },
        )
        val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, baseUrl)
        val entries = PublicVideoDirectory.Missav.parse(html, assetOrigin, kind, segment)
            ?: parseDirectory(html, assetOrigin, kind, segment)
        return entries.filterDirectory(query)
    }

    private fun parseDirectory(html: String, assetOrigin: String, kind: SearchScope, segment: String): List<DirectoryEntry> {
        val baseUrl = MissavSitePlugin.BASE_URL
        val doc = Jsoup.parse(html, assetOrigin)
        return doc.select("a[href*=$segment]").mapNotNull { a ->
            val rawHref = a.attr("href")
            val rawSlug = rawHref.substringAfter(segment).substringBefore('?').substringBefore('#').trimEnd('/')
            if (rawSlug.isBlank() || rawSlug == "ranking" || rawSlug.contains('/')) return@mapNotNull null
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
            val cardRoot = a.closest("div.space-y-2, div.text-center, li") ?: a.parent()
            val title = HtmlUrlCleaner.cleanText(
                a.selectFirst("h4, h3, span")?.text().orEmpty().ifBlank { a.text() },
            ).ifBlank { slug }
            val img = a.selectFirst("img") ?: cardRoot?.selectFirst("img")
            val thumbRaw = listOf(img?.attr("data-src"), img?.attr("src"))
                .firstOrNull { !it.isNullOrBlank() && !it.startsWith("data:", ignoreCase = true) }
            val countText = cardRoot?.select("p, span")
                ?.map { HtmlUrlCleaner.cleanText(it.text()) }
                ?.firstOrNull { countHintRegex.containsMatchIn(it) }
            DirectoryEntry(
                siteId = SiteId.MISSAV,
                id = slug,
                title = title,
                url = "$baseUrl$segment${HtmlUrlCleaner.encodePathSegment(slug)}",
                kind = kind,
                coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, thumbRaw),
                itemCount = VideoSiteSupport.parseCount(countText)?.toInt(),
            )
        }.distinctBy { it.id }
    }

    override fun directorySections() = MissavSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
