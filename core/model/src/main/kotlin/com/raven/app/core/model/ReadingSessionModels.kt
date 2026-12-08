package com.raven.app.core.model

import kotlinx.serialization.Serializable

/** Kinds recorded on [ReadingSession] rows; stored as their `name` in `reading_sessions.media_kind`. */
object ReadingSessionKind {
    const val COMIC: String = "COMIC"
    const val SERIAL_COMIC: String = "SERIAL_COMIC"
    const val NOVEL: String = "NOVEL"
}

/** One foreground reading interval for a work (chapter granularity lives in reading progress). */
@Serializable
data class ReadingSession(
    val siteId: SiteId,
    val mediaId: String,
    val mediaKind: String,
    val mediaTitle: String = "",
    val startedAt: Long,
    val durationMs: Long,
    val pagesRead: Int = 0,
) {
    companion object {
        const val MAX_TITLE_LENGTH: Int = 512
    }
}

/** Aggregated reading time for one `(siteId, mediaId)` within [ReadingSessionRepository.topBooks]. */
@Serializable
data class ReadingTimeStat(
    val siteId: SiteId,
    val mediaId: String,
    val mediaTitle: String,
    val totalDurationMs: Long,
)
