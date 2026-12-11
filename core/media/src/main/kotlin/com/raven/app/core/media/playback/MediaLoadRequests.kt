package com.raven.app.core.media.playback

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream

/** 在线媒体加载请求。 */
data class OnlineMediaRequest(
    val siteId: SiteId,
    val mediaId: String,
    val sourceUrl: String,
    val streams: List<VideoStream>,
    val preferredQuality: String,
    val startPositionMs: Long = 0L,
    val autoPlay: Boolean = true,
    val streamCacheEnabled: Boolean = false,
    val seekCacheEnabled: Boolean = true,
    val bandwidthKbps: Int? = null,
    val title: String = "",
    val artworkUrl: String = "",
)

/** 离线媒体加载请求。 */
data class OfflineMediaRequest(
    val siteId: SiteId,
    val mediaId: String,
    val sourceUrl: String,
    val cacheKey: String,
    val sourceRoot: String = "",
    val qualityLabel: String = "",
    val startPositionMs: Long = 0L,
    val autoPlay: Boolean = true,
    val title: String = "",
    val artworkUrl: String = "",
    val hlsUri: String? = null,
)
