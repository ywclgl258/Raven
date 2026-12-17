package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.ResolvedLink

/** WordPress path and query-param link resolution for [WordPressPhotoRoutes]. */
internal fun WordPressPhotoRoutes.resolveWordPressPathLink(
    scheme: PhotoRouteScheme.WordPressPath,
    segments: List<String>,
    queryParams: Map<String, String>,
): ResolvedLink? {
    val page = resolvePathPage(segments, queryParams)
    val searchQuery = queryParams[scheme.searchQueryParam]?.trim()
    if (!searchQuery.isNullOrEmpty()) {
        if (descriptor.searchScopes.isEmpty()) return null
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, query = searchQuery, page = page))
    }
    if (segments.size >= 2 && segments[0].equals("search", ignoreCase = true)) {
        if (descriptor.searchScopes.isEmpty()) return null
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, query = segments[1], page = page))
    }
    if (segments.size >= 2 && segments[0].equals("category", ignoreCase = true)) {
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, category = segments[1], page = page))
    }
    if (segments.size >= 2 && segments[0].equals("tag", ignoreCase = true)) {
        if (SearchScope.TAG !in descriptor.searchScopes) return null
        return ResolvedLink.Feed(
            FeedRequest(siteId = siteId, query = segments[1], scope = SearchScope.TAG, page = page),
        )
    }
    val catParam = scheme.categoryQueryParam?.let { queryParams[it]?.trim() }
    if (!catParam.isNullOrEmpty()) {
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, category = catParam, page = page))
    }
    val baseSegments = stripWpPageSuffix(segments)
    val popularSegments = scheme.popularPath?.trim('/')?.split('/')?.filter { it.isNotEmpty() }
    if (popularSegments != null && baseSegments.equalsIgnoreCase(popularSegments)) {
        return ResolvedLink.Feed(
            FeedRequest(siteId = siteId, section = "popular", sort = FeedSort.POPULAR, page = page),
        )
    }
    for ((sectionId, mappedPath) in scheme.sectionPaths) {
        val targetSegments = mappedPath.trim('/').split('/').filter { it.isNotEmpty() }
        if (targetSegments.isNotEmpty() && baseSegments.equalsIgnoreCase(targetSegments)) {
            return ResolvedLink.Feed(
                FeedRequest(siteId = siteId, section = sectionId, category = sectionId, page = page),
            )
        }
    }
    if (segments.isEmpty() ||
        (segments.size == 2 && segments[0].equals("page", ignoreCase = true) && segments[1].toIntOrNull() != null)
    ) {
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "latest", page = page))
    }
    return null
}

internal fun WordPressPhotoRoutes.resolveQueryParamPathLink(
    scheme: PhotoRouteScheme.QueryParamWithPathSearch,
    segments: List<String>,
    queryParams: Map<String, String>,
): ResolvedLink? {
    val queryPage = maxOf(
        queryParams[scheme.pageQueryParam]?.toIntOrNull()?.takeIf { it > 0 } ?: 1,
        queryParams["paged"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1,
        extractWpPathPage(segments),
    )
    // `/?s=<q>` and `/search/<q>/` are the same search listing after WordPress normalisation.
    val searchParam = queryParams["s"]?.trim()
    if (!searchParam.isNullOrEmpty()) {
        if (descriptor.searchScopes.isEmpty()) return null
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, query = searchParam, page = queryPage))
    }
    if (segments.size >= 2 && segments[0].equals("search", ignoreCase = true)) {
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, query = segments[1], page = queryPage))
    }
    if (segments.size >= 2 && segments[0].equals("pages", ignoreCase = true)) {
        val slug = segments[1]
        return if (slug.equals("popular", ignoreCase = true)) {
            ResolvedLink.Feed(
                FeedRequest(siteId = siteId, section = "popular", sort = FeedSort.POPULAR, page = queryPage),
            )
        } else {
            ResolvedLink.Feed(
                FeedRequest(siteId = siteId, section = slug, category = slug, page = queryPage),
            )
        }
    }
    if (segments.size >= 2 && segments[0].equals("tag", ignoreCase = true)) {
        return ResolvedLink.Feed(
            FeedRequest(siteId = siteId, query = segments[1], scope = SearchScope.TAG, page = queryPage),
        )
    }
    if (segments.isEmpty()) {
        return ResolvedLink.Feed(FeedRequest(siteId = siteId, section = "latest", page = queryPage))
    }
    return null
}

private fun stripWpPageSuffix(segments: List<String>): List<String> {
    val pageIdx = segments.indexOfFirst { it.equals("page", ignoreCase = true) }
    return if (pageIdx >= 0 && pageIdx + 1 < segments.size && segments[pageIdx + 1].toIntOrNull() != null) {
        segments.subList(0, pageIdx)
    } else {
        segments
    }
}

private fun List<String>.equalsIgnoreCase(other: List<String>): Boolean =
    size == other.size && indices.all { this[it].equals(other[it], ignoreCase = true) }

private fun resolvePathPage(segments: List<String>, queryParams: Map<String, String>): Int =
    maxOf(extractWpPathPage(segments), queryParams["paged"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1)

private fun extractWpPathPage(segments: List<String>): Int {
    val pageIdx = segments.indexOfFirst { it.equals("page", ignoreCase = true) }
    if (pageIdx >= 0 && pageIdx + 1 < segments.size) {
        segments[pageIdx + 1].toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    }
    return 1
}
