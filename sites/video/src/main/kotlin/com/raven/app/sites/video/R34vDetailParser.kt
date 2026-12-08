package com.raven.app.sites.video

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup

/**
 * Rule34Video detail-page DOM parsing.
 */
internal object R34vDetailParser {
    private val durationClockRegex = Regex("\\d+:\\d{2}(:\\d{2})?")
    private val viewsTextRegex =
        Regex("([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)\\s*(?:views|次)", RegexOption.IGNORE_CASE)

    fun parseDetail(
        html: String,
        fallbackUrl: String,
        baseUrl: String = R34vSitePlugin.BASE_URL,
    ): VideoDetail {
        val doc = Jsoup.parse(html, baseUrl)
        val fv = R34vParser.extractFlashvars(doc.select("script").map { it.data() })
        val id = fv["video_id"].orEmpty().ifBlank {
            R34vModels.videoIdRegex.find(fallbackUrl)?.groupValues?.get(1).orEmpty()
        }
        if (id.isBlank()) {
            throw SiteException.ParseError("详情页无法识别：缺少视频 ID", siteId = SiteId.R34V)
        }
        val streams = parseR34vPlaybackStreams(fv, baseUrl)
        if (streams.isEmpty()) {
            throw SiteException.ParseError("详情页没有播放地址，可能触发站点限流、需要登录或站点已改版，建议切换代理路线/节点后重试", siteId = SiteId.R34V)
        }

        val taxonomy = R34vTaxonomyParser.parseDetailTaxonomy(doc, baseUrl)
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val canonical = doc.selectFirst("link[rel=canonical]")?.attr("href").orEmpty()
            .ifBlank { doc.selectFirst("meta[property=og:url]")?.attr("content").orEmpty() }
            .ifBlank { fallbackUrl }
            .let { VideoSiteSupport.resolveAbsolute(baseUrl, it).ifBlank { fallbackUrl } }

        val infoSpans = doc.select("span.item_info").map { it.r34vCleanText() }.filter { it.isNotBlank() }
        val durationLabel = infoSpans.firstOrNull { durationClockRegex.matches(it) }
            ?: fv["video_duration"].orEmpty()
            .ifBlank { doc.selectFirst("meta[itemprop=duration]")?.attr("content").orEmpty() }
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationLabel) ?: jsonLd?.durationSeconds

        val views = VideoSiteSupport.parseCount(
            doc.selectFirst(".video-views-count, .views-count, meta[itemprop=interactionCount]")
                ?.let { it.attr("content").ifBlank { it.text() } },
        ) ?: infoSpans.firstNotNullOfOrNull { span ->
            viewsTextRegex.find(span)?.groupValues?.get(1)?.let(VideoSiteSupport::parseCount)
        } ?: jsonLd?.views

        val rating = VideoSiteSupport.parseRatingStars(
            doc.selectFirst(".voters, .rating, .video-card-meta__rating")?.text(),
        )
        val likes = VideoSiteSupport.parseCount(
            doc.selectFirst(".btn_like .count, .likes-count, .fav-count")?.text(),
        )
        val dateLabel = VideoSiteSupport.extractDateLabel(
            doc.selectFirst("meta[itemprop=uploadDate]")?.attr("content")
                ?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst(".vp-date, time")?.text()?.takeIf { it.isNotBlank() }
                ?: infoSpans.firstOrNull { !durationClockRegex.matches(it) && VideoSiteSupport.extractDateLabel(it) != null },
        ) ?: jsonLd?.uploadDate

        val seekPreviewVttUrl = listOf("vtt_url", "thumbnails_vtt", "timeline_vtt", "preview_vtt")
            .firstNotNullOfOrNull { key ->
                fv[key]?.takeIf { it.substringBefore('?').endsWith(".vtt", ignoreCase = true) }
            }
            ?.let { VideoSiteSupport.resolveAbsolute(baseUrl, it) }
            ?.ifBlank { null }

        val description = doc.selectFirst(".vp-desc, .js-vp-desc")?.wholeText()?.trim().orEmpty()
            .ifBlank { jsonLd?.description.orEmpty() }
        val relatedContainer = doc.selectFirst("#custom_list_videos_related_videos_items")
        val related = if (relatedContainer != null) {
            R34vParser.parseCards(Jsoup.parse("<div class='thumbs'>${relatedContainer.html()}</div>", baseUrl), baseUrl)
                .filter { it.id != id }
        } else {
            emptyList()
        }

        val comments = R34vTaxonomyParser.parseDetailComments(doc, baseUrl)
        val downloadStreams = parseR34vDownloadStreams(doc, baseUrl)
        val title = doc.selectFirst("h1").r34vCleanText()
            .ifBlank { HtmlUrlCleaner.cleanText(fv["video_title"].orEmpty()) }
            .ifBlank { jsonLd?.title.orEmpty() }
            .ifBlank { "Video $id" }
        val coverUrl = VideoSiteSupport.resolveAbsolute(
            baseUrl,
            fv["preview_url"]?.takeIf { it.isNotBlank() } ?: jsonLd?.thumbnailUrl,
        )

        val item = MediaItem(
            siteId = SiteId.R34V,
            id = id,
            url = canonical,
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = coverUrl,
            durationSeconds = durationSeconds,
            views = views,
            likes = likes,
            rating = rating,
            dateLabel = dateLabel,
            author = taxonomy.authors.firstOrNull(),
            tags = taxonomy.tags,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            downloadStreams = downloadStreams,
            tags = taxonomy.tags,
            authors = taxonomy.authors,
            characters = taxonomy.characters,
            categories = taxonomy.categories,
            comments = comments,
            related = related,
            seekPreviewVttUrl = seekPreviewVttUrl,
        )
    }
}
