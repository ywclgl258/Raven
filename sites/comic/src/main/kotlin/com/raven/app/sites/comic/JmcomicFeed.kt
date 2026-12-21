package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import org.jsoup.nodes.Document

internal suspend fun JmcomicSitePlugin.executeFeed(request: FeedRequest): FeedPage {
    val canonicalUrl = resolveFeedUrl(request)
    return withMirror { host ->
        val page = fetchPublicPage(canonicalUrl, host)
        val redirectedAlbumId = searchRedirectAlbumId(request, page.location)
        when {
            isChaptersRequest(request) -> {
                val albumId = extractChaptersAlbumId(request)
                    ?: throw SiteException.ParseError("无法识别禁漫天堂漫画编号", siteId = SiteId.JMCOMIC)
                buildChapterFeed(parseAlbum(page, albumId))
            }
            redirectedAlbumId != null -> {
                val album = parseAlbum(page, redirectedAlbumId)
                FeedPage(
                    items = listOf(album.item),
                    nextPage = null,
                    hasMore = false,
                    totalCount = 1,
                    totalPages = 1,
                    title = feedHeading(request),
                )
            }
            else -> {
                val heading = feedHeading(request)
                htmlParser.nativeFeed(page, request, heading) ?: parseFeed(page.document(), request, heading)
            }
        }
    }
}

internal suspend fun JmcomicSitePlugin.loadChapter(
    chapterId: String,
    forceReload: Boolean,
): JmcomicSitePlugin.ParsedChapter {
    val routeKey = httpClient.currentRouteKey(mirrorProbeUrls)
    return withMirror { host ->
        val cacheKey = "$routeKey|$host|$chapterId"
        chapterCache.getOrPutSuspend(cacheKey, forceReload) {
            val canonical = canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("photo", chapterId))
            val page = fetchPublicPage(canonical, host)
            htmlParser.nativeChapter(page, chapterId) ?: parseChapter(page.document(), chapterId)
        }
    }
}

internal fun JmcomicSitePlugin.resolveFeedUrl(request: FeedRequest): String {
    if (isChaptersRequest(request)) {
        val albumId = extractChaptersAlbumId(request)
            ?: throw SiteException.ParseError("无法识别禁漫天堂漫画编号", siteId = SiteId.JMCOMIC)
        return canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("album", albumId))
    }
    if (request.page <= 0) {
        throw SiteException.ParseError("页码无效：${request.page}", siteId = SiteId.JMCOMIC)
    }
    var builder = ComicUrl.requireParse(descriptor.baseUrl, SiteId.JMCOMIC)
    val sortParam = JmcomicSitePlugin.sortToQueryParam(request.sort)
    val query = request.query?.trim().orEmpty()
    val sectionSort = JmcomicSitePlugin.POPULAR_SECTION.takeIf { request.section == it.id }?.defaultSort
    RustParsers.request(314, {
        int(request.page)
        text(query)
        text(request.scope.name)
        text(sortParam.orEmpty())
        if (query.isEmpty()) {
            text(request.category.orEmpty())
            text(request.section.orEmpty())
            text(sectionSort?.let { JmcomicSitePlugin.sortToQueryParam(it) }.orEmpty())
            strings(JmcomicSitePlugin.CATEGORY_SLUGS)
        }
    }) { feedRoute(builder) }?.let { return it }
    if (query.isNotEmpty()) {
        builder = builder.addPathSegments("search/photos")
            .addQueryParameter("search_query", query)
        when (request.scope) {
            SearchScope.AUTHOR -> builder = builder.addQueryParameter("main_tag", "2")
            SearchScope.TAG -> builder = builder.addQueryParameter("main_tag", "3")
            SearchScope.CHARACTER -> builder = builder.addQueryParameter("main_tag", "0")
            else -> Unit
        }
        if (sortParam != null) builder = builder.addQueryParameter("o", sortParam)
        if (request.page > 1) builder = builder.addQueryParameter("page", request.page.toString())
        return builder.toString()
    }

    val categorySlug = request.category?.trim()?.lowercase()?.takeIf { it in JmcomicSitePlugin.CATEGORY_SLUGS }
        ?: request.section?.trim()?.lowercase()?.takeIf { it in JmcomicSitePlugin.CATEGORY_SLUGS }
    builder = builder.addPathSegment("albums")
    if (categorySlug != null) {
        builder = builder.addPathSegment(categorySlug)
    }
    val order = sortParam ?: sectionSort?.let { JmcomicSitePlugin.sortToQueryParam(it) } ?: "mr"
    builder = builder.addQueryParameter("o", order)
    if (request.page > 1) builder = builder.addQueryParameter("page", request.page.toString())
    return builder.toString()
}

