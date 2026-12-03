package com.raven.app.feature.browse

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/** Tracks progress so a failed append can still publish pages that were already fetched. */
internal class BrowseFeedPaging(
    items: List<MediaItem>,
    page: Int,
    nextPage: Int?,
    cursor: String?,
    hasMore: Boolean,
) {
    var items = items
        private set
    var page = page
        private set
    var nextPage = nextPage
        private set
    var cursor = cursor
        private set
    var hasMore = hasMore
        private set
    var title: String? = null
        private set

    private suspend fun advance(
        allowEmptyBaseline: Boolean,
        fetch: suspend (Int, String?) -> FeedPage,
    ): FeedPage {
        val requestedPage = nextPage ?: (page + 1)
        val result = fetch(requestedPage, cursor)
        val merged = mergeUniqueMediaItems(items, result.items)
        val progressed = (allowEmptyBaseline && items.isEmpty()) || merged.size > items.size ||
            (result.nextCursor != null && result.nextCursor != cursor)
        items = merged
        page = requestedPage
        nextPage = result.nextPage
        cursor = result.nextCursor
        hasMore = result.hasMore && progressed
        if (title == null) title = result.title
        return result
    }

    suspend fun loadFirstVisible(
        fetch: suspend (Int, String?) -> FeedPage,
        isVisible: (List<MediaItem>) -> Boolean = { it.isNotEmpty() },
    ) {
        repeat(MAX_AUTO_SKIP_FILTERED_PAGES + 1) {
            advance(allowEmptyBaseline = true, fetch = fetch)
            if (items.isEmpty() || !hasMore || isVisible(items)) return
        }
    }

    suspend fun append(
        fetch: suspend (Int, String?) -> FeedPage,
        countVisible: (List<MediaItem>) -> Int = { it.size },
    ) {
        val initialCount = countVisible(items)
        repeat(MAX_AUTO_SKIP_FILTERED_PAGES + 1) {
            val result = advance(allowEmptyBaseline = false, fetch = fetch)
            if (result.items.isEmpty() || !hasMore || countVisible(items) > initialCount) return
        }
    }
}

/** The retained loader caches results, but its automatic requests belong to the active feed subscription. */
internal fun <T, K> Flow<T>.observeFeedRequests(keys: Flow<K>, load: (K) -> Unit, stop: () -> Unit): Flow<T> = flow {
    coroutineScope {
        val observer = launch { keys.collect { load(it) } }
        try {
            this@observeFeedRequests.collect { emit(it) }
        } finally {
            observer.cancel()
            stop()
        }
    }
}
