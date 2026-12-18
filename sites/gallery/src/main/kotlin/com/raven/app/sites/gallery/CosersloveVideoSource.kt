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
    override val publicIndex = sitemap.index

    private suspend fun resolve(url: String): CosersloveVideoSitemap.VideoWork {
        val id = CosersloveParsers.videoId(url)
        if (id != null) return sitemap.loadVideos().firstOrNull { it.item.id == id }
            ?: throw SiteException.NotFound("该视频未出现在 CosersLove 视频清单中", SiteId.RETIRED_COSERSLOVE)
        if (!CosersloveParsers.isPlaylist(url)) throw invalidAddress()
        val works = sitemap.loadVideos()
        val exact = works.filter { it.streamUrl == url }
        if (exact.isNotEmpty()) return exact.singleOrNull() ?: throw invalidAddress()
        // Only the historical card format may use a changed token. Confirm the ID in the new mapping.
        val legacy = CosersloveParsers.legacyStreamId(url) ?: throw invalidAddress()
        return works.singleOrNull { CosersloveParsers.legacyStreamId(it.streamUrl) == legacy }
            ?.takeIf { it.item.id == legacy } ?: throw invalidAddress()
    }

    private fun invalidAddress() = SiteException.ParseError("无法唯一识别 CosersLove 视频地址", SiteId.RETIRED_COSERSLOVE)

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val work = resolve(url)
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
