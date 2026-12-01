package com.raven.app.feature.browse

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.SitePlugin

private val galleryFallbackSorts = listOf(FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.VIEWS, FeedSort.LIKES, FeedSort.RATING)
private val videoFallbackSorts = galleryFallbackSorts + FeedSort.DURATION

internal fun nativeSearchSorts(plugin: SitePlugin?, scope: SearchScope): List<FeedSort> {
    if (plugin == null) return listOf(FeedSort.RELEVANCE)
    val explicit = plugin.searchSource?.supportedSearchSorts(scope).orEmpty()
    if (explicit.isNotEmpty()) return explicit.distinct()
    val fromFeed = plugin.feedSource?.supportedSorts(FeedRequest(siteId = plugin.id, query = "q", scope = scope)).orEmpty()
    if (fromFeed.isNotEmpty()) return fromFeed.distinct()
    val fromDescriptor = plugin.descriptor.feedSorts
    if (fromDescriptor.isEmpty()) return listOf(FeedSort.RELEVANCE)
    return buildList {
        if (scope == SearchScope.ALL) add(FeedSort.RELEVANCE)
        fromDescriptor.forEach { if (it !in this) add(it) }
    }
}

internal fun localSearchFallbackSorts(primaryKind: MediaKind?, nativeSorts: List<FeedSort>): List<FeedSort> {
    val candidates = if (primaryKind == MediaKind.VIDEO || primaryKind == null) videoFallbackSorts else galleryFallbackSorts
    return candidates.filter { it !in nativeSorts }
}
