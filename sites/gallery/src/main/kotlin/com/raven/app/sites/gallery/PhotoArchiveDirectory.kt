package com.raven.app.sites.gallery

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.pageUriOrNull

/** Public profile archives and WordPress indexes. Large single-page indexes
 * are searched locally before slicing, so the worker only returns one page. */
internal class PhotoArchiveDirectory(
    private val http: HttpClientAdapter,
    private val site: SiteDescriptor,
) : DirectorySource {
    private val sections = site.sections.filter { it.isDirectory }
    private val snapshots = LruCache<String, List<DirectoryEntry>>(sections.size, ttlMs = 600_000)
    private val lastPages = LruCache<String, Int>(sections.size, ttlMs = 600_000)

    override fun directorySections() = sections

    override fun filterLoadedPages(section: String) = section == "cosplayer" || section == "character"

    override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> {
        if (page < 1 || sections.none { it.id == section }) {
            throw SiteException.Unsupported("无效的写真目录", site.id)
        }
        if (filterLoadedPages(section)) {
            if (page > (lastPages.get(section) ?: Int.MAX_VALUE)) return emptyList()
            return fetch(section, page).filterDirectory(query)
        }
        val rows = snapshots.getOrPutSuspend(section) { fetch(section, 1) }.filterDirectory(query)
        val start = (page - 1L) * PAGE_SIZE
        if (start >= rows.size) return emptyList()
        return rows.subList(start.toInt(), minOf(rows.size, start.toInt() + PAGE_SIZE))
    }

    private suspend fun fetch(section: String, page: Int): List<DirectoryEntry> {
        val paged = filterLoadedPages(section)
        val root = "${site.baseUrl}/$section"
        val url = when {
            !paged -> "$root/"
            page > 1 -> "$root?page=$page"
            else -> root
        }
        val parser = SitePageParser(268) { text(section) }
        val response = fetchGalleryPage(http, site, url, parser = parser)
        val uri = site.pageUriOrNull(response.location)
        if (uri == null || uri.path.trim('/') != section ||
            (GalleryUrlUtils.queryParameters(uri)["page"] ?: "1") != page.toString()
        ) throw SiteException.ParseError("目录重定向到其他页面", site.id)

        val folder = when (section) {
            "best-cosplayer" -> "category"
            "explore-categories", "top-search" -> "tag"
            else -> section
        }
        val scope = when (folder) {
            "character" -> SearchScope.CHARACTER
            "tag" -> SearchScope.TAG
            else -> SearchScope.AUTHOR
        }
        val result = parser.decode(response.html, response.parsedFrame) {
            val pages = int()
            val entries = buildList {
                while (hasRemaining()) {
                    val href = text()
                    val label = GalleryUrlUtils.cleanHtmlText(text())
                    val absolute = GalleryUrlUtils.resolveAbsoluteUrl(href, response.location) ?: continue
                    val target = site.pageUriOrNull(absolute) ?: continue
                    val segments = GalleryUrlUtils.pathSegments(target)
                    if (segments.size != 2 || segments.first() != folder || label.isBlank()) continue
                    val slug = gallerySlug(segments.last()) ?: continue
                    val canonical = "${site.baseUrl}/$folder/$slug" + if (paged) "" else "/"
                    add(DirectoryEntry(site.id, slug, label, canonical, scope))
                }
            }.distinctBy { it.id }
            pages to entries
        } ?: throw SiteException.ParseError("无法解析写真目录", site.id)
        if (result.second.isEmpty()) throw SiteException.ParseError("目录没有可识别的站内链接", site.id)
        if (paged) lastPages.put(section, result.first)
        return result.second
    }

    private companion object {
        const val PAGE_SIZE = 100
    }
}
