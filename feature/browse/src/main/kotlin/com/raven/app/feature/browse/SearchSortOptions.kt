package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.SitePlugin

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

internal fun localSearchFallbackSorts(primaryKind: MediaKind?, nativeSorts: List<FeedSort>): List<FeedSort> =
    checkNotNull(RustParsers.request(878, {
        text("LOCAL_FALLBACK")
        flag(primaryKind == MediaKind.VIDEO || primaryKind == null)
        strings(nativeSorts.map(FeedSort::name))
    }) {
        List(count(Int.SIZE_BYTES)) { FeedSort.valueOf(text()) }
    }) { "Rust local search fallback sorts (op 878) unavailable" }
