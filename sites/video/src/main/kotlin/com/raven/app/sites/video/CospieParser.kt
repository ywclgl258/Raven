package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import java.net.URI
import org.jsoup.nodes.Document

internal object CospieParser {
    const val HOST = "cospie.xyz"
    const val BASE_URL = "https://$HOST"

    private const val AGE_HEADING = "成人内容提示"
    private const val AGE_CONFIRMATION = "我已满 18 岁，进入"
    private const val HIDDEN = "[hidden], template, noscript, iframe"
    private val watchPath = Regex("/watch/([1-9][0-9]*)")

    fun siteUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(HOST, ignoreCase = true) &&
            uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443)
    }

    fun videoLink(url: String): ResolvedLink.Video? = siteUri(url)?.let(::watchLink)

    fun cards(document: Document): List<MediaItem> {
        val location = document.location()
        if (siteUri(location) == null) return emptyList()
        return document.select("div.grid > a.card[href]").mapNotNull { card ->
            val link = resolveSiteUri(location, card.attr("href"))?.let(::watchLink) ?: return@mapNotNull null
            val title = HtmlUrlCleaner.cleanText(card.selectFirst("h3")?.text().orEmpty())
            if (title.isBlank()) return@mapNotNull null
            val cover = card.selectFirst("img[src]")?.let { resolveSiteUri(location, it.attr("src")) }
            MediaItem(
                siteId = link.siteId,
                id = link.id,
                url = link.canonicalUrl,
                kind = MediaKind.VIDEO,
                title = title,
                coverUrl = cover?.toString()?.let(HtmlUrlCleaner::stripFragment).orEmpty(),
                durationSeconds = card.listingDuration(),
                extra = card.videoLabels(),
            )
        }.distinctBy(MediaItem::id)
    }

    fun nextPage(document: Document): Int? {
        val location = document.location()
        val current = siteUri(location)?.takeIf(::isRoot) ?: return null
        val params = VideoSiteSupport.parseQueryParams(current)
        val page = params["page"]?.let { it.singleOrNull()?.toIntOrNull() ?: return null } ?: 1
        if (page < 1 || page == Int.MAX_VALUE) return null
        val query = params["q"] ?: listOf("")
        val sort = params["sort"] ?: listOf("")
        if (query.size != 1 || sort.size != 1) return null

        val next = page + 1
        val hasNext = document.select("a[href]").any { anchor ->
            val uri = resolveSiteUri(location, anchor.attr("href"))?.takeIf(::isRoot) ?: return@any false
            val target = VideoSiteSupport.parseQueryParams(uri)
            target["page"]?.singleOrNull()?.toIntOrNull() == next &&
                (target["q"] ?: listOf("")) == query && (target["sort"] ?: listOf("")) == sort
        }
        return next.takeIf { hasNext }
    }

    fun detail(document: Document, link: ResolvedLink.Video): VideoDetail {
        val location = document.location()
        val actual = videoLink(location)
        if (actual == null || actual.id != link.id || actual.siteId != link.siteId) {
            throw SiteException.ParseError("Cospie 详情地址与所选视频不匹配", SiteId.COSPIE)
        }
        val expectedPath = "/s/${actual.id}.mp4"
        val (player, source) = document.select("video[controls][src]").firstNotNullOfOrNull { element ->
            resolveSiteUri(location, element.attr("src"))?.takeIf { it.rawPath == expectedPath }?.let { element to it }
        } ?: throw SiteException.ParseError("Cospie 播放器未提供匹配的 MP4 地址", SiteId.COSPIE)
        // The player URL includes opaque server parameters. Preserve their original encoding and order.
        val stream = VideoStream("source", "原画", HtmlUrlCleaner.stripFragment(source.toString()), mimeTypeHint = "video/mp4")
        val meta = VideoJsonLdSupport.extractJsonLdVideoMetadata(document) { url ->
            url.isBlank() || resolveSiteUri(location, url)?.let(::watchLink) == actual
        }
        val poster = listOfNotNull(player.attr("poster"), meta?.thumbnailUrl)
            .filter(String::isNotBlank).firstNotNullOfOrNull { resolveSiteUri(location, it) }
        return VideoDetail(
            item = MediaItem(
                siteId = actual.siteId,
                id = actual.id,
                url = actual.canonicalUrl,
                kind = MediaKind.VIDEO,
                title = HtmlUrlCleaner.cleanText(document.title()).ifBlank { meta?.title.orEmpty() }.ifBlank { "视频 ${actual.id}" },
                coverUrl = poster?.toString()?.let(HtmlUrlCleaner::stripFragment).orEmpty(),
                durationSeconds = meta?.durationSeconds,
                dateLabel = meta?.uploadDate,
                views = meta?.views,
            ),
            description = meta?.description.orEmpty(),
            streams = listOf(stream),
            related = cards(document).filterNot { it.id == actual.id }.take(24),
        )
    }

    fun isAgeGate(document: Document): Boolean {
        val location = document.location()
        if (siteUri(location) == null) return false
        val heading = document.body().getElementsContainingOwnText(AGE_HEADING).any { element ->
            element.closest(HIDDEN) == null && HtmlUrlCleaner.cleanText(element.ownText()) == AGE_HEADING
        }
        return document.select("a[href]").any { anchor ->
            val uri = resolveSiteUri(location, anchor.attr("href")) ?: return@any false
            uri.rawPath == "/age" && HtmlUrlCleaner.parseQueryPairs(uri.rawQuery).singleOrNull() == ("next" to "/") &&
                anchor.closest(HIDDEN) == null && (heading || HtmlUrlCleaner.cleanText(anchor.text()) == AGE_CONFIRMATION)
        }
    }

    fun isCurrentAgeConfirmation(document: Document): Boolean {
        val text = document.body().text()
        return isAgeGate(document) && text.contains("已年满 18 周岁") && text.contains("所在地区允许浏览此类内容")
    }

    private fun watchLink(uri: URI): ResolvedLink.Video? {
        val id = watchPath.matchEntire(uri.rawPath)?.groupValues?.get(1) ?: return null
        return ResolvedLink.Video(SiteId.COSPIE, id, BASE_URL + uri.rawPath)
    }

    private fun isRoot(uri: URI): Boolean = uri.rawPath.isEmpty() || uri.rawPath == "/"

    // Resolve relative attributes from the response URL even if the page contains a base element.
    private fun resolveSiteUri(location: String, raw: String): URI? =
        siteUri(VideoSiteSupport.resolveAbsolute(location, raw))
}
