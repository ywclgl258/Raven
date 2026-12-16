package com.raven.app.core.model

/** Episode links travel as validated MediaItems to keep the video plugin wire format compatible. */
object VideoEpisode {
    const val LINE = "episodeLine"
    const val LABEL = "episodeLabel"
    const val BANGUMI_SUBJECT = "bangumiSubjectId"
}

val VideoDetail.hasEpisodes: Boolean
    get() = item.extra.containsKey(VideoEpisode.LINE) && related.isNotEmpty()
