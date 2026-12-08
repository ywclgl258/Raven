package com.raven.app.sites.video

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document

/**
 * MissAV detail-page metadata parsing.
 */
internal object MissavDetailParser {
    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        assetOrigin: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String? = null,
    ): VideoDetail {
        val id = canonicalUrl.trimEnd('/').substringAfterLast('/')
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val heading = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { jsonLd?.title.orEmpty() }
        val posterRaw = doc.selectFirst("video.player")?.attr("data-poster").orEmpty()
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
                ?: doc.select("div.text-secondary, span.font-medium").map { it.text() }
                    .firstOrNull { VideoSiteSupport.extractDateLabel(it) != null },
        ) ?: jsonLd?.uploadDate

        val authors = doc.select("a[href*=/actresses/]").mapNotNull { a ->
            val rawSlug = a.attr("href").substringAfter("/actresses/").substringBefore('?').substringBefore('#').trimEnd('/')
            if (rawSlug.isBlank() || rawSlug == "ranking" || rawSlug.contains('/')) return@mapNotNull null
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
            val name = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
            AuthorRef(id = slug, name = name, role = "actress", url = "${MissavSitePlugin.BASE_URL}/actresses/$rawSlug")
        }.distinctBy { it.id }

        val genreTags = doc.select("a[href*=/genres/]").mapNotNull { a ->
            val rawSlug = a.attr("href").substringAfter("/genres/").substringBefore('?').substringBefore('#').trimEnd('/')
            if (rawSlug.isBlank() || rawSlug.contains('/')) return@mapNotNull null
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
            val label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
            TagRef(slug = slug, label = label, url = "${MissavSitePlugin.BASE_URL}/genres/$rawSlug")
        }
        val extraTags = doc.select("a[href*=/tags/]").mapNotNull { a ->
            val rawSlug = a.attr("href").substringAfter("/tags/").substringBefore('?').substringBefore('#').trimEnd('/')
            if (rawSlug.isBlank() || rawSlug.contains('/')) return@mapNotNull null
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
            val label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
            TagRef(slug = slug, label = label, url = "${MissavSitePlugin.BASE_URL}/tags/$rawSlug")
        }
        val tags = (genreTags + extraTags).distinctBy { it.slug }

        val categories = buildList {
            listOf(
                "/makers/" to "maker",
                "/series/" to "series",
                "/labels/" to "label",
            ).forEach { (segment, ns) ->
                doc.select("a[href*=$segment]").forEach { a ->
                    val rawSlug = a.attr("href").substringAfter(segment).substringBefore('?').substringBefore('#').trimEnd('/')
                    if (rawSlug.isBlank() || rawSlug.contains('/')) return@forEach
                    val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug)
                    val label = HtmlUrlCleaner.cleanText(a.text()).ifBlank { slug }
                    add(TagRef(slug = slug, label = label, namespace = ns, url = "${MissavSitePlugin.BASE_URL}$segment$rawSlug"))
                }
            }
        }.distinctBy { "${it.namespace}:${it.slug}" }

        val related = MissavParser.parseCards(doc, assetOrigin).filter { it.id != id }

        val item = MediaItem(
            siteId = SiteId.MISSAV,
            id = id,
            url = canonicalUrl,
            kind = MediaKind.VIDEO,
            title = heading.ifBlank { "作品 $id" },
            coverUrl = VideoSiteSupport.resolveAbsolute(assetOrigin, posterRaw),
            durationSeconds = durationSeconds,
            views = jsonLd?.views,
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
