package com.raven.app.feature.browse

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    /** A response stays local until its request epochs and page number are accepted. */
    suspend fun load(
        epochs: PageEpochs,
        current: () -> PageEpochs,
        fetch: suspend (Int, String?) -> FeedPage?,
        maxSkips: Int = MAX_AUTO_SKIP_FILTERED_PAGES,
        filtered: (FeedPage, MergedFeedPage) -> Boolean,
    ): Boolean {
        NativePageWindow(page, nextPage, epochs, cursor, maxSkips).use { window ->
            while (true) {
                val requested = window.requestedPage
                val previous = window.requestedCursor
                val result = fetch(requested, previous) ?: return false
                currentCoroutineContext().ensureActive()
                val merged = mergeFeedPage(items, result, requested, previous)
                val decision = window.accept(
                    result, merged, merged.items.size > items.size || merged.emptyPageHasNext,
                    merged.hasMore && filtered(result, merged), current(),
                )
                if (!decision.accepted) return false
                items = merged.items
                page = requested
                nextPage = result.nextPage
                cursor = if (decision.continuing) window.requestedCursor else result.nextCursor
                hasMore = decision.more
                if (title == null) title = result.title
                if (!decision.continuing) return true
            }
        }
    }

    suspend fun loadFirstVisible(
        epochs: PageEpochs = UNSCOPED,
        current: () -> PageEpochs = { epochs },
        fetch: suspend (Int, String?) -> FeedPage,
        isVisible: (List<MediaItem>) -> Boolean = { it.isNotEmpty() },
    ) {
        load(epochs, current, fetch) { _, merged ->
            merged.items.isEmpty() || !isVisible(merged.items)
        }
    }

    suspend fun append(
        epochs: PageEpochs = UNSCOPED,
        current: () -> PageEpochs = { epochs },
        fetch: suspend (Int, String?) -> FeedPage,
        countVisible: (List<MediaItem>) -> Int = { it.size },
    ) {
        val initialCount = countVisible(items)
        load(epochs, current, fetch) { _, merged -> countVisible(merged.items) <= initialCount }
    }

    private companion object {
        // Legacy site feeds validate their full feed key at publication.
        val UNSCOPED = PageEpochs(0, 0, 0)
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
