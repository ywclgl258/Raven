package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.VideoSource

/**
 * Video playback for CosersLove works.
 *
 * The challenge-gated `/video/{uuid}` page is never fetched: the challenge-free `videos.xml`
 * sitemap already carries every work's HLS master playlist (`<video:content_loc>` on
 * `img.coserslove.com`, verified 200 with no `cf_clearance`), so playback resolves from the
 * sitemap alone. When a work is missing from the sitemap the page is the only remaining source,
 * and it still needs the user's browser verification.
 */
internal fun cosersloveVideoSource(
    sitemap: CosersloveVideoSitemap,
): VideoSource = object : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail {
        // A saved HLS URL identifies an old card only. Never play the caller's URL.
        val videoId = CosersloveParsers.videoId(url) ?: CosersloveParsers.streamId(url)
            ?: throw SiteException.ParseError("无法识别 CosersLove 视频地址", SiteId.COSERSLOVE)
        val work = sitemap.loadVideos().firstOrNull { it.item.id == videoId }
            ?: throw SiteException.NotFound("该视频未出现在 CosersLove 视频清单中", SiteId.COSERSLOVE)
        return VideoDetail(
            item = work.item,
            description = work.item.title,
            streams = listOf(
                VideoStream(
                    quality = "HLS",
                    label = "HLS 720p",
                    url = work.streamUrl,
                    isHls = true,
                    mimeTypeHint = "application/vnd.apple.mpegurl",
                ),
            ),
            downloadStreams = emptyList(),
        )
    }
}
