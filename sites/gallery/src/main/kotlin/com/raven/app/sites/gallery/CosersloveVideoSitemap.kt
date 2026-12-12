package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind

/**
 * Free-of-challenge enumeration of every video work on CosersLove via
 * `https://coserslove.com/sitemaps/videos.xml` (5.6 MB, no `cf_clearance` needed).
 *
 * The sitemap mirrors each video three times under `/video/{uuid}`, `/en/video/{uuid}` and
 * `/ja/video/{uuid}`; keeping only exact-origin entries (`/video/`) dedupes it. Entries carry
 * `<video:title>` and `<video:thumbnail_loc>`, which map directly onto a photo card.
 */
internal class CosersloveVideoSitemap(
    private val httpClient: HttpClientAdapter,
) {
    data class VideoWork(
        val id: String,
        val title: String,
        val thumbnail: String,
        /** Direct HLS playlist on the image CDN; needs no challenge to play. */
        val streamUrl: String,
    )

    data class Videos(val items: List<MediaItem>, val works: List<VideoWork>, val sourceUrl: String)

    private var cache: Videos? = null

    suspend fun loadVideos(): Videos {
        cache?.let { return it }
        val response = httpClient.execute(
            SiteHttpRequest(
                url = COSERSLOVE_VIDEOS_SITEMAP_URL,
                siteId = SiteId.COSERSLOVE,
                kind = SiteRequestKind.API,
            ),
        )
        if (!response.isSuccessful) {
            throw SiteException.Network("CosersLove 视频清单下载失败（HTTP " + response.code + "）", SiteId.COSERSLOVE)
        }
        return parse(response).also { cache = it }
    }

    internal fun parse(response: SiteHttpResponse): Videos {
        val body = response.bodyText()
        val works = VIDEO_BLOCK.findAll(body).mapNotNull { match ->
            val id = match.groupValues[1]
            if (!VIDEO_ID.matches(id)) return@mapNotNull null
            val thumb = match.groupValues[2].trim()
            val title = match.groupValues[3].trim().ifBlank { id }
            val stream = match.groupValues[4].trim()
            VideoWork(id = id, title = title, thumbnail = thumb, streamUrl = stream)
        }.toList()
        val items = works.map { work ->
            MediaItem(
                siteId = SiteId.COSERSLOVE,
                id = work.id,
                // The HLS master playlist is challenge-free, so the card carries the playable URL
                // directly; opening it resolves through [com.raven.app.core.sitespi.ResolvedLink.Video].
                url = work.streamUrl.ifBlank { COSERSLOVE_BASE_URL + "/video/" + work.id },
                kind = MediaKind.VIDEO,
                title = work.title,
                coverUrl = work.thumbnail.ifBlank { COSERSLOVE_BASE_URL + "/logo.png" },
            )
        }
        return Videos(items = items, works = works, sourceUrl = COSERSLOVE_VIDEOS_SITEMAP_URL)
    }

    /** Direct HLS playlist for [videoId] from the sitemap, if it was published there. */
    fun streamUrlOf(videos: Videos, videoId: String): String? =
        videos.works.firstOrNull { it.id == videoId }?.streamUrl?.takeIf { it.isNotBlank() }

    /** 24 items per page, matching the site channel's page size; the sitemap holds the full set. */
    fun pageSlice(videos: Videos, page: Int): Pair<List<MediaItem>, Boolean> {
        val safePage = page.coerceAtLeast(1)
        val from = (safePage - 1) * VIDEOS_PER_PAGE
        if (from >= videos.items.size) return emptyList<MediaItem>() to false
        val to = minOf(from + VIDEOS_PER_PAGE, videos.items.size)
        return videos.items.subList(from, to) to (to < videos.items.size)
    }

    private companion object {
        /**
         * Only exact-origin `<loc>` (zh) blocks are matched, so each video appears once.
         * Field order on the site is thumbnail_loc -> title -> description -> content_loc.
         */
        val VIDEO_BLOCK = Regex(
            "<loc>https://coserslove\\.com/video/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})</loc>.*?" +
                "<video:thumbnail_loc>([^<]+)</video:thumbnail_loc>.*?" +
                "<video:title>([^<]+)</video:title>.*?" +
                "<video:content_loc>([^<]+)</video:content_loc>.*?</url>",
            RegexOption.DOT_MATCHES_ALL,
        )
        val VIDEO_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        const val VIDEOS_PER_PAGE = 24
    }
}
