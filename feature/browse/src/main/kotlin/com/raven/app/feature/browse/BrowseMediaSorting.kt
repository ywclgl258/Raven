package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem

private val clientSorts = setOf(
    FeedSort.NEWEST, FeedSort.OLDEST, FeedSort.DURATION,
    FeedSort.POPULAR, FeedSort.RATING, FeedSort.LIKES,
    FeedSort.VIEWS, FeedSort.VIEWS_TODAY, FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH,
)

internal fun sortMediaItemsClientSide(items: List<MediaItem>, sort: FeedSort): List<MediaItem> {
    if (items.size <= 1) return items
    if (sort !in clientSorts) return items
    return checkNotNull(RustParsers.request(16, {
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
    }) { "Rust media sorting (op 16) unavailable" }
}

private fun RustParsers.Packet.metric(value: Long?) {
    int(if (value == null) 0 else 1)
    if (value != null) long(value)
}
