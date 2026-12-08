package com.raven.app.feature.player

/**
 * Pure queue-order policy shared by [PlayerQueueController] (advance) and the UI projection
 * (`buildPlayerQueueUiState`), so the ended overlay and auto-continue countdown always agree
 * with what "next" really means under the active repeat/shuffle settings.
 */
internal fun canAdvanceQueue(
    currentIndex: Int,
    itemCount: Int,
    repeatMode: QueueRepeatMode,
    shuffle: Boolean,
): Boolean = when {
    repeatMode == QueueRepeatMode.ONE -> false
    shuffle && itemCount > 1 -> true
    currentIndex + 1 < itemCount -> true
    repeatMode == QueueRepeatMode.ALL && itemCount > 1 -> true
    else -> false
}

/** Resolves the next queue index, honoring repeat-all wrap-around and shuffle selection. */
internal fun resolveQueueAdvanceIndex(
    currentIndex: Int,
    itemCount: Int,
    repeatMode: QueueRepeatMode,
    shuffle: Boolean,
    randomIndex: (Int) -> Int,
): Int? = when {
    itemCount <= 0 -> null
    repeatMode == QueueRepeatMode.ONE -> null
    shuffle && itemCount > 1 -> {
        // Pick among the other `itemCount - 1` entries, then skip past the current index.
        val offset = randomIndex(itemCount - 1).coerceIn(0, itemCount - 2)
        if (offset >= currentIndex) offset + 1 else offset
    }
    currentIndex + 1 < itemCount -> currentIndex + 1
    repeatMode == QueueRepeatMode.ALL && itemCount > 1 -> 0
    else -> null
}
