package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem

internal data class MergedFeedPage(
    val items: List<MediaItem>,
    val hasMore: Boolean,
    val emptyPageHasNext: Boolean,
)

internal fun mergeFeedPage(
    existing: List<MediaItem>,
    page: FeedPage,
    requestedPage: Int,
    cursor: String?,
): MergedFeedPage {
    val cursorChanged = page.nextCursor != null && page.nextCursor != cursor
    nativeMergeFeedPage(existing, page, requestedPage, cursorChanged)?.let { return it }
    val merged = mergeUniqueMediaItems(existing, page.items)
    val emptyNext = page.items.isEmpty() && page.nextPage?.let { it > requestedPage } == true
    val progressed = merged.size > existing.size || emptyNext || cursorChanged
    return MergedFeedPage(merged, page.hasMore && progressed, emptyNext)
}

internal fun nativeMergeFeedPage(
    existing: List<MediaItem>,
    page: FeedPage,
    requestedPage: Int,
    cursorChanged: Boolean,
): MergedFeedPage? = RustParsers.request(28, {
    int(requestedPage)
    int(page.nextPage ?: requestedPage)
    flag(page.hasMore)
    flag(cursorChanged)
    int(existing.size)
    existing.forEach { text(it.browseKey) }
    int(page.items.size)
    page.items.forEach { text(it.browseKey) }
}) {
    val hasMore = flag()
    val emptyNext = flag()
    require(!hasMore || page.hasMore)
    require(!emptyNext || page.items.isEmpty())
    val added = indices(page.items.size)
    val merged = if (added.isEmpty()) existing else buildList(existing.size + added.size) {
        addAll(existing)
        added.forEachIndexed { position, index ->
            require(position == 0 || index > added[position - 1])
            add(page.items[index])
        }
    }
    MergedFeedPage(merged, hasMore, emptyNext)
}

/** Arrival order also names cards that date filters or a changed auth epoch have since hidden. */
internal fun nativeVisibleSearchOrder(items: List<MediaItem>, order: List<String>): List<MediaItem>? =
    RustParsers.request(27, {
        int(items.size)
        items.forEach { text(it.browseKey) }
        strings(order)
    }) {
        val size = count(Int.SIZE_BYTES)
        require(size <= order.size)
        List(size) { items[int().also { require(it in items.indices) }] }
    }
