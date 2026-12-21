package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem

private val dateSortKeyRegex = Regex("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?:[T\\s](\\d{1,2}):(\\d{2}))?")

internal fun parseDateSortKey(raw: String?): Long? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val match = dateSortKeyRegex.find(text) ?: return null
    val year = match.groupValues[1].toLongOrNull() ?: return null
    val month = match.groupValues[2].toLongOrNull()?.coerceIn(1L, 12L) ?: return null
    val day = match.groupValues[3].toLongOrNull()?.coerceIn(1L, 31L) ?: return null
    val hour = match.groupValues[4].toLongOrNull()?.coerceIn(0L, 23L) ?: 0L
    val minute = match.groupValues[5].toLongOrNull()?.coerceIn(0L, 59L) ?: 0L
    return ((((year * 100L + month) * 100L + day) * 100L + hour) * 100L) + minute
}

private val viewsComparator = compareBy<MediaItem> { it.views == null }
    .thenByDescending { it.views ?: Long.MIN_VALUE }

private val metricSorts = mapOf(
    FeedSort.VIEWS to viewsComparator,
    // Windowed sorts rely on the site's own period filter; locally we can only rank by views.
    FeedSort.VIEWS_TODAY to viewsComparator,
    FeedSort.VIEWS_WEEK to viewsComparator,
    FeedSort.VIEWS_MONTH to viewsComparator,
    FeedSort.LIKES to compareBy<MediaItem> { it.likes == null }
        .thenByDescending { it.likes ?: Long.MIN_VALUE }
        .thenBy { it.rating == null }
        .thenByDescending { it.rating ?: Float.NEGATIVE_INFINITY },
    FeedSort.RATING to compareBy<MediaItem> { it.rating == null }
        .thenByDescending { it.rating ?: Float.NEGATIVE_INFINITY }
        .thenBy { it.likes == null }
        .thenByDescending { it.likes ?: Long.MIN_VALUE },
    FeedSort.DURATION to compareBy<MediaItem> { it.durationSeconds == null }
        .thenByDescending { it.durationSeconds ?: Int.MIN_VALUE }
        .thenBy { it.pageCount == null }
        .thenByDescending { it.pageCount ?: Int.MIN_VALUE },
    FeedSort.POPULAR to compareBy<MediaItem> { it.views == null && it.likes == null && it.rating == null }
        .thenByDescending { it.views ?: Long.MIN_VALUE }
        .thenByDescending { it.likes ?: Long.MIN_VALUE }
        .thenByDescending { it.rating ?: Float.NEGATIVE_INFINITY },
)

internal fun sortMediaItemsClientSide(items: List<MediaItem>, sort: FeedSort): List<MediaItem> {
    if (items.size <= 1) return items
    if (sort !in metricSorts && sort != FeedSort.NEWEST && sort != FeedSort.OLDEST) return items
    RustParsers.request(16, {
        text(sort.name)
        int(items.size)
        items.forEach { item ->
            when (sort) {
                FeedSort.NEWEST, FeedSort.OLDEST -> text(item.dateLabel.orEmpty())
                FeedSort.DURATION -> {
                    metric(item.durationSeconds?.toLong())
                    metric(item.pageCount?.toLong())
                }
                FeedSort.POPULAR, FeedSort.RATING, FeedSort.LIKES -> {
                    metric(item.views)
                    metric(item.likes)
                    metric(item.rating?.toBits()?.toLong())
                }
                else -> metric(item.views)
            }
        }
    }) {
        val order = indices(items.size)
        require(order.size == items.size)
        order.map(items::get)
    }?.let { return it }
    return when (sort) {
        FeedSort.NEWEST -> sortByDate(items, newestFirst = true)
        FeedSort.OLDEST -> sortByDate(items, newestFirst = false)
        else -> metricSorts[sort]?.let(items::sortedWith) ?: items
    }
}

private fun RustParsers.Packet.metric(value: Long?) {
    int(if (value == null) 0 else 1)
    if (value != null) long(value)
}

private fun sortByDate(items: List<MediaItem>, newestFirst: Boolean): List<MediaItem> {
    val keyed = items.map { it to parseDateSortKey(it.dateLabel) }
    if (keyed.none { it.second != null }) return if (newestFirst) items else items.asReversed()
    val ordered = if (newestFirst) {
        keyed.sortedWith(compareBy<Pair<MediaItem, Long?>> { it.second == null }.thenByDescending { it.second })
    } else {
        // Oldest preserves the existing reverse-input order for items with the same date.
        keyed.asReversed().sortedWith(compareBy<Pair<MediaItem, Long?>> { it.second == null }.thenBy { it.second })
    }
    return ordered.map { it.first }
}
