package com.raven.app.sites.video

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.filterDirectory

internal fun buildPornhubDirectorySource(
    http: HttpClientAdapter,
    rateLimitBackoffMs: Long,
): DirectorySource = object : DirectorySource {
    private val cache = LruCache<String, List<DirectoryEntry>>(maxEntries = 8, ttlMs = 15 * 60_000L)

    override fun loadedOnly(section: String) = section != "playlists"
    override fun filterLoadedPages(section: String) = section == "playlists"

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        if (page > 1 && loadedOnly(section)) return emptyList()
        val (segment, kind, label) = when (section) {
            "playlists" -> Triple("/playlist/", SearchScope.ALL, "播放列表")
            "categories" -> Triple("/categories/", SearchScope.ALL, "分类")
            "pornstars" -> Triple("/pornstar/", SearchScope.AUTHOR, "演员")
            "channels" -> Triple("/channels/", SearchScope.AUTHOR, "频道")
            else -> return emptyList()
        }
        val url = appendPageQuery("${PornhubSitePlugin.BASE_URL}/$section", page)
        val entries = cache.getOrPutSuspend(url) {
            val (_, html, frame) = try {
                VideoSiteHttp.fetchHtml(
                    http = http,
                    parser = PublicVideoDirectory.Pornhub.parser(segment),
                    siteId = SiteId.PORNHUB,
                    url = url,
                    rateLimitBackoffMs = rateLimitBackoffMs,
                    recognizesPage = PornhubParser::recognizesPage,
                )
            } catch (e: SiteException.NotFound) {
                if (page > 1) return@getOrPutSuspend emptyList()
                throw e
            }
            val rows = PublicVideoDirectory.Pornhub.parse(html, url, kind, segment, label, frame = frame)
                ?: throw SiteException.ParseError("Pornhub 目录无法解析", SiteId.PORNHUB)
            if (rows.isEmpty() && section == "playlists" && page == 1) {
                throw SiteException.ParseError("Pornhub 未识别播放列表", SiteId.PORNHUB)
            }
            rows.take(400)
        }
        return entries.filterDirectory(query)
    }

    override fun directorySections(): List<SiteSectionSpec> =
        PornhubSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
