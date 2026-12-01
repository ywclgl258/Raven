package com.raven.app.core.sitespi

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem

/** Zero-based server offset for one-based UI pages. Multiply as Long to avoid wrapping. */
fun pageOffset(page: Int, pageSize: Int): Long {
    require(pageSize > 0)
    return (page.coerceAtLeast(1) - 1).toLong() * pageSize
}

/** Append the page to a base route that has no page parameter; page one uses the original URL. */
fun appendPageQuery(url: String, page: Int): String {
    if (page <= 1) return url
    val base = url.substringBefore('#')
    val separator = when {
        '?' !in base -> "?"
        base.endsWith('?') || base.endsWith('&') -> ""
        else -> "&"
    }
    return "$base${separator}page=$page" + url.substring(base.length)
}

/** Use the upstream last page even if local filtering removed every item on this page. */
fun numberedFeedPage(
    items: List<MediaItem>,
    page: Int,
    lastPage: Int?,
    title: String? = null,
    fromCache: Boolean = false,
): FeedPage {
    val current = page.coerceAtLeast(1)
    val total = maxOf(current, lastPage ?: current)
    val hasMore = current < total
    return FeedPage(
        items = items,
        nextPage = if (hasMore) current + 1 else null,
        hasMore = hasMore,
        totalPages = total,
        title = title,
        fromCache = fromCache,
    )
}

/** Offset-based feeds keep the wire total and may stop on an empty recommendation or ranking page. */
fun offsetFeedPage(
    items: List<MediaItem>,
    page: Int,
    offset: Long,
    totalCount: Int,
    title: String,
    stopOnEmpty: Boolean = false,
): FeedPage {
    val hasMore = page < Int.MAX_VALUE && offset + items.size < totalCount && (!stopOnEmpty || items.isNotEmpty())
    return FeedPage(
        items = items,
        nextPage = if (hasMore) page + 1 else null,
        hasMore = hasMore,
        totalCount = totalCount,
        title = title,
    )
}
