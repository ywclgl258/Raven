package com.raven.app.feature.browse

import com.raven.app.core.common.NativeScheduling
import com.raven.app.core.model.FeedPage
import java.io.Closeable

internal typealias PageEpochs = NativeScheduling.Epochs

/** Scoped to one first-page or append operation, including its skipped pages. */
internal class NativePageWindow(
    currentPage: Int,
    nextPage: Int?,
    epochs: PageEpochs,
    cursor: String?,
    maxSkips: Int = MAX_AUTO_SKIP_FILTERED_PAGES,
) : Closeable {
    private val initial = NativeScheduling.beginScoped(epochs, currentPage, nextPage, maxSkips, cursor?.forWire())
    private var ticket = initial.ticket

    var requestedPage: Int = initial.requested
        private set
    var requestedCursor: String? = cursor
        private set

    fun accept(
        page: FeedPage,
        merged: MergedFeedPage,
        progressed: Boolean,
        filtered: Boolean,
        current: PageEpochs,
    ): NativeScheduling.PageStep {
        val result = NativeScheduling.acceptScoped(
            initial.handle, current, requestedPage, ticket, page.nextPage, merged.hasMore, filtered,
            page.nextCursor?.forWire(), progressed,
        )
        if (result.continuing) {
            ticket = result.ticket
            requestedPage = result.page
            // A large cursor or a saturated native cursor budget stays with the host.
            requestedCursor = result.cursor ?: page.nextCursor
        }
        return result
    }

    // The host already checks equality in mergeFeedPage. Preserve opaque plugin
    // strings verbatim when they exceed the frame budget or contain invalid UTF-16.
    private fun String.forWire(): String? = takeIf {
        length <= 262_144 && indices.none { index ->
            val c = this[index]
            (c.isHighSurrogate() && getOrNull(index + 1)?.isLowSurrogate() != true) ||
                (c.isLowSurrogate() && getOrNull(index - 1)?.isHighSurrogate() != true)
        }
    }

    override fun close() {
        requestedCursor = null
        check(NativeScheduling.close(initial.handle)) { "Page window already closed" }
    }
}
