package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import java.net.URI
import java.util.Locale

/** URL parsing, link resolution and feed-route mapping for CosersLove. */
internal class CosersloveRoutes(
    private val descriptor: SiteDescriptor,
    private val siteId: SiteId,
) {
    data class FeedRoute(val path: String, val basePath: String)

    private companion object {
        /** Reader pages hold 7 images each (live markup, 2026-12); used for deep-link page mapping. */
        const val IMAGES_PER_READER_PAGE = 7
    }

    fun canHandle(url: String): Boolean = resolve(url) != null

    fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Directory -> link.canonicalUrl
        is ResolvedLink.Feed -> {
            val request = link.request
            val query = request.query?.trim().orEmpty()
            if (query.isNotEmpty()) {
                val encoded = HtmlUrlCleaner.encodeQueryParam(query)
                if (request.page > 1) "${CosersloveSite.ORIGIN}/search?q=$encoded&page=${request.page}"
                else "${CosersloveSite.ORIGIN}/search?q=$encoded"
            } else {
                feedRoute(request)?.path?.let { CosersloveSite.ORIGIN + it }
            }
        }
        else -> null
    }

    fun resolve(url: String): ResolvedLink? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!isOfficialHttps(uri)) return null
        val rawPath = uri.rawPath.orEmpty()
        val trimmedPath = rawPath.removeSuffix("/")

        CosersloveSite.extractAlbumIdFromPath(rawPath)?.let { albumId ->
            val readerPage = CosersloveSite.parseAlbumReaderPage(rawPath)?.second
            return ResolvedLink.Gallery(
                siteId = siteId,
                id = albumId,
                canonicalUrl = "${CosersloveSite.ORIGIN}/album/$albumId",
                pageIndex = CosersloveSite.parsePageFragment(uri.rawFragment) ?: readerPage?.let { (it - 1) * IMAGES_PER_READER_PAGE + 1 },
            )
        }

        val dirCandidate = trimmedPath.removePrefix("/").lowercase(Locale.ROOT)
        if (dirCandidate in CosersloveSections.DIRECTORY_SECTION_IDS) {
            return ResolvedLink.Directory(
                siteId = siteId,
                section = dirCandidate,
                canonicalUrl = "${CosersloveSite.ORIGIN}/$dirCandidate",
            )
        }

        if (trimmedPath.equals("/search", ignoreCase = true)) {
            val query = GalleryUrlUtils.queryParameter(uri, "q")?.trim().orEmpty()
            if (query.isEmpty()) return null
            val page = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            return ResolvedLink.Feed(FeedRequest(siteId = siteId, query = query, page = page))
        }

        return feedRequestFor(uri)?.let { ResolvedLink.Feed(it) }
    }

    fun parseAlbumReference(rawUrl: String): Pair<String, String>? {
        val uri = GalleryUrlUtils.parseUri(rawUrl) ?: return null
        if (!isOfficialHttps(uri)) return null
        val albumId = CosersloveSite.extractAlbumIdFromPath(uri.rawPath.orEmpty()) ?: return null
        return albumId to "${CosersloveSite.ORIGIN}/album/$albumId"
    }

    fun feedRequestFor(uri: URI): FeedRequest? {
        val rawPath = uri.rawPath.orEmpty()
        CosersloveSite.pageNumber(rawPath)?.let { return FeedRequest(siteId, section = CosersloveSections.LATEST, page = it) }
        val (basePathRaw, trailingPage) = CosersloveSite.splitTrailingPage(rawPath.removeSuffix("/"))
        val page = trailingPage ?: GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val path = basePathRaw.removeSuffix("/")

        if (path.isEmpty() || path == "/") return FeedRequest(siteId, section = CosersloveSections.LATEST, page = page)
        if (path == "/albums/with-video") return FeedRequest(siteId, section = CosersloveSections.WITH_VIDEO, page = page)

        val section = path.substringAfter('/').substringBefore('/')
        if (section !in CosersloveSections.FILTER_SECTIONS) return null
        val segment = path.substringAfter("/$section/", "")
        if (segment.isEmpty() || '/' in segment) return null
        val category = HtmlUrlCleaner.decodeUrlComponent(segment.replace("+", "%2B"))
        return FeedRequest(siteId, section = section, category = category, page = page)
            .takeIf { feedRoute(it) != null }
    }

    fun feedRoute(request: FeedRequest): FeedRoute? {
        if (!request.query.isNullOrBlank()) return null
        val page = request.page.coerceAtLeast(1)
        val category = request.category.orEmpty()
        val section = request.section ?: if (category.isEmpty()) CosersloveSections.LATEST else CosersloveSections.CATEGORY
        val basePath = when (section) {
            CosersloveSections.LATEST -> if (category.isEmpty()) "/" else return null
            CosersloveSections.WITH_VIDEO -> if (category.isEmpty()) "/albums/with-video" else return null
            CosersloveSections.CATEGORY, CosersloveSections.TAG ->
                category.takeIf(::isSlug)?.let { "/$section/${HtmlUrlCleaner.encodePathSegment(it)}" } ?: return null
            CosersloveSections.COSER ->
                category.takeIf(CosersloveSite::isUuid)?.let { "/coser/${it.lowercase(Locale.ROOT)}" } ?: return null
            else -> return null
        }
        val path = when {
            page <= 1 -> basePath
            basePath == "/" -> "/page/$page"
            else -> "$basePath/page/$page"
        }
        return FeedRoute(path = path, basePath = basePath)
    }

    fun feedTitle(request: FeedRequest): String? = when (request.section) {
        CosersloveSections.LATEST -> CosersloveSections.LATEST_SECTION.title
        CosersloveSections.WITH_VIDEO -> CosersloveSections.WITH_VIDEO_SECTION.title
        CosersloveSections.CATEGORY -> request.category?.takeIf { it.isNotBlank() }?.let { "分类：$it" }
        CosersloveSections.TAG -> request.category?.takeIf { it.isNotBlank() }?.let { "标签：#$it" }
        CosersloveSections.COSER -> request.category?.takeIf { it.isNotBlank() }?.let { "Coser 作品" }
        else -> null
    }

    private fun isOfficialHttps(uri: URI): Boolean =
        uri.scheme.equals("https", ignoreCase = true) &&
            descriptor.matchesHost(uri.host.orEmpty()) &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)

    private fun isSlug(value: String): Boolean = value.isNotBlank() && value != "." && value != ".." &&
        value.none { it == '/' || it == '\\' || it.isISOControl() }
}
