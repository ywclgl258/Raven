package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem

/**
 * Selects the chapters to enqueue for "download next N": everything strictly after the current
 * chapter, capped at [limit]. Unknown current chapters fall back to the list start.
 */
internal fun selectChapterBatch(
    chapters: List<MediaItem>,
    currentChapterId: String,
    limit: Int = 5,
): List<MediaItem> {
    if (chapters.isEmpty() || limit <= 0) return emptyList()
    val index = chapters.indexOfFirst { it.id == currentChapterId }
    val start = if (index >= 0) index + 1 else 0
    return chapters.drop(start).take(limit)
}
