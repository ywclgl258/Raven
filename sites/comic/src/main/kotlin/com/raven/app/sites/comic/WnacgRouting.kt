package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import org.jsoup.nodes.Element

internal fun WnacgSitePlugin.parsePageIdentity(raw: String): WnacgSitePlugin.PageIdentity? {
    val parsed = ComicUrl.parse(raw) ?: return null
    val index = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 && it.toString() == parsed.fragment }
        ?: return null
    val canonical = canonicalGalleryUrl(raw) ?: return null
    if (WN_CHAPTER.matches(parsed.encodedPath)) return WnacgSitePlugin.PageIdentity(descriptor.baseUrl + parsed.encodedPath, index)
    return WnacgSitePlugin.PageIdentity(canonical = canonical, index = index)
}

internal fun WnacgSitePlugin.buildGalleryPage(
    identity: WnacgSitePlugin.PageIdentity,
    urls: List<String>,
    cdnOffset: Int = 0,
): GalleryPage {
    val idx = identity.index
    if (idx !in 1..urls.size) {
        throw SiteException.NotFound("页码超出范围：$idx / ${urls.size}", siteId = SiteId.WNACG)
    }
    val rawImageUrl = urls[idx - 1]
    val finalImageUrl = if (cdnOffset > 0) rotateImageHost(rawImageUrl, cdnOffset) else rawImageUrl
    val pageUrl = if (cdnOffset > 0) {
        "${identity.canonical}?cdn=$cdnOffset#$idx"
    } else {
        "${identity.canonical}#$idx"
    }
    return GalleryPage(
        index = idx,
        pageUrl = pageUrl,
        imageUrl = finalImageUrl,
    )
}

internal fun WnacgSitePlugin.rotateImageHost(rawUrl: String, cdnOffset: Int): String {
    val parsed = ComicUrl.parseStrictHttps(rawUrl) ?: return rawUrl
    val currentIndex = WnacgSitePlugin.IMAGE_HOST_LIST.indexOfFirst { it.equals(parsed.host, ignoreCase = true) }
    val nextIndex = if (currentIndex >= 0) {
        (currentIndex + cdnOffset) % WnacgSitePlugin.IMAGE_HOST_LIST.size
    } else {
        cdnOffset % WnacgSitePlugin.IMAGE_HOST_LIST.size
    }
    return parsed.withHost(WnacgSitePlugin.IMAGE_HOST_LIST[nextIndex]).toString()
}

internal fun WnacgSitePlugin.detectLanguage(categoryLabel: String): String? = when {
    categoryLabel.contains("漢化") || categoryLabel.contains("汉化") || categoryLabel.contains("中文") -> "chinese"
    categoryLabel.contains("日語") || categoryLabel.contains("日语") || categoryLabel.contains("生肉") -> "japanese"
    categoryLabel.contains("English", ignoreCase = true) || categoryLabel.contains("英語") || categoryLabel.contains("英语") -> "english"
    else -> null
}

internal fun WnacgSitePlugin.canonicalGalleryUrl(raw: String): String? {
    val parsed = ComicUrl.parse(raw)?.takeIf { isSiteUrl(it) } ?: return null
    val path = parsed.encodedPath
    val galleryPath = if (path.startsWith("/photos-slide-aid-") && path.contains("-sid-")) {
        val sid = path.substringAfter("-sid-").removeSuffix(".html")
        if (!path.endsWith(".html") || sid.toLongOrNull()?.takeIf { it > 0 }?.toString() != sid) return null
        path.substringBefore("-sid-") + ".html"
    } else path
    val aid = WnacgSitePlugin.GALLERY_PATH_REGEX.matchEntire(galleryPath)?.groupValues?.get(1) ?: return null
    return "${descriptor.baseUrl}/photos-index-aid-$aid.html"
}

internal fun WnacgSitePlugin.isSearchFeedPath(path: String): Boolean =
    path == "/search/index.php" || path == "/search/" || path == "/search"

internal fun WnacgSitePlugin.parseFeedLink(raw: String): FeedRequest? {
    val parsed = ComicUrl.parse(raw)?.takeIf { isSiteUrl(it) } ?: return null
    if (isSearchFeedPath(parsed.encodedPath)) {
        val query = parsed.queryParameter("q")?.takeIf { it.isNotBlank() } ?: return null
        val page = parsed.queryParameter("p")?.let { pStr ->
            pStr.toIntOrNull()?.takeIf { it > 0 } ?: return null
        } ?: 1
        return FeedRequest(siteId = SiteId.WNACG, query = query, page = page, scope = SearchScope.ALL)
    }
    val singleSegment = parsed.pathSegments.singleOrNull()?.let { "/$it" } ?: return null
    WnacgSitePlugin.TAG_PATH_REGEX.matchEntire(singleSegment)?.let { m ->
        val page = m.groupValues[1].ifEmpty { "1" }.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val tag = m.groupValues[2].replace('+', ' ').trim()
        if (tag.isEmpty()) return null
        return FeedRequest(siteId = SiteId.WNACG, query = tag, page = page, scope = SearchScope.TAG)
    }
    WnacgSitePlugin.CATE_PATH_REGEX.matchEntire(singleSegment)?.let { m ->
        val page = m.groupValues[1].ifEmpty { "1" }.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val cate = m.groupValues[2].trim()
        if (cate.isEmpty()) return null
        return FeedRequest(siteId = SiteId.WNACG, category = cate, page = page)
    }
    return null
}

internal fun WnacgSitePlugin.extractGalleryId(canonical: String): String =
    canonical.substringAfterLast("-aid-").removeSuffix(".html")

internal fun WnacgSitePlugin.isSiteUrl(url: ComicUrl): Boolean =
    url.isDefaultHttpsPort && descriptor.matchesHost(url.host)

internal fun WnacgSitePlugin.extractCoverUrl(base: ComicUrl, img: Element?): String =
    img?.let { validateMediaUrl(base, it.attr("src"), WnacgSitePlugin.COVER_HOSTS, WnacgSitePlugin.COVER_HOST_REGEX) }
        .orEmpty()

internal fun WnacgSitePlugin.validateMediaUrl(
    base: ComicUrl,
    raw: String,
    allowedHosts: Set<String>,
    hostRegex: Regex? = null,
): String? {
    val value = raw.trim().takeIf { it.isNotEmpty() } ?: return null
    val resolved = if (value.startsWith("//")) {
        ComicUrl.parseStrictHttps("https:$value")
    } else {
        base.resolve(value)?.takeIf { it.isDefaultHttpsPort }
    } ?: return null
    val matchesRegex = when {
        hostRegex != null -> hostRegex.matches(resolved.host)
        allowedHosts === WnacgSitePlugin.IMAGE_HOSTS -> WnacgSitePlugin.IMAGE_HOST_REGEX.matches(resolved.host)
        allowedHosts === WnacgSitePlugin.COVER_HOSTS -> WnacgSitePlugin.COVER_HOST_REGEX.matches(resolved.host)
        else -> false
    }
    val hostAllowed = isSiteUrl(resolved) || resolved.host in allowedHosts || matchesRegex
    if (!hostAllowed) return null
    if (!WnacgSitePlugin.IMAGE_EXTENSION_REGEX.containsMatchIn(resolved.encodedPath)) return null
    return resolved.toString()
}
