package com.raven.app.sites.video

import org.jsoup.nodes.Element

/** Listing labels describe what the page advertises, never override the playable stream's quality. */
internal fun Element.videoLabels(
    extras: MutableMap<String, String>.() -> Unit = {},
): Map<String, String> = buildMap {
    val quality = this@videoLabels.selectFirst("[data-quality], .video-quality, .quality, .resolution")
    val label = quality?.attr("data-quality").orEmpty().ifBlank { quality?.text().orEmpty() }
    val height = VideoSiteSupport.parseStreamHeight(label)
    if (height > 0) put("filter.标注画质", "${height}p")
    extras()
}

internal fun Element.listingDuration(): Int? {
    val duration = selectFirst("[itemprop=duration], .video-item-duration, .duration, .time") ?: return null
    val raw = duration.attr("content").ifBlank { duration.attr("datetime") }.ifBlank { duration.text() }
    return VideoSiteSupport.parseDurationSeconds(raw)
}

internal fun MutableMap<String, String>.putVideoBadge(badge: String) {
    put("badge", badge)
    put("filter.标记", badge)
}
