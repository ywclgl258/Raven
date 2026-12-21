package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SiteRequestKind

/** Embedded Cossora HLS video resolution for [CosplayteleSitePlugin]. */

private const val LOG_TAG = "Cosplaytele"

internal suspend fun CosplayteleSitePlugin.resolveEmbeddedVideo(rawUrl: String): VideoDetail {
    // Direct Cossora embed URL support (`https://cossora.stream/embed/<uuid>`)
    val directEmbed = CosplayteleLinkResolver.parseDirectCossoraEmbed(rawUrl)
    if (directEmbed != null) {
        val embedHtml = this.fetchEmbedHtml(directEmbed.embedUrl, referer = COSPLAYTELE_DESCRIPTOR.networkProfile.referer)
        val media = CossoraAesProtocol.parseEmbedHtml(embedHtml, SiteId.COSPLAYTELE)
        val stream = toHlsStream(media.streamUrl, media.qualityLabel)
        return VideoDetail(
            item = MediaItem(
                siteId = SiteId.COSPLAYTELE,
                id = directEmbed.id,
                url = directEmbed.embedUrl,
                kind = MediaKind.VIDEO,
                title = "文章内视频",
                coverUrl = media.posterUrl,
            ),
            description = "Cosplaytele 文章内嵌 Cossora 视频。",
            streams = listOf(stream),
        )
    }

    // Standard Cosplaytele article URL (`https://cosplaytele.com/<slug>/[#video-<uuid>]`)
    val normalized = UrlSanitizer.normalizeHttpsUrl(rawUrl, preserveFragment = true) ?: run {
        RavenLog.w(LOG_TAG, "invalid video URL=${LogRedactor.redactUrl(rawUrl)}")
        throw SiteException.ParseError("无法识别 Cosplaytele 视频地址", SiteId.COSPLAYTELE)
    }
    val canonicalArticle = engine.canonicalizePostUrl(normalized) ?: run {
        RavenLog.w(LOG_TAG, "unrecognized article URL=${LogRedactor.redactUrl(rawUrl)}")
        throw SiteException.ParseError("无法识别 Cosplaytele 文章地址", SiteId.COSPLAYTELE)
    }

    val page = engine.fetchPostPage(canonicalArticle, contentPage = 1)
    val article = engine.rustArticle(page, canonicalArticle)
    val articleDoc by lazy(LazyThreadSafetyMode.NONE) { page.document() }
    val embeds = article?.embeds ?: extractAllCossoraEmbeds(articleDoc)
    if (embeds.isEmpty()) {
        RavenLog.w(LOG_TAG, "article has no embedded videos url=${LogRedactor.redactUrl(canonicalArticle)}")
        throw SiteException.ParseError(
            message = "该文章未包含可播放的内嵌视频",
            siteId = SiteId.COSPLAYTELE,
        )
    }

    val requestedFragment = GalleryUrlUtils.parseUri(normalized)?.rawFragment?.trim().orEmpty()
    val selectedIndex: Int
    val selectedEmbed: CossoraEmbed
    if (CosplayteleLinkResolver.isVideoFragment(requestedFragment)) {
        val idx = embeds.indexOfFirst { it.id.equals(requestedFragment, ignoreCase = true) }
        if (idx < 0) {
            RavenLog.w(LOG_TAG, "embedded video fragment=$requestedFragment not found url=${LogRedactor.redactUrl(canonicalArticle)}")
            throw SiteException.NotFound(
                message = "未找到指定的内嵌视频",
                siteId = SiteId.COSPLAYTELE,
            )
        }
        selectedIndex = idx
        selectedEmbed = embeds[idx]
    } else if (embeds.size == 1) {
        selectedIndex = 0
        selectedEmbed = embeds.single()
    } else {
        throw SiteException.ParseError(
            message = "该文章包含 ${embeds.size} 个内嵌视频，请先选择具体视频项",
            siteId = SiteId.COSPLAYTELE,
        )
    }

    val embedHtml = this.fetchEmbedHtml(selectedEmbed.embedUrl, referer = canonicalArticle)
    val media = CossoraAesProtocol.parseEmbedHtml(embedHtml, SiteId.COSPLAYTELE)
    val articleTitle = article?.title ?: engine.extractDetailTitle(articleDoc)
    val galleryImages = article?.media?.images ?: engine.extractImages(articleDoc)
    val coverUrl = media.posterUrl.ifBlank { galleryImages.firstOrNull().orEmpty() }
    val metadata = article?.metadata ?: engine.extractDetailMetadata(articleDoc)
    val related = article?.related ?: engine.extractDetailRelated(articleDoc, canonicalArticle)
    val videoLabel = "文章内视频 ${selectedIndex + 1}"
    val videoUrl = "$canonicalArticle#${selectedEmbed.id}"

    return VideoDetail(
        item = MediaItem(
            siteId = SiteId.COSPLAYTELE,
            id = selectedEmbed.id,
            url = videoUrl,
            kind = MediaKind.VIDEO,
            title = "$articleTitle · $videoLabel",
            coverUrl = coverUrl,
            dateLabel = (article?.date ?: engine.extractDetailDate(articleDoc, canonicalArticle)).ifBlank { null },
            author = metadata.authors.firstOrNull(),
            tags = metadata.tags,
        ),
        description = "$articleTitle 的文章内视频。图片请返回写真集阅读。",
        streams = listOf(toHlsStream(media.streamUrl, media.qualityLabel)),
        tags = metadata.tags,
        authors = metadata.authors,
        characters = metadata.characters,
        categories = metadata.categories,
        related = related,
    )
}

