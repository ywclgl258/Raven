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

    class Page(section: String) {
        private val provider = when {
            section == "works" -> PublicVideoDirectory.R34vWorks
            section == "artists" || section.startsWith("work:") -> PublicVideoDirectory.R34vRanking
            else -> PublicVideoDirectory.R34v
        }
        private val segment = if (provider == PublicVideoDirectory.R34v) "/$section/" else ""
        private val kind = when (segment) {
            "" -> SearchScope.CHARACTER
            "/tags/" -> SearchScope.TAG
            "/models/" -> SearchScope.AUTHOR
            else -> SearchScope.ALL
        }

        val parser = provider.parser(segment)

        fun parse(html: String, baseUrl: String, frame: ByteArray? = null): List<DirectoryEntry> =
            provider.parse(html, baseUrl, kind, segment, frame = frame).orEmpty()
    }
}
