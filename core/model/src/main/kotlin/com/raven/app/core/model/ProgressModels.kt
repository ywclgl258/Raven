package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class WatchProgress(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val completed: Boolean = false,
    val quality: String? = null,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
    val progressFraction: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

@Serializable
data class ReadingProgress(
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val kind: MediaKind = MediaKind.COMIC,
    val currentPage: Int,
    val totalPages: Int,
    val scrollOffsetPx: Int = 0,
    val updatedAt: Long,
    val completed: Boolean = false,
    val seriesId: String? = null,
    val seriesTitle: String? = null,
    val seriesUrl: String? = null,
) {
    val compositeKey: String get() = "${siteId.value}:$mediaId"
    val progressFraction: Float
        get() = if (totalPages <= 0) 0f else (currentPage.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
}

/**
 * Stable grouping key for chapter-level reading history: the explicit series id when present,
 * else the legacy `seriesId:chapterId` prefix encoded in [ReadingProgress.mediaId], else the
 * media id itself. Never derives an identity from URLs.
 */
val ReadingProgress.workId: String
    get() = readingWorkId(seriesId, mediaId, kind)

internal fun readingWorkId(seriesId: String?, mediaId: String, kind: MediaKind): String {
    seriesId?.takeIf(String::isNotBlank)?.let { return it }
    if (!kind.isSerialComic) return mediaId
    return mediaId.substringBefore(':').ifBlank { mediaId }
}

/**
 * True when this item is one chapter of a serial comic rather than the work itself. Chapter entries
 * are readable content, so list taps should open the reader instead of a chapter-scoped detail page.
 */
fun MediaItem.isSerialChapter(): Boolean {
    if (!kind.isSerialComic) return false
    val workId = extra["comicId"]?.trim()?.takeIf(String::isNotBlank)
        ?: extra["seriesId"]?.trim()?.takeIf(String::isNotBlank)
        ?: return false
    return workId != id
}
