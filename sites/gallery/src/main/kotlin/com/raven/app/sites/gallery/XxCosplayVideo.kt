package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.ResolvedLink

/**
 * Video-source resolution for XXCosplay works that embed inline CDN clips.
 *
 * Feed cards whose video counter is the only content become [ResolvedLink.Video] works with a
 * #video-N fragment; mixed albums stay photo works but still expose the same clips through
 * GalleryDetail.embeddedVideos. Both paths land here.
 */
internal suspend fun XxCosplaySitePlugin.resolveXxCosplayVideo(rawUrl: String): VideoDetail {
    val siteId = SiteId.XXCOSPLAY
    val albumUrl = XxCosplayRoutes.canonicalize(rawUrl)?.substringBefore('#')
        ?: throw SiteException.ParseError("无法识别 XXCosplay 视频地址", siteId)
    val album = XxCosplayRoutes.resolve(albumUrl) as? ResolvedLink.Gallery
        ?: throw SiteException.ParseError("无法识别 XXCosplay 作品地址", siteId)
    val (document, _) = fetchDocument(album.canonicalUrl)
    val clips = XxCosplayParser.videoClips(document)
    if (clips.isEmpty()) {
        throw SiteException.ParseError("该作品未包含可播放的视频", siteId)
    }
    val index = XxCosplayRoutes.videoIndex(rawUrl) ?: 1
    val clip = clips.getOrNull(index - 1) ?: throw SiteException.NotFound("未找到指定的作品视频", siteId)
    val gallery = XxCosplayParser.detail(document, album)
    val item = gallery.embeddedVideos.getOrNull(index - 1)
        ?: throw SiteException.NotFound("未找到指定的作品视频", siteId)
    return VideoDetail(
        item = item,
        description = gallery.description.ifBlank { "XXCosplay 作品内嵌视频。" },
        streams = listOf(clip.toStream()),
        tags = gallery.tags,
        authors = gallery.authors,
        characters = gallery.characters,
        categories = gallery.categories,
        related = gallery.embeddedVideos.filter { it.id != item.id },
    )
}

private fun XxVideoClip.toStream(): VideoStream {
    val isHls = src.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
    val quality = if (isHls) "HLS" else "源画质"
    return VideoStream(
        quality = quality,
        label = quality,
        url = src,
        isHls = isHls,
        mimeTypeHint = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
        headers = mapOf("Referer" to XxCosplayRoutes.ORIGIN + "/"),
    )
}
