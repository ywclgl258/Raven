package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import java.util.Optional

/** Maps photo site URLs to feed, directory, and gallery routes. */
internal class WordPressPhotoRoutes(internal val config: PhotoSiteConfig) : LinkResolver {
    internal val descriptor get() = config.descriptor
    internal val siteId get() = descriptor.id

    override fun canHandle(url: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        val host = uri.host?.lowercase() ?: return false
        return descriptor.matchesHost(host)
    }

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        val httpsUrl = normalizeToSiteHttps(url) ?: return null
        canonicalizePostUrl(httpsUrl)?.let { return it }
        return httpsUrl
    }

    override fun resolve(url: String): ResolvedLink? {
        if (!canHandle(url)) return null
        val httpsUrl = normalizeToSiteHttps(url) ?: return null
        val uri = GalleryUrlUtils.parseUri(httpsUrl) ?: return null

        // 1. Check post / gallery URL (including optional #flatIndex-contentPage-offset fragment)
        val canonicalPost = canonicalizePostUrl(httpsUrl)
        if (canonicalPost != null) {
            val postId = extractPostId(canonicalPost) ?: return null
            val pageIndex = decodePageIdentity(httpsUrl)?.flatIndex
            return ResolvedLink.Gallery(
                siteId = siteId,
                id = postId,
                canonicalUrl = canonicalPost,
                pageIndex = pageIndex,
            )
        }

        // 2. Check route-scheme specific feeds & directories
        return resolveNonPostLink(uri, httpsUrl)
    }

    // ---- Route Building & Parsing (Internal / Testable) ----

    fun canonicalizePostUrl(rawUrl: String): String? =
        config.postUrlRule.canonicalUrl(rawUrl, descriptor)

    fun extractPostId(canonicalUrl: String): String? =
        config.postUrlRule.extractPostId(canonicalUrl)

    fun decodePageIdentity(rawUrl: String): PhotoPageIdentity? =
        config.postUrlRule.decodePageIdentity(rawUrl, descriptor)

    private fun normalizeToSiteHttps(rawUrl: String): String? {
        val normalized = UrlSanitizer.normalizeHttpsUrl(rawUrl, preserveFragment = true) ?: return null
        val uri = GalleryUrlUtils.parseUri(normalized) ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!descriptor.matchesHost(host)) return null
        // Preserve defaultHost casing/www prefix consistently
        val portPart = if (uri.port > 0 && uri.port != 443 && uri.port != 80) ":${uri.port}" else ""
        val pathPart = uri.rawPath.orEmpty().ifEmpty { "/" }
        val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragmentPart = uri.rawFragment?.let { "#$it" }.orEmpty()
        return "https://${descriptor.defaultHost}$portPart$pathPart$queryPart$fragmentPart"
    }

    private fun resolveNonPostLink(uri: java.net.URI, httpsUrl: String): ResolvedLink? {
        val path = uri.rawPath.orEmpty()
        val segments = GalleryUrlUtils.pathSegments(uri)
        val queryParams = GalleryUrlUtils.queryParameters(uri)
        if (segments.size == 1 && descriptor.sections.any { it.isDirectory && it.id == segments.first() }) {
            return ResolvedLink.Directory(siteId, segments.first(), httpsUrl)
        }
        if (segments.firstOrNull() == "models" && descriptor.sections.any { it.isDirectory && it.id == "models" }) {
            val page = when {
                segments.size == 2 -> 1
                segments.size == 4 && segments[2] == "page" -> segments[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
                else -> return null
            }
            if (gallerySlug(segments[1]) == null) return null
            return ResolvedLink.Feed(FeedRequest(siteId, section = "models", category = segments[1], page = page))
        }

        return nativeArchiveLink(path, segments, queryParams, httpsUrl)
    }
}

/** Only pass public search, page and category values, leaving the full URL on the host. */
internal fun WordPressPhotoRoutes.nativeArchiveLink(
    path: String,
    segments: List<String>,
    params: Map<String, String>,
    httpsUrl: String,
): ResolvedLink? = checkNotNull(RustParsers.request(238, {
    val scheme = config.routeScheme
    if (scheme is PhotoRouteScheme.GalleryEpicRoutes) {
        int(2)
        text(path)
        text(params["coserName"].orEmpty())
    } else {
        val wp = scheme as? PhotoRouteScheme.WordPressPath
        val blocks = scheme as? PhotoRouteScheme.QueryParamWithPathSearch
        int(if (blocks == null) 0 else 1)
        strings(segments)
        text(params[wp?.searchQueryParam ?: "s"].orEmpty())
        text(params["paged"].orEmpty())
        flag(descriptor.searchScopes.isNotEmpty())
        flag(SearchScope.TAG in descriptor.searchScopes)
        text(blocks?.pageQueryParam?.let(params::get).orEmpty())
        text(wp?.categoryQueryParam?.let(params::get).orEmpty())
        text(wp?.popularPath.orEmpty())
        val sections = wp?.sectionPaths.orEmpty()
        int(sections.size)
        sections.forEach { (id, route) ->
            text(id)
            text(route)
        }
    }
}) {
    val link = when (int()) {
        0 -> null
        1 -> ResolvedLink.Feed(
            FeedRequest(
                siteId = siteId,
                section = text().ifEmpty { null },
                category = text().ifEmpty { null },
                query = text().ifEmpty { null },
                scope = SearchScope.valueOf(text()),
                page = int().also { require(it > 0) },
                sort = if (flag()) FeedSort.POPULAR else FeedSort.DEFAULT,
            ),
        )
        2 -> {
            val section = text()
            val suffix = text()
            require(config.routeScheme is PhotoRouteScheme.GalleryEpicRoutes)
            require(suffix.isEmpty() || suffix.startsWith("/en/"))
            ResolvedLink.Directory(siteId, section, if (suffix.isEmpty()) httpsUrl else descriptor.baseUrl + suffix)
        }
        else -> throw IllegalArgumentException("Unknown archive link tag")
    }
    Optional.ofNullable(link)
}) { "Rust op 238 unavailable" }.orElse(null)
