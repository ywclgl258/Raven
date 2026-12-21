package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem

/** Zero-based server offset for one-based UI pages. Multiply as Long to avoid wrapping. */
fun pageOffset(page: Int, pageSize: Int): Long {
    require(pageSize > 0)
    return (page.coerceAtLeast(1) - 1).toLong() * pageSize
}

/**
 * Sets the page query parameter on a route, replacing any existing `page=` entries and preserving
 * the remaining query parameters and fragment. Page one removes stale page parameters.
 */
fun appendPageQuery(url: String, page: Int): String {
    RustParsers.request(15, { text(url); int(page) }) { text() }?.let { return it }
    val fragmentIndex = url.indexOf('#')
    val withoutFragment = if (fragmentIndex >= 0) url.substring(0, fragmentIndex) else url
    val fragment = if (fragmentIndex >= 0) url.substring(fragmentIndex) else ""
    val queryIndex = withoutFragment.indexOf('?')
    val base = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
    val query = if (queryIndex >= 0) withoutFragment.substring(queryIndex + 1) else ""
    val segments = query.split('&').filter { it.isNotEmpty() }
    val hasPage = segments.any { it.substringBefore('=') == "page" }
    if (page <= 1 && !hasPage) return url
    val updated = if (page <= 1) {
        segments.filterNot { it.substringBefore('=') == "page" }
    } else {
        val result = mutableListOf<String>()
        var replaced = false
        segments.forEach { segment ->
            if (segment.substringBefore('=') == "page") {
                if (!replaced) {
                    result += "page=$page"
                    replaced = true
                }
            } else {
                result += segment
            }
        }
        if (!replaced) result += "page=$page"
        result
    }
    val queryString = if (updated.isEmpty()) "" else "?" + updated.joinToString("&")
    return base + queryString + fragment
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
