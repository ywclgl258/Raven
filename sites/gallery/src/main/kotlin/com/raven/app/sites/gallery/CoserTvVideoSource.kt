package com.raven.app.sites.gallery

import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.VideoSource

/**
 * Native [VideoSource] for Coser.tv posts, resolving embedded Streamtape pages into direct
 * HTTP Range-compatible MP4 streams while exposing multi-part clips and related videos.
 */
internal class CoserTvVideoSource(
    private val http: HttpClientAdapter,
    private val descriptor: SiteDescriptor,
) : VideoSource {
    private val id = descriptor.id

    override suspend fun loadVideoDetail(url: String): VideoDetail {
        val postId = CoserTvParsers.postId(url, descriptor)
            ?: throw SiteException.ParseError("无法识别 Coser.tv 视频地址", id)
        val canonical = "${CoserTvParsers.BASE_URL}/post/$postId/"
        val requestedIndex = CoserTvParsers.videoFragmentIndex(url)

        val (doc, _) = fetchGalleryDocument(http, descriptor, canonical)
        val data = CoserTvParsers.parseDetail(doc, descriptor)
        if (data.videos.isEmpty()) {
            throw SiteException.ParseError("该帖子未包含可播放的视频内容", id)
        }
        val selected = requestedIndex?.let { idx -> data.videos.getOrNull(idx - 1) } ?: data.videos.first()
        val embedHtml = fetchEmbedHtml(selected.embedUrl, referer = canonical)
        val streamUrl = StreamtapeExtractor.extractVideoUrl(embedHtml)
            ?: throw SiteException.ParseError("未能从 Streamtape 提取视频播放地址", id)

        val stream = VideoStream(
            quality = "原画",
            label = if (data.videos.size > 1) "${selected.label} · 原画" else "原画",
            url = streamUrl,
            isHls = false,
            mimeTypeHint = "video/mp4",
            headers = mapOf(
                "Referer" to STREAMTAPE_REFERER,
                "User-Agent" to descriptor.networkProfile.userAgent,
            ),
        )
        val siblingVideos = if (data.videos.size > 1) {
            data.videos.filterNot { it.index == selected.index }.map { choice ->
                MediaItem(
                    siteId = id,
                    id = "$postId#video-${choice.index}",
                    url = "$canonical#video-${choice.index}",
                    kind = MediaKind.VIDEO,
                    title = "${choice.label} · ${data.title}",
                    coverUrl = choice.thumbUrl.ifBlank { data.coverUrl },
                    durationSeconds = choice.durationSeconds,
                    tags = data.tags,
                )
            }
        } else {
            emptyList()
        }
        val cover = selected.thumbUrl.ifBlank {
            StreamtapeExtractor.extractPosterUrl(embedHtml).orEmpty()
        }.ifBlank { data.coverUrl }

        return VideoDetail(
            item = MediaItem(
                siteId = id,
                id = if (selected.index > 1) "$postId#video-${selected.index}" else postId,
                url = if (selected.index > 1) "$canonical#video-${selected.index}" else canonical,
                kind = MediaKind.VIDEO,
                title = if (data.videos.size > 1) "${data.title} · ${selected.label}" else data.title,
                coverUrl = cover,
                durationSeconds = selected.durationSeconds,
                tags = data.tags,
            ),
            description = buildDescription(data),
            streams = listOf(stream),
            externalPlayers = data.videos.map {
                ExternalPlayerLink(label = it.label, url = it.embedUrl, provider = "Streamtape")
            },
            tags = data.tags,
            related = (siblingVideos + data.related.filterNot { it.id == postId }).distinctBy { it.id },
        )
    }

    private fun buildDescription(data: CoserTvDetailData): String = buildString {
        append(data.title)
        if (data.videos.size > 1) append("\n共 ${data.videos.size} 段视频，可在下方「相关推荐」切换分段。")
        if (!data.previewOnly && data.images.isNotEmpty()) append("\n本帖另附 ${data.images.size} 张剧照/写真。")
    }

    private suspend fun fetchEmbedHtml(embedUrl: String, referer: String): String {
        val response = http.getText(
            url = embedUrl,
            siteId = id,
            kind = SiteRequestKind.PAGE,
            headers = mapOf("Referer" to referer),
            allowCache = false,
        )
        val body = response.bodyText()
        val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
        return when (response.code) {
            in 200..299 -> {
                if (challenged) {
                    throw SiteException.Forbidden(isChallenge = true, message = "Streamtape 触发浏览器验证，请稍后重试", siteId = id)
                }
                body
            }
            404 -> throw SiteException.NotFound("Streamtape 视频已失效或不存在 (HTTP 404)", id)
            429 -> throw SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "Streamtape 请求过于频繁，请稍后重试 (HTTP 429)",
                siteId = id,
            )
            403 -> throw SiteException.Forbidden(
                isChallenge = challenged,
                message = if (challenged) "Streamtape 触发验证挑战 (HTTP 403)" else "Streamtape 拒绝访问 (HTTP 403)",
                siteId = id,
            )
            else -> throw SiteException.Network("Streamtape 视频源请求失败 (HTTP ${response.code})", id)
        }
    }

    companion object {
        internal const val STREAMTAPE_REFERER = "https://streamtape.com/"
    }
}
