package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.pageUriOrNull
import org.jsoup.nodes.Document

/**
 * MissAV detail-page metadata parsing.
 */
internal object MissavDetailParser {
    private val relationKinds = mapOf("makers" to "maker", "series" to "series", "labels" to "label")

    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        assetOrigin: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String? = null,
    ): VideoDetail {
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val heading = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { jsonLd?.title.orEmpty() }
        val posterRaw = doc.selectFirst("video.player, video.missav_media-player")?.attr("data-poster").orEmpty()
            .ifBlank { doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty() }
            .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val durationRaw = doc.selectFirst("meta[property=og:video:duration]")?.attr("content").orEmpty()
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds
        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
        ).ifBlank { jsonLd?.description.orEmpty() }
        val dateLabel = VideoSiteSupport.extractDateLabel(
            doc.selectFirst("time[datetime]")?.attr("datetime")?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("time")?.text()?.takeIf { it.isNotBlank() }
                ?: doc.select("div.text-secondary, span.font-medium, div.missav_media-text-secondary, span.missav_media-font-medium")
                    .firstNotNullOfOrNull { VideoSiteSupport.extractDateLabel(it.text()) },
        ) ?: jsonLd?.uploadDate

        fun links(folder: String) = doc.select("a[href*=/$folder/]").mapNotNull { a ->
            val raw = a.attr("href").substringAfter("/$folder/").substringBefore('?').substringBefore('#').trimEnd('/')
            if (raw.isBlank() || '/' in raw || (folder == "actresses" && raw == "ranking")) return@mapNotNull null
            raw to HtmlUrlCleaner.cleanText(a.text())
        }
        val fields = Page(
            heading, posterRaw, durationSeconds, description, dateLabel, jsonLd?.views,
            links("actresses"), links("genres"), links("tags"),
            doc.select("a[href*=/makers/], a[href*=/series/], a[href*=/labels/]").map {
                it.attr("href") to HtmlUrlCleaner.cleanText(it.text())
            },
            MissavParser.parseCards(doc, assetOrigin),
        )
        return fields.detail(canonicalUrl, assetOrigin, streams, seekPreviewVttUrl)
    }

    fun parseNative(
        html: String,
        canonicalUrl: String,
        assetOrigin: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String?,
    ): VideoDetail? = RustParsers.parseText(169, html) {
        val schema = if (int() == 1) VideoJsonLdSupport.readSchema(this).metadata else null
        val heading = text().ifBlank { schema?.title.orEmpty() }
        val poster = text().ifBlank { schema?.thumbnailUrl.orEmpty() }
        val duration = int().takeIf { it > 0 } ?: schema?.durationSeconds
        val description = text().ifBlank { schema?.description.orEmpty() }
        val dates = buildList { repeat(int()) { add(text()) } }
        val date = dates.firstNotNullOfOrNull(VideoSiteSupport::extractDateLabel) ?: schema?.uploadDate
        fun links() = buildList { repeat(int()) { add(text() to text()) } }
        Page(
            heading, poster, duration, description, date, schema?.views,
            links(), links(), links(), links(), PublicVideoListing.Missav.readCards(this, assetOrigin),
        )
    }?.detail(canonicalUrl, assetOrigin, streams, seekPreviewVttUrl)

    private data class Page(
        val heading: String,
        val posterRaw: String,
        val durationSeconds: Int?,
        val description: String,
        val dateLabel: String?,
        val views: Long?,
        val performers: List<Pair<String, String>>,
        val genres: List<Pair<String, String>>,
        val labels: List<Pair<String, String>>,
        val relations: List<Pair<String, String>>,
        val cards: List<MediaItem>,
    )

    private fun Page.detail(
        canonicalUrl: String,
        assetOrigin: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String?,
    ): VideoDetail {
        val id = canonicalUrl.trimEnd('/').substringAfterLast('/')
        val authors = performers.map { (raw, text) ->
            val slug = HtmlUrlCleaner.decodeUrlComponent(raw)
            AuthorRef(
                id = slug, name = text.ifBlank { slug }, role = "actress",
                url = "${MissavSitePlugin.BASE_URL}/actresses/${HtmlUrlCleaner.encodePathSegment(slug)}",
            )
        }.distinctBy { it.id }

        fun tags(folder: String, links: List<Pair<String, String>>) = links.map { (raw, text) ->
            val slug = HtmlUrlCleaner.decodeUrlComponent(raw)
            TagRef(
                slug = slug,
                label = text.ifBlank { slug },
                url = "${MissavSitePlugin.BASE_URL}/$folder/${HtmlUrlCleaner.encodePathSegment(slug)}",
            )
        }
        val tags = (tags("genres", genres) + tags("tags", labels)).distinctBy { it.slug }
        val categories = relations.mapNotNull { (raw, text) ->
            val href = VideoSiteSupport.resolveAbsolute(assetOrigin, raw)
            val uri = MissavSitePlugin.DESCRIPTOR.pageUriOrNull(href) ?: return@mapNotNull null
            val parts = VideoSiteSupport.pathSegments(uri)
                .dropWhile { MissavModels.mirrorSegmentRegex.matches(it) || MissavModels.langPrefixRegex.matches(it) }
            if (parts.size != 2) return@mapNotNull null
            val (section, slug) = parts
            val namespace = relationKinds[section] ?: return@mapNotNull null
            if (slug.isBlank() || slug == "." || slug == ".." || '/' in slug) return@mapNotNull null
            val target = "${MissavSitePlugin.BASE_URL}/$section/${HtmlUrlCleaner.encodePathSegment(slug)}"
            TagRef(slug, text.ifBlank { slug }, namespace, target)
        }.distinctBy { it.url }
        val related = cards.filter { it.id != id }

        val item = MediaItem(
            siteId = SiteId.MISSAV,
            id = id,
            url = canonicalUrl,
            kind = MediaKind.VIDEO,
            title = heading.ifBlank { "作品 $id" },
            coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, posterRaw),
            durationSeconds = durationSeconds,
            views = views,
            dateLabel = dateLabel,
            author = authors.firstOrNull(),
            tags = tags,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            tags = tags,
            authors = authors,
            categories = categories,
            related = related,
            seekPreviewVttUrl = seekPreviewVttUrl,
        )
    }
}
