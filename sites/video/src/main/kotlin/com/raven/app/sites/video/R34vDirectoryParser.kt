package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Pure HTML parsers for Rule34Video directory and ranking pages.
 */
internal object R34vDirectoryParser {
    private val workLinkRegex = Regex("/top-characters/([^/?#]+)/?")
    private val allCountRegex = Regex("^all\\s+\\d+$", RegexOption.IGNORE_CASE)
    private val segmentRegexes = mapOf(
        "categories" to Regex("/categories/([^/?#]+)/?"),
        "tags" to Regex("/tags/([^/?#]+)/?"),
        "models" to Regex("/models/([^/?#]+)/?"),
        "channels" to Regex("/channels/([^/?#]+)/?"),
    )

    fun directoryUrl(section: String, page: Int = 1, baseUrl: String = R34vSitePlugin.BASE_URL): String? {
        val base = baseUrl.trimEnd('/')
        val pageSuffix = if (page > 1) "$page/" else ""
        return when {
            section in setOf("categories", "tags", "models", "channels") -> "$base/$section/$pageSuffix"
            section == "works" && page == 1 -> "$base/top-characters/"
            section == "artists" && page == 1 -> "$base/top-model/?sort=az"
            section.startsWith("work:") && page == 1 -> {
                val slug = section.removePrefix("work:").trim()
                if (slug.isEmpty()) null else "$base/top-characters/${HtmlUrlCleaner.encodePathSegment(slug)}/"
            }
            else -> null
        }
    }

    fun parseStandardDirectory(html: String, segment: String, baseUrl: String = R34vSitePlugin.BASE_URL): List<DirectoryEntry> {
        val kind = when (segment) {
            "tags" -> SearchScope.TAG
            "models" -> SearchScope.AUTHOR
            else -> SearchScope.ALL
        }
        PublicVideoDirectory.R34v.parse(html, baseUrl, kind, "/$segment/")?.let { return it }
        val doc = Jsoup.parse(html, baseUrl)
        val root = doc.selectFirst(
            "#list_categories_categories_list_items, #list_tags_tags_list_items, #list_models_models_list_items, #list_channels_channels_list_items, .thumbs",
        ) ?: doc
        val segRegex = segmentRegexes[segment] ?: Regex("/${Regex.escape(segment)}/([^/?#]+)/?")
        return root.select("a[href]").mapNotNull { a ->
            val slug = segRegex.find(a.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val title = listOf(
                a.selectFirst(".thumb_title").cleanText(),
                HtmlUrlCleaner.cleanText(a.attr("title")),
                a.cleanText(),
                slug.replace('-', ' '),
            ).first { it.isNotBlank() }
            val count = VideoSiteSupport.parseCount(
                a.selectFirst(".videos, .count, .thumb_count")?.text(),
            )?.toInt()
            DirectoryEntry(
                siteId = SiteId.R34V,
                id = slug,
                title = title,
                url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                kind = kind,
                coverUrl = R34vParser.extractThumb(a.selectFirst("img"), baseUrl),
                itemCount = count,
            )
        }.distinctBy { it.id }
    }

    fun parseWorksDirectory(html: String, baseUrl: String = R34vSitePlugin.BASE_URL): List<DirectoryEntry> {
        PublicVideoDirectory.R34vWorks.parse(html, baseUrl, SearchScope.CHARACTER)?.let { return it }
        val doc = Jsoup.parse(html, baseUrl)
        return doc.select("a[href]").mapNotNull { a ->
            val slug = workLinkRegex.find(a.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val label = a.cleanText()
            if (label.isEmpty() || allCountRegex.containsMatchIn(label)) return@mapNotNull null
            DirectoryEntry(
                siteId = SiteId.R34V,
                id = slug,
                title = label,
                url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                kind = SearchScope.CHARACTER,
            )
        }.distinctBy { it.id }
    }

    fun parseRankingDirectory(html: String, baseUrl: String = R34vSitePlugin.BASE_URL): List<DirectoryEntry> {
        PublicVideoDirectory.R34vRanking.parse(html, baseUrl, SearchScope.CHARACTER)?.let { return it }
        val doc = Jsoup.parse(html, baseUrl)
        val rows = doc.select("li.cs-row")
        if (rows.isNotEmpty()) {
            return rows.mapNotNull { row ->
                val a = row.selectFirst("a[href*=/tags/], a[href*=/characters/]") ?: return@mapNotNull null
                val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
                if (slug.isBlank()) return@mapNotNull null
                val subtitleText = row.selectFirst(".cs-row__v").cleanText()
                DirectoryEntry(
                    siteId = SiteId.R34V,
                    id = slug,
                    title = row.selectFirst(".cs-row__t").cleanText().ifBlank { a.cleanText() },
                    url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                    kind = SearchScope.CHARACTER,
                    subtitle = subtitleText,
                    coverUrl = R34vParser.extractThumb(row.selectFirst("img"), baseUrl),
                    itemCount = VideoSiteSupport.parseCount(subtitleText)?.toInt(),
                )
            }.distinctBy { it.id }
        }
        val title = doc.select("h2.title").firstOrNull { it.text().equals("Top Artists", ignoreCase = true) }
        val root = title?.parent()?.parent()?.selectFirst(".aside_wrap") ?: return emptyList()
        return root.select("a.item[href*=/models/]").mapNotNull { a ->
            val slug = a.attr("href").substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            if (slug.isBlank()) return@mapNotNull null
            DirectoryEntry(
                siteId = SiteId.R34V,
                id = slug,
                title = a.selectFirst(".name, .title, .thumb_title").cleanText().ifBlank { a.cleanText() },
                url = VideoSiteSupport.resolveAbsolute(baseUrl, a.attr("href")),
                kind = SearchScope.AUTHOR,
                subtitle = a.selectFirst(".rating").cleanText(),
                coverUrl = R34vParser.extractThumb(a.selectFirst("img"), baseUrl),
            )
        }.distinctBy { it.id }
    }

    private fun Element?.cleanText(): String = HtmlUrlCleaner.cleanText(this?.text().orEmpty())
}
