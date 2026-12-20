package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.positionalCommentId
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.select.Elements

internal object PornhubDetailParsers {
    private val flashvarDurationRegex = Regex(""""video_duration"\s*:\s*"?(\d+)"?""")

    fun parseDetail(
        doc: Document,
        canonicalUrl: String,
        baseUrl: String,
        streams: List<VideoStream>,
        seekPreviewVttUrl: String? = PornhubStreamParsers.extractSeekPreviewVttUrl(doc, baseUrl),
    ): VideoDetail {
        val key = PornhubSitePlugin.extractViewKey(canonicalUrl) ?: canonicalUrl.substringAfter("viewkey=")
        val jsonLd = VideoJsonLdSupport.extractJsonLdVideoMetadata(doc)
        val heading = HtmlUrlCleaner.cleanText(
            doc.selectFirst("h1.title span, h1.title")?.text().orEmpty(),
        ).ifBlank {
            HtmlUrlCleaner.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
        }.ifBlank { jsonLd?.title.orEmpty() }
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
            .ifBlank { jsonLd?.thumbnailUrl.orEmpty() }
        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[property=og:description]")?.attr("content").orEmpty(),
        ).ifBlank { jsonLd?.description.orEmpty() }
        val durationRaw = doc.selectFirst("meta[property=video:duration], meta[property=og:video:duration]")
            ?.attr("content").orEmpty()
            .ifBlank {
                doc.select("script").firstNotNullOfOrNull { script ->
                    flashvarDurationRegex.find(script.data())?.groupValues?.get(1)
                }.orEmpty()
            }
        val durationSeconds = VideoSiteSupport.parseDurationSeconds(durationRaw) ?: jsonLd?.durationSeconds

        val views = VideoSiteSupport.parseCount(
            doc.selectFirst("div.views span.count, .views .count, meta[itemprop=interactionCount]")
                ?.let { it.attr("content").ifBlank { it.text() } },
        ) ?: jsonLd?.views
        val rating = VideoSiteSupport.parseRatingStars(
            doc.selectFirst("span.percent, .ratingPercent, .votes-fav-wrap .percent")?.text(),
        )
        val likes = VideoSiteSupport.parseCount(
            doc.selectFirst("span.votesUp, .votesUp")?.text(),
        )
        val dateLabel = VideoSiteSupport.extractDateLabel(
            doc.selectFirst("meta[itemprop=uploadDate]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("div.videoInfo, .video-info-row .date, time")?.text()?.takeIf { it.isNotBlank() },
        ) ?: jsonLd?.uploadDate

        val detailScope = doc.select(
            ".video-detailed-info, .video-info-row, .pornstarsWrapper, .categoriesWrapper, .tagsWrapper, .video-action-tab, .userInfo",
        )
        val authors = parseDetailAuthors(detailScope, doc, baseUrl)
        val categories = parseDetailCategories(detailScope, doc, baseUrl)
        val tags = parseDetailTags(detailScope, doc, baseUrl)
        val comments = parseDetailComments(doc, baseUrl)

        val related = PornhubParser.parseCards(doc, baseUrl).filter { it.id != key }
        val downloadStreams = streams.filterNot { it.isHls }

        val item = MediaItem(
            siteId = SiteId.PORNHUB,
            id = key,
            url = canonicalUrl,
            kind = MediaKind.VIDEO,
            title = heading.ifBlank { "视频 $key" },
            coverUrl = VideoSiteSupport.resolveAbsolute(baseUrl, poster),
            durationSeconds = durationSeconds,
            views = views,
            likes = likes,
            rating = rating,
            dateLabel = dateLabel,
            author = authors.firstOrNull(),
            tags = tags,
        )

        return VideoDetail(
            item = item,
            description = description,
            streams = streams,
            downloadStreams = downloadStreams,
            tags = tags,
            authors = authors,
            categories = categories,
            comments = comments,
            related = related,
            seekPreviewVttUrl = seekPreviewVttUrl,
        )
    }

