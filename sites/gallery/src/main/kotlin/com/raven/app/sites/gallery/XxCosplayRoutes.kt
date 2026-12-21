package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.appendPageQuery
import java.net.URI

internal object XxCosplayRoutes : LinkResolver {
    const val HOST = "xxcosplay.com"
    const val ORIGIN = "https://$HOST"
    const val LATEST = "latest"
    const val ARTISTS = "artists"
    const val TAGS = "tags"
    private const val ALBUMS = "albums"
    private const val SEARCH_PATH = "/search"

    val collectionScopes = mapOf(ARTISTS to SearchScope.AUTHOR, TAGS to SearchScope.TAG)
    private val VIDEO_FRAGMENT_REGEX = Regex("^video-(\\d+)$", RegexOption.IGNORE_CASE)
    private val siteId get() = SiteId.XXCOSPLAY

    fun feedUrl(request: FeedRequest): String? {
        val query = request.query?.trim().orEmpty()
        val section = request.section ?: LATEST
        val slug = request.category.orEmpty()
        request.rustGalleryUrl(206, ORIGIN, section, slug)?.let { return it }
        val baseUrl = when {
            query.isNotEmpty() -> "$ORIGIN$SEARCH_PATH?q=${HtmlUrlCleaner.encodeQueryParam(query)}"
            section == LATEST && slug.isEmpty() -> "$ORIGIN/"
            section in collectionScopes && isValidSlug(slug) -> collectionUrl(section, slug)
            else -> return null
        }
        return appendPageQuery(baseUrl, request.page)
    }

    fun directoryUrl(section: String, page: Int): String? =
        section.takeIf { it in collectionScopes }?.let { appendPageQuery("$ORIGIN/$it", page) }

    fun collectionUrl(section: String, slug: String): String =
        "$ORIGIN/$section/${HtmlUrlCleaner.encodePathSegment(slug)}"

    /** Album video fragment URL; [index] is 1-based and matches [XxCosplayParser.videoClips] order. */
    fun videoUrl(albumUrl: String, index: Int): String =
        "${albumUrl.substringBefore('#')}#video-$index"

    fun videoIndex(url: String): Int? = GalleryUrlUtils.parseUri(url)
        ?.rawFragment?.trim()
        ?.let { VIDEO_FRAGMENT_REGEX.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?.takeIf { it > 0 }

    fun videoId(albumId: String, index: Int): String = "video-$albumId-$index"

    fun siteUri(url: String): URI? = GalleryUrlUtils.parseUri(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            XxCosplaySitePlugin.DESCRIPTOR.matchesHost(uri.host.orEmpty())
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Video -> link.canonicalUrl
        is ResolvedLink.Directory -> link.canonicalUrl
        is ResolvedLink.Feed -> feedUrl(link.request)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = siteUri(url) ?: return null
        val path = uri.rawPath.orEmpty().removeSuffix("/")
        val page = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        if (path.isEmpty()) return ResolvedLink.Feed(FeedRequest(siteId, section = LATEST, page = page))
        if (path == SEARCH_PATH) {
            val query = GalleryUrlUtils.queryParameter(uri, "q")?.trim()?.takeIf { it.isNotEmpty() }
                ?: return null
            return ResolvedLink.Feed(FeedRequest(siteId, query = query, page = page))
        }

        val section = path.substring(1).substringBefore('/')
        val rawSlug = path.substringAfter("/$section/", "")
        if (rawSlug.isEmpty()) {
            val canonicalUrl = directoryUrl(section, page) ?: return null
            return ResolvedLink.Directory(siteId, section, canonicalUrl)
        }
        val slug = HtmlUrlCleaner.decodePathSegment(rawSlug).takeIf(::isValidSlug) ?: return null
        if (section == ALBUMS) {
            val canonicalUrl = "$ORIGIN/$ALBUMS/${HtmlUrlCleaner.encodePathSegment(slug)}"
            val fragment = uri.rawFragment?.trim().orEmpty()
            if (fragment.startsWith("video-", ignoreCase = true)) {
                val index = videoIndex(url) ?: return null
                return ResolvedLink.Video(
                    siteId = siteId,
                    id = videoId(slug, index),
                    canonicalUrl = videoUrl(canonicalUrl, index),
                )
            }
            val pageIndex = PhotoPageAddress.decode(XxCosplaySitePlugin.DESCRIPTOR, url) { canonicalUrl }
                ?.takeIf { it.contentPage == 1 && it.offset == it.flatIndex - 1 }
                ?.flatIndex
            return ResolvedLink.Gallery(siteId, slug, canonicalUrl, pageIndex)
        }
        val scope = collectionScopes[section] ?: return null
        return ResolvedLink.Feed(FeedRequest(siteId, section = section, category = slug, page = page, scope = scope))
    }

    private fun isValidSlug(slug: String): Boolean = slug.isNotBlank() && slug != "." && slug != ".." &&
        slug.none { it == '/' || it == '\\' || it.isISOControl() }
}
