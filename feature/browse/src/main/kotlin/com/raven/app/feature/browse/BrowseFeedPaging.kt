package com.raven.app.feature.browse

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal suspend fun BlockedTermsRepository.feedBlockedTerms(
    siteId: SiteId,
    enabled: Boolean,
    io: CoroutineDispatcher,
): List<String> = if (enabled) {
    withContext(io) {
        try {
            observeEffectiveTermsBySite(siteId).first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RavenLog.w("BrowseFeed", "Blocked terms unavailable (${failure.javaClass.simpleName})")
            emptyList()
        }
    }
} else {
    emptyList()
}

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
        beforeCommit: suspend (List<MediaItem>) -> Unit = {},
        fetch: suspend (Int, String?) -> FeedPage,
    ): FeedPage {
        val requestedPage = nextPage ?: (page + 1)
        val result = fetch(requestedPage, cursor)
        val merged = mergeUniqueMediaItems(items, result.items)
        val progressed = (allowEmptyBaseline && items.isEmpty()) || merged.size > items.size ||
            (result.nextCursor != null && result.nextCursor != cursor)
        beforeCommit(merged)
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
        isVisible: suspend (List<MediaItem>) -> Boolean,
    ) {
        repeat(MAX_AUTO_SKIP_FILTERED_PAGES + 1) {
            advance(allowEmptyBaseline = true, fetch = fetch)
            val visible = isVisible(items)
            if (items.isEmpty() || visible || !hasMore) return
        }
    }

    suspend fun skipHiddenHomePages(
        fetch: suspend (Int, String?) -> FeedPage,
        isVisible: suspend (List<MediaItem>) -> Boolean,
    ) {
        repeat(MAX_AUTO_SKIP_FILTERED_PAGES) {
            if (items.isEmpty() || !hasMore || isVisible(items)) return
            advance(allowEmptyBaseline = false, fetch = fetch)
        }
    }

    suspend fun append(
        fetch: suspend (Int, String?) -> FeedPage,
        countVisible: suspend (List<MediaItem>, List<MediaItem>?) -> Pair<Int, Int>,
    ) {
        var initialCount: Int? = null
        repeat(MAX_AUTO_SKIP_FILTERED_PAGES + 1) {
            val baseline = items.takeIf { initialCount == null }
            var didGainVisibleItems = false
            val result = advance(
                allowEmptyBaseline = false,
                fetch = fetch,
                beforeCommit = { merged ->
                    val (before, after) = countVisible(merged, baseline)
                    val startingCount = initialCount ?: before
                    initialCount = startingCount
                    didGainVisibleItems = after > startingCount
                },
            )
            if (result.items.isEmpty() || didGainVisibleItems || !hasMore) return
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