    private fun parseDetailAuthors(
        detailScope: Elements,
        doc: Document,
        baseUrl: String,
    ): List<AuthorRef> {
        val authorLinks = detailScope.select(
            "a[href*='/pornstar/'], a[href*='/model/'], a[href*='/channels/'], a[href*='/users/']",
        ).ifEmpty {
            doc.select("a[href*='/pornstar/'], a[href*='/model/'], a[href*='/channels/'], a[href*='/users/']")
        }
        return authorLinks.mapNotNull { a ->
            val rawHref = a.attr("href")
            val absUrl = VideoSiteSupport.resolveAbsolute(baseUrl, rawHref)
            val uri = PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(absUrl)
                ?: UrlSanitizer.parseUriOrNull(absUrl)?.takeIf { absUrl.startsWith(baseUrl.trimEnd('/') + "/") }
                ?: return@mapNotNull null
            val segments = VideoSiteSupport.pathSegments(uri)
            val typeSegment = segments.getOrNull(0)?.lowercase(Locale.ROOT) ?: return@mapNotNull null
            if (typeSegment !in AUTHOR_PATH_TYPES) return@mapNotNull null
            val slug = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (label.isBlank()) return@mapNotNull null
            val avatar = VideoSiteSupport.resolveAbsolute(
                baseUrl,
                a.selectFirst("img")?.let { it.attr("data-src").ifBlank { it.attr("src") } },
            )
            AuthorRef(
                id = slug,
                name = label,
                role = "performer",
                url = "${baseUrl.trimEnd('/')}/$typeSegment/${HtmlUrlCleaner.encodePathSegment(slug)}",
                avatarUrl = avatar,
            )
        }.distinctBy { it.id }.take(12)
    }

    private fun parseDetailCategories(
        detailScope: Elements,
        doc: Document,
        baseUrl: String,
    ): List<TagRef> {
        val categoryLinks = detailScope.select("a[href*=categories/], a[href*=video?c=]")
            .ifEmpty { doc.select("a[href*=categories/], a[href*=video?c=]") }
        return categoryLinks.mapNotNull { a ->
            val href = a.attr("href")
            val slug = href.substringAfter("categories/", href.substringAfter("c=", ""))
                .substringBefore('&')
                .substringBefore('?')
                .trimEnd('/')
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (slug.isBlank() || label.isBlank()) return@mapNotNull null
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, href)
            if (PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(resolved) == null && !resolved.startsWith(baseUrl.trimEnd('/'))) {
                return@mapNotNull null
            }
            TagRef(
                slug = slug,
                label = label,
                namespace = "category",
                url = HtmlUrlCleaner.stripFragment(resolved),
            )
        }.distinctBy { it.slug }.take(16)
    }

    private fun parseDetailTags(
        detailScope: Elements,
        doc: Document,
        baseUrl: String,
    ): List<TagRef> {
        val tagLinks = detailScope.select("a[href*=tags/]")
            .ifEmpty { doc.select("a[href*=tags/]") }
        return tagLinks.mapNotNull { a ->
            val href = a.attr("href")
            val slug = href.substringAfter("tags/").substringBefore('?').substringBefore('#').trimEnd('/')
            val label = HtmlUrlCleaner.cleanText(a.text())
            if (slug.isBlank() || label.isBlank()) return@mapNotNull null
            val resolved = VideoSiteSupport.resolveAbsolute(baseUrl, href)
            if (PornhubSitePlugin.DESCRIPTOR.pageUriOrNull(resolved) == null && !resolved.startsWith(baseUrl.trimEnd('/'))) {
                return@mapNotNull null
            }
            TagRef(
                slug = slug,
                label = label,
                url = HtmlUrlCleaner.stripFragment(resolved),
            )
        }.distinctBy { it.slug }.take(16)
    }

    private fun parseDetailComments(doc: Document, baseUrl: String): List<CommentItem> =
        doc.select("#cmtContent .commentBlock, .commentBlock").mapIndexedNotNull { idx, block ->
            val author = HtmlUrlCleaner.cleanText(
                block.selectFirst(".usernameLink, .usernameWrap a, .userName")?.text().orEmpty(),
            )
            val body = HtmlUrlCleaner.cleanText(
                block.selectFirst(".commentMessage span, .commentMessage")?.text().orEmpty(),
            )
            if (body.isBlank()) return@mapIndexedNotNull null
            val time = HtmlUrlCleaner.cleanText(block.selectFirst(".date, .commentDate")?.text().orEmpty())
            val avatar = VideoSiteSupport.resolveAbsolute(
                baseUrl,
                block.selectFirst("img.avatar, .avatarTrigger img, img")?.let {
                    it.attr("data-src").ifBlank { it.attr("src") }
                },
            )
            val commentLikes = VideoSiteSupport.parseCount(
                block.selectFirst(".voteTotal, .likes")?.text(),
            )?.toInt()
            CommentItem(
                id = block.attr("data-comment-id").ifBlank { block.id().ifBlank { positionalCommentId(idx) } },
                author = author.ifBlank { "用户" },
                body = body,
                timestampLabel = time,
                avatarUrl = avatar,
                likes = commentLikes,
            )
        }.take(100)
}