internal fun JmcomicSitePlugin.searchRedirectAlbumId(request: FeedRequest, location: String): String? {
    val query = request.query?.trim().orEmpty()
    if (!isValidId(query)) return null
    val identity = parseIdentity(location) ?: return null
    return identity.id.takeIf { identity.kind == "album" }
}

internal fun JmcomicSitePlugin.parseFeed(doc: Document, request: FeedRequest, heading: String): FeedPage =
    htmlParser.parseFeed(doc, request, heading)

internal fun JmcomicSitePlugin.parseAlbum(page: JmPublicPage, expectedId: String): JmcomicSitePlugin.ParsedAlbum =
    htmlParser.nativeAlbum(page, expectedId) ?: parseAlbum(page.document(), expectedId)

internal fun JmcomicSitePlugin.parseAlbum(doc: Document, expectedId: String): JmcomicSitePlugin.ParsedAlbum =
    htmlParser.parseAlbum(doc, expectedId)

internal fun JmcomicSitePlugin.buildChapterFeed(album: JmcomicSitePlugin.ParsedAlbum): FeedPage =
    htmlParser.buildChapterFeed(album)

internal fun JmcomicSitePlugin.parseChapter(doc: Document, chapterId: String): JmcomicSitePlugin.ParsedChapter =
    htmlParser.parseChapter(doc, chapterId)

internal fun JmcomicSitePlugin.buildGalleryDetail(
    album: JmcomicSitePlugin.ParsedAlbum?,
    chapter: JmcomicSitePlugin.ParsedChapter,
): GalleryDetail =
    htmlParser.buildGalleryDetail(album, chapter)

internal fun JmcomicSitePlugin.buildGalleryPage(
    chapter: JmcomicSitePlugin.ParsedChapter,
    pageIndex: Int,
    cdnOffset: Int = 0,
): GalleryPage {
    if (pageIndex !in 1..chapter.pages.size) {
        throw SiteException.NotFound("页码超出范围：$pageIndex / ${chapter.pages.size}", siteId = SiteId.JMCOMIC)
    }
    val p = chapter.pages[pageIndex - 1]
    val finalImageUrl = if (cdnOffset > 0) rotateCdnHost(p.imageUrl, cdnOffset) else p.imageUrl
    val baseUrl = canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("photo", chapter.id))
    val pageUrl = if (cdnOffset > 0) "$baseUrl?cdn=$cdnOffset#$pageIndex" else "$baseUrl#$pageIndex"
    return GalleryPage(
        index = pageIndex,
        pageUrl = pageUrl,
        imageUrl = finalImageUrl,
        stripCount = p.stripCount,
        unscrambleSeed = p.unscrambleSeed,
    )
}

internal fun JmcomicSitePlugin.rotateCdnHost(rawUrl: String, cdnOffset: Int): String {
    val parsed = ComicUrl.parseStrictHttps(rawUrl) ?: return rawUrl
    val currentIdx = JmcomicSitePlugin.CDN_HOST_LIST.indexOfFirst { it.equals(parsed.host, ignoreCase = true) }
    val nextIdx = if (currentIdx >= 0) {
        (currentIdx + cdnOffset) % JmcomicSitePlugin.CDN_HOST_LIST.size
    } else {
        cdnOffset % JmcomicSitePlugin.CDN_HOST_LIST.size
    }
    return parsed.withHost(JmcomicSitePlugin.CDN_HOST_LIST[nextIdx]).toString()
}
