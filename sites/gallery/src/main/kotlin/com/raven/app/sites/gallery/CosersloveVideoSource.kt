package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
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
    plugin: CosersloveSitePlugin,
    sitemap: CosersloveVideoSitemap,
): VideoSource = object : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val videoId = CosersloveParsers.videoId(url)
            ?: throw SiteException.ParseError("无法识别 CosersLove 视频地址", SiteId.COSERSLOVE)
        val videos = try {
            sitemap.loadVideos()
        } catch (error: SiteException.Network) {
            throw SiteException.Network("CosersLove 视频清单不可用(" + error.message + ")", SiteId.COSERSLOVE)
        }
        val work = videos.works.firstOrNull { it.id == videoId }
            ?: throw SiteException.NotFound("该视频未出现在 CosersLove 视频清单中", SiteId.COSERSLOVE)
        val item = MediaItem(
            siteId = SiteId.COSERSLOVE,
            id = work.id,
            url = work.streamUrl,
            kind = MediaKind.VIDEO,
            title = work.title,
            coverUrl = work.thumbnail,
        )
        return VideoDetail(
            item = item,
            description = work.title,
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
