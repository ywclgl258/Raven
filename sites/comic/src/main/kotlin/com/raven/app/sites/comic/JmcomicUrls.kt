package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedTitles

internal fun JmcomicSitePlugin.isRedirectAllowed(initial: ComicUrl, target: ComicUrl): Boolean {
    if (!isSiteUrl(target) || target.fragment != null) return false
    if (initial.encodedPath == JmcomicSitePlugin.SEARCH_PATH) {
        val album = parseIdentity(target)
        val searchId = initial.queryParameter("search_query")?.trim()
        if (album?.kind == "album" && searchId == album.id) return true
    }
    val identity = parseIdentity(initial)
    return if (identity != null) {
        parseIdentity(target) == identity && target.rawQuery == initial.rawQuery
    } else {
        target.encodedPath == initial.encodedPath && parseFeedLink(target) == parseFeedLink(initial)
    }
}

internal fun JmcomicSitePlugin.parseFeedLink(url: ComicUrl): FeedRequest? {
    if (!isSiteUrl(url)) return null
    val page = url.queryParameter("page")?.let { parsePositiveInt(it) ?: return null } ?: 1
    return when {
        url.encodedPath == JmcomicSitePlugin.SEARCH_PATH -> {
            val query = url.queryParameter("search_query")?.takeIf { it.isNotBlank() } ?: return null
            val sort = JmcomicSitePlugin.parseSortQueryParam(url.queryParameter("o")) ?: FeedSort.RELEVANCE
            val scope = when (url.queryParameter("main_tag")) {
                "0" -> SearchScope.CHARACTER
                "2" -> SearchScope.AUTHOR
                "3" -> SearchScope.TAG
                else -> SearchScope.ALL
            }
            FeedRequest(siteId = SiteId.JMCOMIC, query = query, scope = scope, sort = sort, page = page)
        }
        url.encodedPath == JmcomicSitePlugin.CATALOGUE_PATH -> {
            val oParam = url.queryParameter("o")
            val sort = if (oParam == null) FeedSort.NEWEST else JmcomicSitePlugin.parseSortQueryParam(oParam) ?: return null
            FeedRequest(siteId = SiteId.JMCOMIC, section = "latest", sort = sort, page = page)
        }
        url.encodedPath.startsWith("${JmcomicSitePlugin.CATALOGUE_PATH}/") -> {
            val slug = url.pathSegments.getOrNull(1)?.lowercase()
            val oParam = url.queryParameter("o")
            val sort = if (oParam == null) FeedSort.NEWEST else JmcomicSitePlugin.parseSortQueryParam(oParam)
            if (url.pathSegments.size == 2 && slug in JmcomicSitePlugin.CATEGORY_SLUGS && sort != null) {
                FeedRequest(siteId = SiteId.JMCOMIC, category = slug, sort = sort, page = page)
            } else {
                null
            }
        }
        else -> {
            parseIdentity(url)
                ?.takeIf { it.kind == "album" && url.fragment == JmcomicSitePlugin.CHAPTERS_FRAGMENT }
                ?.let {
                    FeedRequest(
                        siteId = SiteId.JMCOMIC,
                        section = JmcomicSitePlugin.CHAPTERS_SECTION,
                        category = it.id,
                    )
                }
        }
    }
}

internal fun JmcomicSitePlugin.parseSiteUrl(raw: String): ComicUrl? =
    ComicUrl.parseStrictHttps(raw)?.takeIf { isSiteUrl(it) }

internal fun JmcomicSitePlugin.parseIdentity(raw: String): JmcomicSitePlugin.ResourceIdentity? =
    parseSiteUrl(raw)?.let { parseIdentity(it) }

internal fun JmcomicSitePlugin.parseIdentity(url: ComicUrl): JmcomicSitePlugin.ResourceIdentity? {
    if (!isSiteUrl(url)) return null
    val match = JmcomicSitePlugin.RESOURCE_PATH_REGEX.matchEntire(url.encodedPath) ?: return null
    val kind = match.groupValues[1]
    val id = match.groupValues[2]
    return if (isValidId(id)) JmcomicSitePlugin.ResourceIdentity(kind, id) else null
}

internal fun JmcomicSitePlugin.canonicalResourceUrl(identity: JmcomicSitePlugin.ResourceIdentity): String =
    "${descriptor.baseUrl}/${identity.kind}/${identity.id}"

internal fun JmcomicSitePlugin.buildPageUrl(chapterId: String, pageIndex: Int): String =
    "${canonicalResourceUrl(JmcomicSitePlugin.ResourceIdentity("photo", chapterId))}#$pageIndex"

internal fun JmcomicSitePlugin.validateMediaUrl(base: ComicUrl, raw: String): ComicUrl? {
    val trimmed = raw.trim().takeIf { it.isNotEmpty() } ?: return null
    val resolved = base.resolve(trimmed)?.takeIf { it.isDefaultHttpsPort && it.fragment == null } ?: return null
    val allowed = resolved.host in JmcomicSitePlugin.CDN_HOSTS ||
        JmcomicSitePlugin.CDN_HOST_REGEX.matches(resolved.host) ||
        isSiteUrl(resolved)
    return if (allowed) resolved else null
}

internal fun JmcomicSitePlugin.isSiteUrl(url: ComicUrl): Boolean =
    url.isDefaultHttpsPort && url.host in mirrorRouter.candidateHosts()

internal fun JmcomicSitePlugin.isChaptersRequest(request: FeedRequest): Boolean {
    val category = request.category
    return request.section.equals(JmcomicSitePlugin.CHAPTERS_SECTION, ignoreCase = true) ||
        (category != null && isValidId(category.trim()))
}

internal fun JmcomicSitePlugin.extractChaptersAlbumId(request: FeedRequest): String? {
    request.category?.trim()?.takeIf { isValidId(it) }?.let { return it }
    request.query?.trim()?.takeIf { isValidId(it) }?.let { return it }
    return null
}

internal fun JmcomicSitePlugin.feedHeading(request: FeedRequest): String {
    val query = request.query
    return when {
        isChaptersRequest(request) -> "全部章节"
        !query.isNullOrBlank() -> query.trim()
        else -> FeedTitles.categoryTitle(request.category, JmcomicSitePlugin.CATEGORIES)
            ?: FeedTitles.knownSectionTitle(request.section, JmcomicSitePlugin.CATEGORIES)
            ?: JmcomicSitePlugin.POPULAR_SECTION.title.takeIf { request.section == JmcomicSitePlugin.POPULAR_SECTION.id }
            ?: "最新漫画"
    }
}

internal fun JmcomicSitePlugin.isValidId(id: String): Boolean =
    JmcomicSitePlugin.POSITIVE_ID_REGEX.matches(id) && id.toLongOrNull() != null

internal fun JmcomicSitePlugin.parsePositiveInt(raw: String?): Int? =
    raw?.takeIf(JmcomicSitePlugin.POSITIVE_ID_REGEX::matches)?.toIntOrNull()
