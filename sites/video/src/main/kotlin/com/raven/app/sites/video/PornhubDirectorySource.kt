package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.filterDirectory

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
            val (_, html, frame) = VideoSiteHttp.fetchHtml(
                http = http,
                parser = PublicVideoDirectory.Pornhub.parser(segment),
                siteId = SiteId.PORNHUB,
                url = url,
                rateLimitBackoffMs = rateLimitBackoffMs,
                recognizesPage = PornhubParser::recognizesPage,
            )
            PublicVideoDirectory.Pornhub.parse(html, url, kind, segment, label, frame = frame).orEmpty().take(400)
        }
        return entries.filterDirectory(query)
    }

    override fun directorySections(): List<SiteSectionSpec> =
        PornhubSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
