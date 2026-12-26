package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.filterDirectory

/**
 * MissAV genre / actress / maker directory source.
 */
internal class MissavDirectorySource(
    private val http: HttpClientAdapter,
    private val router: HostRouter,
    private val rateLimitBackoffMs: Long,
) : DirectorySource {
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
        val (response, html, frame) = VideoSiteHttp.fetchHtmlWithMirror(
            http = http,
            parser = PublicVideoDirectory.Missav.parser(segment),
            router = router,
            siteId = SiteId.MISSAV,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = { body -> body.contains(segment, ignoreCase = true) },
        )
        val assetOrigin = VideoSiteSupport.hostOrigin(response.finalUrl, baseUrl)
        return PublicVideoDirectory.Missav.parse(html, assetOrigin, kind, segment, frame = frame)
            .orEmpty()
            .filterDirectory(query)
    }

    override fun directorySections() = MissavSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
