package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor

internal object R34vDetailParser {
    fun parseDetail(
        html: String,
        fallbackUrl: String,
        baseUrl: String = R34vSitePlugin.BASE_URL,
    ): VideoDetail = checkNotNull(RustParsers.parseText(427, html.ifEmpty { " " }) {
        val fallbackId = R34vModels.videoIdRegex.find(fallbackUrl)?.groupValues?.get(1).orEmpty()
        if (!hasRemaining()) failPlayback(fallbackId)
        val jsonLd = if (flag()) VideoJsonLdSupport.readSchema(this).metadata else null
        val heading = text()
        val poster = text()
        val description = text().ifBlank { jsonLd?.description.orEmpty() }
        val duration = int().takeIf { it > 0 }
        val views = long().takeIf { it >= 0 } ?: jsonLd?.views
        val likes = long().takeIf { it >= 0 }
        val rating = Float.fromBits(int()).takeIf { it in 0f..5f }
        val dates = List(count(4)) { text() }
        val canonical = text()
        val metaDuration = text()
        val fv = buildMap<String, String> {
            repeat(this@parseText.count(8)) { put(text(), JsExtractor.unescapeJsString(text())) }
        }
        val id = fv["video_id"].orEmpty().ifBlank { fallbackId }
        if (id.isBlank()) failPlayback(id)
        val streams = parseR34vPlaybackStreams(fv, baseUrl)
        if (streams.isEmpty()) failPlayback(id)

        val downloads = r34vDownloads(List(count(8)) { text() to text() }, baseUrl)
        val authors = mutableListOf<AuthorRef>()
        val taxonomy = buildList<TagRef> {
            repeat(this@parseText.count(20)) {
                val kind = text()
                val slug = text()
                val label = text()
                val url = VideoSiteSupport.resolveAbsolute(baseUrl, text())
                val avatar = text()
                when (kind) {
                    "artist" -> authors.add(AuthorRef(slug, label, kind, url, avatar))
                    "tag", "category", "channel", "character" ->
                        add(TagRef(slug, label, kind.takeUnless { it == "tag" }.orEmpty(), url))
                    else -> throw IllegalArgumentException("Unknown R34v taxonomy")
                }
            }
        }
        val tags = taxonomy.filter { it.namespace.isEmpty() }
        val comments = List(count(28)) {
            CommentItem(
                id = text(), author = text(), body = text(), timestampLabel = text(),
                avatarUrl = VideoSiteSupport.resolveAbsolute(baseUrl, text()),
                likes = long().takeIf { it >= 0 }?.toInt(),
            )
        }
        val related = PublicVideoListing.R34v.readCards(this, baseUrl).filter { it.id != id }
        val title = heading.ifBlank { HtmlUrlCleaner.cleanText(fv["video_title"].orEmpty()) }
            .ifBlank { jsonLd?.title.orEmpty() }.ifBlank { "Video $id" }
        val cover = poster.ifBlank { fv["preview_url"].orEmpty() }.ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val item = MediaItem(
            siteId = SiteId.R34V, id = id, kind = MediaKind.VIDEO, title = title,
            url = VideoSiteSupport.resolveAbsolute(baseUrl, canonical.ifBlank { fallbackUrl }).ifBlank { fallbackUrl },
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, cover),
            durationSeconds = duration
                ?: VideoSiteSupport.parseDurationSeconds(fv["video_duration"].orEmpty().ifBlank { metaDuration })
                ?: jsonLd?.durationSeconds,
            views = views, likes = likes, rating = rating,
            dateLabel = dates.firstNotNullOfOrNull(VideoSiteSupport::extractDateLabel) ?: jsonLd?.uploadDate,
            author = authors.firstOrNull(), tags = tags,
        )
        VideoDetail(
            item = item, description = description, streams = streams, downloadStreams = downloads,
            tags = tags, authors = authors, characters = taxonomy.filter { it.namespace == "character" },
            categories = taxonomy.filter { it.namespace == "category" || it.namespace == "channel" },
            comments = comments, related = related,
            seekPreviewVttUrl = listOf("vtt_url", "thumbnails_vtt", "timeline_vtt", "preview_vtt")
                .firstNotNullOfOrNull { key ->
                    fv[key]?.takeIf { it.substringBefore('?').endsWith(".vtt", ignoreCase = true) }
                }?.let { VideoSiteSupport.resolveAbsolute(baseUrl, it) }?.ifBlank { null },
        )
    }) { "Rust op 427 unavailable" }

    private fun failPlayback(id: String): Nothing {
        val message = if (id.isBlank()) "详情页无法识别：缺少视频 ID"
        else "详情页没有播放地址，可能触发站点限流、需要登录或站点已改版，建议切换代理路线/节点后重试"
        throw SiteException.ParseError(message, siteId = SiteId.R34V)
    }
}
