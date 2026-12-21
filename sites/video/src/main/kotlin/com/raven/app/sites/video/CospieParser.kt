package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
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
import java.util.Locale
import org.jsoup.nodes.Document

internal object CospieParser {
    const val HOST = "cospie.xyz"
    const val BASE_URL = "https://$HOST"

    private const val AGE_HEADING = "成人内容提示"
    private const val AGE_CONFIRMATION = "我已满 18 岁，进入"
    private const val HIDDEN = "[hidden], template, noscript, iframe"
    private const val DEFAULT_SORT = "new"
    private val watchPath = Regex("/watch/([1-9][0-9]*)")
    private val emptyMarkers = listOf(
        "没有找到", "沒有找到", "找不到", "无结果", "無結果", "暂无", "暫無", "no results", "nothing found",
    )

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(113, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        return html.contains("class=\"grid", ignoreCase = true) ||
            html.contains("/watch/", ignoreCase = true) ||
            html.contains("q=", ignoreCase = true) ||
            html.contains("page=", ignoreCase = true) ||
            html.contains(AGE_HEADING, ignoreCase = true) ||
            html.contains(AGE_CONFIRMATION, ignoreCase = true) ||
            emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    fun isEmptyListing(document: Document): Boolean {
        if (cards(document).isNotEmpty()) return false
        if (document.selectFirst(".grid") != null) return true
        val text = document.text()
        return emptyMarkers.any { text.contains(it, ignoreCase = true) }
    }

    fun siteUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(HOST, ignoreCase = true) &&
            uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443)
    }

    fun videoLink(url: String): ResolvedLink.Video? = siteUri(url)?.let(::watchLink)

    /** Called after the normal access checks. Confirmation probes retain their dedicated parser. */
    fun publicListing(document: Document): List<MediaItem> {
        if (!RustParsers.available) return cards(document)
        val location = document.location()
        if (siteUri(location) == null) return emptyList()
        val rows = document.select("div.grid > a.card[href]").mapNotNull { card ->
            val link = resolveSiteUri(location, card.attr("href"))?.let(::watchLink) ?: return@mapNotNull null
            link to card
        }
        return RustParsers.request(179, {
            int(rows.size)
            rows.forEach { (link, card) ->
                text(link.id)
                text(card.selectFirst("h3")?.text().orEmpty())
                text(card.listingDurationLabel())
                text(card.listingQualityLabel())
            }
        }) {
            buildList {
                while (hasRemaining()) {
                    val index = int().also { require(it in rows.indices) }
                    val (link, card) = rows[index]
                    val title = text()
                    val duration = int().takeIf { it > 0 }
                    val quality = int()
                    val cover = card.selectFirst("img[src]")?.let { resolveSiteUri(location, it.attr("src")) }
                    add(
                        MediaItem(
                            link.siteId, link.id, link.canonicalUrl, MediaKind.VIDEO, title,
                            coverUrl = cover?.toString()?.let(HtmlUrlCleaner::stripFragment).orEmpty(),
                            durationSeconds = duration,
                            extra = if (quality > 0) mapOf("filter.标注画质" to "${quality}p") else emptyMap(),
                        ),
                    )
                }
            }
        } ?: cards(document)
    }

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

    internal fun nativeListing(page: VideoHtmlPage): Pair<List<MediaItem>, Int?>? =
        RustParsers.parseText(190, page.html) {
            val hrefs = List(count(4)) { text() }
            readCards(page.location) to nextPage(page.location, hrefs)
        }

    private fun RustParsers.Frame.readCards(location: String): List<MediaItem> = buildList {
        while (hasRemaining()) {
            val link = resolveSiteUri(location, text())?.let(::watchLink)
            val title = text()
            val rawCover = text()
            val seconds = int().takeIf { it > 0 }
            val quality = int()
            if (link == null || title.isBlank()) continue
            val cover = rawCover.takeIf { it.isNotBlank() }?.let { resolveSiteUri(location, it) }
            add(
                MediaItem(
                    link.siteId, link.id, link.canonicalUrl, MediaKind.VIDEO, title,
                    coverUrl = cover?.toString()?.let(HtmlUrlCleaner::stripFragment).orEmpty(),
                    durationSeconds = seconds,
                    extra = if (quality > 0) mapOf("filter.标注画质" to "${quality}p") else emptyMap(),
                ),
            )
        }
    }.distinctBy(MediaItem::id)

    fun nextPage(document: Document): Int? =
        nextPage(document.location(), document.select("a[href]").map { it.attr("href") })

    private fun nextPage(location: String, hrefs: List<String>): Int? {
        val current = siteUri(location)?.takeIf(::isRoot) ?: return null
        val params = VideoSiteSupport.parseQueryParams(current)
        RustParsers.request(131, {
            val candidates = hrefs.mapNotNull { href ->
                resolveSiteUri(location, href)?.takeIf(::isRoot)
            }
            int(candidates.size + 1)
            fun writePage(values: Map<String, List<String>>) {
                strings(values["page"].orEmpty())
                strings(values["q"].orEmpty())
                strings(values["sort"].orEmpty())
            }
            writePage(params)
            candidates.forEach { writePage(VideoSiteSupport.parseQueryParams(it)) }
        }) { int() }?.let { return it.takeIf { page -> page > 0 } }
        val page = params["page"]?.let { it.singleOrNull()?.toIntOrNull() ?: return null } ?: 1
        if (page < 1 || page == Int.MAX_VALUE) return null
        val query = params["q"] ?: listOf("")
        val sort = sortValue(params)
        if (query.size != 1 || sort == null) return null

        val next = page + 1
        val hasNext = hrefs.any { href ->
            val uri = resolveSiteUri(location, href)?.takeIf(::isRoot) ?: return@any false
            val target = VideoSiteSupport.parseQueryParams(uri)
            target["page"]?.singleOrNull()?.toIntOrNull() == next &&
                (target["q"] ?: listOf("")) == query && sortValue(target) == sort
        }
        return next.takeIf { hasNext }
    }

    private fun sortValue(params: Map<String, List<String>>): String? {
        val raw = params["sort"] ?: return DEFAULT_SORT
        val single = raw.singleOrNull() ?: return null
        return single.trim().lowercase(Locale.ROOT).ifBlank { DEFAULT_SORT }
    }

    internal fun nativeDetail(page: VideoHtmlPage, link: ResolvedLink.Video): VideoDetail? {
        val actual = videoLink(page.location)?.takeIf { it.id == link.id && it.siteId == link.siteId } ?: return null
        return RustParsers.parseText(191, page.html) {
            val title = text()
            val players = List(count(8)) { text() to text() }
            val (source, poster) = players.firstNotNullOfOrNull { (raw, cover) ->
                resolveSiteUri(page.location, raw)?.takeIf { it.rawPath == "/s/${actual.id}.mp4" }?.let { it to cover }
            } ?: throw SiteException.ParseError("Cospie 播放器未提供匹配的 MP4 地址", SiteId.COSPIE)
            val meta = List(count(4)) { VideoJsonLdSupport.readSchema(this) }.firstOrNull {
                (it.workUrl.isBlank() || resolveSiteUri(page.location, it.workUrl)?.let(::watchLink) == actual) &&
                    it.metadata != VideoJsonLdSupport.JsonLdVideoMetadata()
            }?.metadata
            detailResult(page.location, actual, title, source, poster, meta, readCards(page.location))
        }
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
        val meta = VideoJsonLdSupport.extractJsonLdVideoMetadata(document) { url ->
            url.isBlank() || resolveSiteUri(location, url)?.let(::watchLink) == actual
        }
        return detailResult(location, actual, HtmlUrlCleaner.cleanText(document.title()), source, player.attr("poster"), meta, cards(document))
    }

    private fun detailResult(
        location: String, actual: ResolvedLink.Video, title: String, source: URI, playerPoster: String,
        meta: VideoJsonLdSupport.JsonLdVideoMetadata?, related: List<MediaItem>,
    ): VideoDetail {
        // The player URL includes opaque server parameters. Preserve their original encoding and order.
        val stream = VideoStream("source", "原画", HtmlUrlCleaner.stripFragment(source.toString()), mimeTypeHint = "video/mp4")
        val poster = listOfNotNull(playerPoster, meta?.thumbnailUrl)
            .filter(String::isNotBlank).firstNotNullOfOrNull { resolveSiteUri(location, it) }
        return VideoDetail(
            item = MediaItem(
                siteId = actual.siteId,
                id = actual.id,
                url = actual.canonicalUrl,
                kind = MediaKind.VIDEO,
                title = title.ifBlank { meta?.title.orEmpty() }.ifBlank { "视频 ${actual.id}" },
                coverUrl = poster?.toString()?.let(HtmlUrlCleaner::stripFragment).orEmpty(),
                durationSeconds = meta?.durationSeconds,
                dateLabel = meta?.uploadDate,
                views = meta?.views,
            ),
            description = meta?.description.orEmpty(),
            streams = listOf(stream),
            related = related.filterNot { it.id == actual.id }.take(24),
        )
    }

    fun isAgeGate(document: Document): Boolean {
        val location = document.location()
        val page = siteUri(location) ?: return false
        val heading = document.body().getElementsContainingOwnText(AGE_HEADING).any { element ->
            element.closest(HIDDEN) == null && HtmlUrlCleaner.cleanText(element.ownText()) == AGE_HEADING
        }
        return document.select("a[href]").any { anchor ->
            val uri = resolveSiteUri(location, anchor.attr("href")) ?: return@any false
            uri.isAgeLinkFor(page) &&
                anchor.closest(HIDDEN) == null && (heading || HtmlUrlCleaner.cleanText(anchor.text()) == AGE_CONFIRMATION)
        }
    }

    // Never follow the return target. It only identifies the gate for the current request.
    private fun URI.isAgeLinkFor(page: URI): Boolean {
        if (rawPath != "/age" || rawFragment != null) return false
        val query = rawQuery ?: return false
        val next = HtmlUrlCleaner.parseQueryPairs(query).singleOrNull()?.takeIf { it.first == "next" }?.second
            ?: return false
        if (next == "/") return true
        if (!isRoot(page) && watchLink(page) == null) return false
        val target = page.rawPath.ifEmpty { "/" } + page.rawQuery?.let { "?$it" }.orEmpty()
        return query == "next=$target" || next == target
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
