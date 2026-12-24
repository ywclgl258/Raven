package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem

/** Pure queue reorder/remove mutations shared with [PlaybackQueueStore]'s locked methods. */
internal data class PlaybackQueueRemoval(val items: List<MediaItem>, val currentIndex: Int)

internal fun List<MediaItem>.uniqueQueueItems(): List<MediaItem> {
    if (size < 2) return toList()
    // The 50,000-item limit applies after deduplication. Even 38-byte keys
    // plus their four-byte lengths already exceed the 2 MiB packet budget.
    val entries = if (this is RandomAccess) this else toList()
    return RustParsers.request(701, {
        int(entries.size)
        entries.forEach { text(it.compositeKey) }
    }) {
        val keep = indices(entries.size)
        require((1 until keep.size).all { keep[it - 1] < keep[it] })
        keep.map(entries::get)
    } ?: entries.distinctBy { it.compositeKey }
}

private fun PlaybackQueueSession.nativeEdit(from: Int, to: Int): PlaybackQueueRemoval =
    checkNotNull(RustParsers.request(702, {
        int(items.size)
        int(currentIndex)
        int(from)
        int(to)
    }) {
        val index = int()
        val order = indices(items.size)
        require(order.size == items.size - if (to < 0) 1 else 0)
        require(if (order.isEmpty()) index == -1 else index in order.indices)
        val seen = BooleanArray(items.size)
        val reordered = order.map { pos ->
            require(!seen[pos] && (to >= 0 || pos != from))
            seen[pos] = true
            items[pos]
        }
        PlaybackQueueRemoval(reordered, index)
    }) { "Rust playback queue edit (op 702) unavailable" }

internal fun PlaybackQueueSession.reordered(from: Int, to: Int): PlaybackQueueSession? {
    if (from !in items.indices || to !in items.indices) return null
    if (from == to) return this
    val edit = nativeEdit(from, to)
    return copy(items = edit.items, currentIndex = edit.currentIndex)
}

internal fun PlaybackQueueSession.removedAt(index: Int): PlaybackQueueRemoval? {
    if (index !in items.indices) return null
    return nativeEdit(index, -1)
}
