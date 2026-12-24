package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner

/**
 * Pure HTML parsers for Rule34Video directory and ranking pages.
 */
internal object R34vDirectoryParser {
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
        return PublicVideoDirectory.R34v.parse(html, baseUrl, kind, "/$segment/").orEmpty()
    }

    fun parseWorksDirectory(html: String, baseUrl: String = R34vSitePlugin.BASE_URL): List<DirectoryEntry> =
        PublicVideoDirectory.R34vWorks.parse(html, baseUrl, SearchScope.CHARACTER).orEmpty()

    fun parseRankingDirectory(html: String, baseUrl: String = R34vSitePlugin.BASE_URL): List<DirectoryEntry> =
        PublicVideoDirectory.R34vRanking.parse(html, baseUrl, SearchScope.CHARACTER).orEmpty()
}