private suspend fun CosplayteleSitePlugin.fetchEmbedHtml(embedUrl: String, referer: String): String {
    val response = httpClient.getText(
        url = embedUrl,
        siteId = SiteId.COSPLAYTELE,
        kind = SiteRequestKind.PAGE,
        headers = mapOf("Referer" to referer),
        allowCache = false,
    )
    val body = response.bodyText()
    val safeUrl = LogRedactor.redactUrl(embedUrl)
    return when (response.code) {
        in 200..299 -> {
            if (GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))) {
                RavenLog.w(LOG_TAG, "Cossora embed challenge url=$safeUrl")
                throw SiteException.Forbidden(
                    isChallenge = true,
                    message = "内嵌视频源触发浏览器验证，请稍后重试",
                    siteId = SiteId.COSPLAYTELE,
                )
            }
            body
        }
        404 -> {
            RavenLog.w(LOG_TAG, "Cossora embed 404 url=$safeUrl")
            throw SiteException.NotFound("内嵌视频不存在或已失效 (HTTP 404)", SiteId.COSPLAYTELE)
        }
        429 -> {
            RavenLog.w(LOG_TAG, "Cossora embed 429 url=$safeUrl")
            throw SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "内嵌视频源请求过于频繁，请稍后重试 (HTTP 429)",
                siteId = SiteId.COSPLAYTELE,
            )
        }
        403 -> {
            val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
            RavenLog.w(LOG_TAG, "Cossora embed 403 challenge=$challenged url=$safeUrl")
            throw SiteException.Forbidden(
                isChallenge = challenged,
                message = if (challenged) "内嵌视频源触发浏览器验证 (HTTP 403)" else "内嵌视频源拒绝访问 (HTTP 403)",
                siteId = SiteId.COSPLAYTELE,
            )
        }
        else -> {
            RavenLog.w(LOG_TAG, "Cossora embed HTTP ${response.code} url=$safeUrl")
            throw SiteException.Network("获取内嵌视频失败 (HTTP ${response.code})", SiteId.COSPLAYTELE)
        }
    }
}

private fun toHlsStream(streamUrl: String, qualityLabel: String): VideoStream = VideoStream(
    quality = qualityLabel,
    label = qualityLabel,
    url = streamUrl,
    isHls = true,
    mimeTypeHint = "application/vnd.apple.mpegurl",
    headers = mapOf("Referer" to "https://cossora.stream/"),
)
