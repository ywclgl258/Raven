package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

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

        return when (val scheme = config.routeScheme) {
            is PhotoRouteScheme.WordPressPath -> this.resolveWordPressPathLink(scheme, segments, queryParams)
            is PhotoRouteScheme.QueryParamWithPathSearch -> this.resolveQueryParamPathLink(scheme, segments, queryParams)
            is PhotoRouteScheme.GalleryEpicRoutes -> this.resolveGalleryEpicLink(path, queryParams, httpsUrl)
        }
    }
}
