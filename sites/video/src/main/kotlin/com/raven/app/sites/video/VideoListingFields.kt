package com.raven.app.sites.video

import org.jsoup.nodes.Element

/** Listing labels describe what the page advertises, never override the playable stream's quality. */
internal fun Element.videoLabels(
    extras: MutableMap<String, String>.() -> Unit = {},
): Map<String, String> = buildMap {
    val height = VideoSiteSupport.parseStreamHeight(this@videoLabels.listingQualityLabel())
    if (height > 0) put("filter.标注画质", "${height}p")
    extras()
}

internal fun Element.listingQualityLabel(): String {
    val quality = selectFirst("[data-quality], .video-quality, .quality, .resolution")
    return quality?.attr("data-quality").orEmpty().ifBlank { quality?.text().orEmpty() }
}

internal fun Element.listingDurationLabel(): String {
    val duration = selectFirst("[itemprop=duration], .video-item-duration, .duration, .time") ?: return ""
    return duration.attr("content").ifBlank { duration.attr("datetime") }.ifBlank { duration.text() }
}

internal fun Element.listingDuration(): Int? = VideoSiteSupport.parseDurationSeconds(listingDurationLabel())

internal fun MutableMap<String, String>.putVideoBadge(badge: String) {
    put("badge", badge)
    put("filter.标记", badge)
}
