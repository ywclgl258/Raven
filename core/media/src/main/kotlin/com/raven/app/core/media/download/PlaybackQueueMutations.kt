package com.raven.app.core.media.download

import com.raven.app.core.model.MediaItem

/** Pure queue reorder/remove mutations shared with [PlaybackQueueStore]'s locked methods. */
internal data class PlaybackQueueRemoval(val items: List<MediaItem>, val currentIndex: Int)

internal fun PlaybackQueueSession.reordered(from: Int, to: Int): PlaybackQueueSession? {
    if (from !in items.indices || to !in items.indices) return null
    if (from == to) return this
    val reorderedItems = items.toMutableList().apply { add(to, removeAt(from)) }
    return copy(items = reorderedItems, currentIndex = remapQueueIndexAfterMove(currentIndex, from, to))
}

internal fun PlaybackQueueSession.removedAt(index: Int): PlaybackQueueRemoval? {
    if (index !in items.indices) return null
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
