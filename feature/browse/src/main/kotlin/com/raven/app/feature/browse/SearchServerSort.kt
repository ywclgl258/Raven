package com.raven.app.feature.browse

import com.raven.app.core.model.FeedSort

private val serverSortFallbacks = mapOf(
    FeedSort.OLDEST to listOf(FeedSort.NEWEST, FeedSort.RELEVANCE),
    FeedSort.LIKES to listOf(FeedSort.RATING, FeedSort.POPULAR, FeedSort.VIEWS),
    FeedSort.RATING to listOf(FeedSort.LIKES, FeedSort.POPULAR, FeedSort.VIEWS),
    FeedSort.VIEWS to listOf(FeedSort.POPULAR, FeedSort.TRENDING, FeedSort.LIKES),
    FeedSort.POPULAR to listOf(FeedSort.VIEWS, FeedSort.TRENDING, FeedSort.LIKES, FeedSort.RATING),
    FeedSort.TRENDING to listOf(FeedSort.POPULAR, FeedSort.VIEWS, FeedSort.NEWEST),
    FeedSort.DURATION to listOf(FeedSort.RELEVANCE, FeedSort.NEWEST),
    FeedSort.NEWEST to listOf(FeedSort.RELEVANCE),
    FeedSort.RELEVANCE to listOf(FeedSort.NEWEST),
    FeedSort.RANDOM to listOf(FeedSort.RELEVANCE, FeedSort.NEWEST),
)

internal fun resolveSearchServerSort(nativeSorts: List<FeedSort>, requested: FeedSort): FeedSort {
    if (nativeSorts.isEmpty()) return requested.takeUnless { it == FeedSort.DEFAULT } ?: FeedSort.RELEVANCE
    if (requested == FeedSort.DEFAULT) return nativeSorts.first()
    if (requested in nativeSorts) return requested
    return serverSortFallbacks[requested].orEmpty().firstOrNull { it in nativeSorts } ?: nativeSorts.first()
}
