package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.discussionPage
import org.jsoup.Jsoup

/**
 * Gallery detail, preview paging, and page-image resolution for [EhSharedEngine].
 */

private suspend fun EhSharedEngine.galleryAddress(url: String): String {
    requireAccess()
    return canonicalGalleryUrl(url) ?: ehGalleryFromSharedPage(url)
        ?: throw SiteException.ParseError("无法识别画廊地址：$url", siteId = siteId)
}

internal fun EhSharedEngine.galleryComments() = WorkCommentSource { url, offset ->
    val canonical = galleryAddress(url)
    val galleryId = canonical.substringAfter("/g/").substringBefore('/')
    val html = fetchHtml(canonical, allowCache = false)
    checkAccess(html)
    val doc = Jsoup.parse(html, canonical)
    val expandable = doc.select("#cdiv a[href]").any { link ->
        val target = link.absUrl("href")
        val parsed = ComicUrl.parseStrictHttps(target)
        canonicalGalleryUrl(target) == canonical && parsed?.queryParameter("hc") == "1"
    }
    val comments = if (!expandable) doc else {
        val full = fetchHtml("${canonical}?hc=1", allowCache = false)
        checkAccess(full)
        Jsoup.parse(full, canonical)
    }
    parseEhGalleryComments(comments).discussionPage(galleryId, offset) { id -> id.all(Char::isDigit) }
}

internal suspend fun EhSharedEngine.ehLoadGalleryDetail(url: String): GalleryDetail {
    val canonical = galleryAddress(url)
    val cacheKey = previewCacheKey(canonical, 0)
    val html = fetchHtml(canonical)
    val detail = parseGalleryDetail(html, canonical)
    previewPageCache.put(cacheKey, detail.pages)
    return detail
}

private suspend fun EhSharedEngine.ehGalleryFromSharedPage(url: String): String? {
    val page = linkResolver.resolve(url) as? ResolvedLink.Gallery ?: return null
    if (page.pageIndex == null) return null
    val html = fetchHtml(page.canonicalUrl)
    checkAccess(html)
    // A single-image link carries an image key. The gallery token is in its back link.
    return Jsoup.parse(html, page.canonicalUrl).select("a[href]").firstNotNullOfOrNull { anchor ->
        canonicalGalleryUrl(anchor.absUrl("href"))?.takeIf { gallery ->
            ComicUrl.parse(gallery)?.pathSegments?.getOrNull(1) == page.id
        }
    }
}

internal suspend fun EhSharedEngine.ehLoadGalleryPage(
    detail: GalleryDetail,
    pageIndex: Int,
    forceReload: Boolean,
): GalleryPage {
    requireAccess()
    if (pageIndex !in 1..detail.pageCount) {
        throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = siteId)
    }
    val pageUrl = ehResolvePageLink(detail, pageIndex, forceReload)
    return ehResolvePageImage(pageUrl = pageUrl, preferOriginal = false, forceReload = forceReload)
}

internal suspend fun EhSharedEngine.ehResolvePageImage(
    pageUrl: String,
    preferOriginal: Boolean,
    forceReload: Boolean,
): GalleryPage {
    requireAccess()
    val index = extractPageIndex(pageUrl)
        ?: throw SiteException.ParseError("无法识别漫画页地址：$pageUrl", siteId = siteId)
    val response = fetchHtmlResponse(pageUrl, allowCache = !forceReload)
    return parsePageImage(
        body = response.bodyText(),
        pageUrl = pageUrl,
        expectedIndex = index,
        preferOriginal = preferOriginal,
    ).let { page ->
        if (page.originalImageUrl == null || isEhOriginalPageResponse(pageUrl, response.finalUrl, descriptor)) page
        else page.copy(originalImageUrl = null)
    }
}

internal fun EhSharedEngine.ehReloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
    val token = page.reloadToken?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val shouldRetryWithToken = when (cause) {
        is SiteException.Forbidden -> !cause.isChallenge
        is SiteException.TlsError -> true
        is SiteException.Network -> true
        else -> false
    }
    if (!shouldRetryWithToken) return null
    val parsed = ComicUrl.parseStrictHttps(page.pageUrl) ?: return null
    if (!descriptor.matchesHost(parsed.host)) return null
    return parsed.setQueryParameter("nl", token).toString()
}

private suspend fun EhSharedEngine.ehResolvePageLink(
    detail: GalleryDetail,
    pageIndex: Int,
    forceReload: Boolean,
): String {
    detail.pages.firstOrNull { it.index == pageIndex }?.let { return it.pageUrl }
    val canonical = canonicalGalleryUrl(detail.item.url)
        ?: throw SiteException.ParseError("画廊地址无效：${detail.item.url}", siteId = siteId)
    val perPreviewPage = (detail.previewPageSize ?: detail.pages.size).coerceAtLeast(1)
    val bucket = (pageIndex - 1) / perPreviewPage
    val cacheKey = previewCacheKey(canonical, bucket)

    val cached = if (forceReload) null else previewPageCache.get(cacheKey)
    val bucketPages = cached ?: run {
        val pagedUrl = ComicUrl.requireParse(canonical, siteId)
            .setQueryParameter("p", bucket.toString())
            .toString()
        val html = fetchHtml(pagedUrl, allowCache = !forceReload)
        checkAccess(html)
        val doc = Jsoup.parse(html, pagedUrl)
        parsePreviewLinks(doc).also { previewPageCache.put(cacheKey, it) }
    }

    return bucketPages.firstOrNull { it.index == pageIndex }?.pageUrl
        ?: throw SiteException.NotFound("原站没有返回第 $pageIndex 页，请刷新画廊后重试", siteId = siteId)
}
