package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.appendPageQuery
import com.raven.app.core.sitespi.filterDirectory

/**
 * rou.video category / series directory source.
 */
internal class RouvideoDirectorySource(
    private val http: HttpClientAdapter,
    private val rateLimitBackoffMs: Long,
) : DirectorySource {
    private val cache = LruCache<String, List<DirectoryEntry>>(
        maxEntries = 4,
        ttlMs = 10L * 60L * 1_000L,
    )

    override fun loadedOnly(section: String) = section == "category"
    override fun filterLoadedPages(section: String) = section == "series"

    override suspend fun loadDirectory(
        section: String,
        page: Int,
        query: String?,
    ): List<DirectoryEntry> {
        val base = RouvideoSitePlugin.BASE_URL
        val url = when {
            section == "category" && page == 1 -> "$base/cat"
            section == "series" -> appendPageQuery("$base/series", page)
            else -> return emptyList()
        }
        val entries = cache.getOrPutSuspend(url) {
            val result = try {
                fetchCatalog(url)
            } catch (e: SiteException.NotFound) {
                if (page > 1) return@getOrPutSuspend emptyList()
                if (section != "series") throw e
                fetchCatalog("$base/cat").takeIf { it.second.isNotEmpty() } ?: throw e
            }
            val rows = if (section == "series") result.second else result.first
            if (rows.isEmpty() && page == 1) {
                throw SiteException.ParseError("rou.video 未返回可识别的目录条目", SiteId.ROUVIDEO)
            }
            rows
        }
        return entries.filterDirectory(query)
    }

    private suspend fun fetchCatalog(url: String): Pair<List<DirectoryEntry>, List<DirectoryEntry>> {
        val (_, html, frame) = VideoSiteHttp.fetchHtml(
            http = http,
            siteId = SiteId.ROUVIDEO,
            url = url,
            rateLimitBackoffMs = rateLimitBackoffMs,
            recognizesPage = RouvideoRoutes::recognizesPage,
            parser = catalogParser,
        )
        return parseCatalog(html, frame)
    }

    internal fun nativeCatalog(html: String): Pair<List<DirectoryEntry>, List<DirectoryEntry>>? =
        RustParsers.parseText(139, html) { readCatalog() }

    private val catalogParser = SitePageParser(428)

    internal fun parseCatalog(html: String, frame: ByteArray? = null): Pair<List<DirectoryEntry>, List<DirectoryEntry>> =
        checkNotNull(catalogParser.decode(html.ifEmpty { " " }, frame) { readCatalog() }) { "Rust op 428 unavailable" }

    private fun RustParsers.Frame.readCatalog(): Pair<List<DirectoryEntry>, List<DirectoryEntry>> {
        val base = RouvideoSitePlugin.BASE_URL
        val categories = mutableListOf<DirectoryEntry>()
        val series = mutableListOf<DirectoryEntry>()
        while (hasRemaining()) {
            val route = int().also { require(it in 0..2) }
            val isSeries = route == 1
            val key = text()
            val title = text()
            val cover = VideoSiteSupport.resolveAbsolute(base, text())
            val count = long().takeIf { it >= 0 }?.toInt()
            val id = if (isSeries) RouvideoSitePlugin.extractSeriesId(key) ?: continue else key
            val url = when (route) {
                1 -> "$base/s/$id"
                2 -> "$base/t/${HtmlUrlCleaner.encodePathSegment(id)}"
                else -> "$base/v?tag=${HtmlUrlCleaner.encodeQueryParam(id)}"
            }
            val entries = if (isSeries) series else categories
            entries.add(
                DirectoryEntry(
                    siteId = SiteId.ROUVIDEO,
                    id = id,
                    title = title,
                    url = url,
                    kind = if (isSeries) SearchScope.TAG else SearchScope.ALL,
                    coverUrl = cover,
                    itemCount = count,
                ),
            )
        }
        return categories to series.distinctBy { it.id }
    }

    override fun directorySections(): List<SiteSectionSpec> =
        RouvideoSitePlugin.DESCRIPTOR.sections.filter { it.isDirectory }
}
