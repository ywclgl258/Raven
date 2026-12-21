package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem

/** Pure queue reorder/remove mutations shared with [PlaybackQueueStore]'s locked methods. */
internal data class PlaybackQueueRemoval(val items: List<MediaItem>, val currentIndex: Int)

internal fun List<MediaItem>.uniqueQueueItems(): List<MediaItem> {
    val entries = this
    return RustParsers.request(701, {
        int(entries.size)
        entries.forEach { text(it.compositeKey) }
    }) {
        val keep = indices(entries.size)
        require((1 until keep.size).all { keep[it - 1] < keep[it] })
        keep.map(entries::get)
    } ?: entries.distinctBy { it.compositeKey }
}

private fun PlaybackQueueSession.nativeEdit(from: Int, to: Int): PlaybackQueueRemoval? =
    RustParsers.request(702, {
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
    }

internal fun PlaybackQueueSession.reordered(from: Int, to: Int): PlaybackQueueSession? {
    if (from !in items.indices || to !in items.indices) return null
    if (from == to) return this
    nativeEdit(from, to)?.let { return copy(items = it.items, currentIndex = it.currentIndex) }
    val reorderedItems = items.toMutableList().apply { add(to, removeAt(from)) }
    return copy(items = reorderedItems, currentIndex = remapQueueIndexAfterMove(currentIndex, from, to))
}

internal fun PlaybackQueueSession.removedAt(index: Int): PlaybackQueueRemoval? {
    if (index !in items.indices) return null
    nativeEdit(index, -1)?.let { return it }
    val remaining = items.toMutableList().apply { removeAt(index) }
    val newIndex = when {
        index < currentIndex -> currentIndex - 1
        index == currentIndex -> currentIndex.coerceAtMost(remaining.lastIndex)
        else -> currentIndex
    }
    return PlaybackQueueRemoval(remaining, newIndex)
}

internal fun remapQueueIndexAfterMove(currentIndex: Int, from: Int, to: Int): Int = when {
    currentIndex == from -> to
    from < currentIndex && to >= currentIndex -> currentIndex - 1
    from > currentIndex && to <= currentIndex -> currentIndex + 1
    else -> currentIndex
}
