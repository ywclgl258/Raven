package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.numberedFeedPage
import java.net.URI
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Feed listing, card extraction, pagination, and empty-state parsing for [WordPressPhotoEngine].
 */
internal class WordPressPhotoCardParser(
    private val config: PhotoSiteConfig,
    private val routes: WordPressPhotoRoutes,
) {
    private val descriptor get() = config.descriptor
    private val siteId get() = descriptor.id

    private enum class Layout(val code: Int) {
        WORDPRESS(0), BLOCKS(1), TELE(2), FOAM(3), EPIC(4),
    }

    /** A complete native listing avoids constructing a second DOM on Android. */
    internal fun rustFeed(page: GalleryHttpPage, request: FeedRequest): FeedPage? {
        if (!RustParsers.available) return null
        val spec = config.cardSpec
        val layout = when (siteId) {
            SiteId.FOURKHD -> Layout.BLOCKS
            SiteId.COSPLAYTELE -> Layout.TELE
            SiteId.FOAMGIRL -> Layout.FOAM
            SiteId.GALLERYEPIC -> Layout.EPIC
            else -> Layout.WORDPRESS
        }
        val pager = when (layout) {
            Layout.FOAM -> "nav.navigation.pagination .nav-links a.page-numbers[href]"
            Layout.EPIC -> "a[href]"
            Layout.BLOCKS -> "a.page-numbers[href]"
            else -> spec.pagerLinkSelector
        }
        val foamSearch = layout == Layout.FOAM && !request.query.isNullOrBlank()
        return RustParsers.request(222, {
            int(if (foamSearch) 5 else layout.code)
            text(spec.primaryContainerSelector.orEmpty())
            strings(spec.itemSelectors)
            strings(spec.linkSelectors)
            strings(spec.thumbSelectors)
            int(if (spec.requireThumbMatch) 1 else 0)
            text(spec.dateSelector.orEmpty())
            text(pager)
            text(page.html)
        }) {
            val base = page.location.ifBlank { descriptor.baseUrl }
            val current = GalleryUrlUtils.parseUri(base)
            val header = int()
            if (header == -1 && foamSearch) return@request FeedPage(emptyList(), title = request.query, fromCache = page.fromCache)
            val empty = header == EMPTY_GALLERY_LISTING
            val navCount = if (empty) int() else header
            require(navCount in 0..80_000)
            val nav = List(navCount) { text() to int() }
            require(!empty || !hasRemaining())
            val total = when (layout) {
                Layout.EPIC -> epicFeedTotalPages(base, nav.map { it.first })
                Layout.FOAM -> {
                    val query = foamArchive(base)?.query
                    nav.mapNotNull { (href, _) -> GalleryUrlUtils.resolveAbsoluteUrl(href, base)?.let(::foamArchive) }
                        .filter { it.query == query }.maxOfOrNull { it.page }
                }
                else -> nav.mapNotNull { (href, number) ->
                    number.takeIf {
                        it > 0 && (layout == Layout.BLOCKS || current == null || anchorTargetsCurrentListing(href, current, base))
                    }
                }.maxOrNull()
            }
            val items = buildList {
                while (hasRemaining()) {
                    val href = text()
                    val title = GalleryUrlUtils.cleanHtmlText(text())
                    val date = GalleryUrlUtils.cleanHtmlText(text())
                    val count = int().takeIf { it > 0 }
                    val views = long().takeIf { it >= 0 }
                    val badge = GALLERY_VIDEO_BADGE.takeIf { int() == 1 }
                    val width = int()
                    val height = int()
                    val ratio = if (width > 0 && height > 0) width.toFloat() / height else spec.defaultAspectRatio
                    val cover = imageSources(base).firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
                        ?.takeIf(config::allowsMedia).orEmpty()
                    val tags = buildList {
                        repeat(int().also { require(it in 0..80_000) }) {
                            val namespace = text()
                            val slug = text()
                            val label = GalleryUrlUtils.cleanHtmlText(text())
                            if (label.isNotEmpty()) add(TagRef(slug, label, namespace))
                        }
                    }
                    if (title.isBlank()) continue
                    val absolute = GalleryUrlUtils.resolveAbsoluteUrl(href, base) ?: continue
                    val canonical = routes.canonicalizePostUrl(absolute) ?: continue
                    val id = routes.extractPostId(canonical) ?: continue
                    add(listingItem(id, canonical, title, cover, ratio, count, views, date.ifBlank { extractDatedUrlDate(canonical) }, tags, badge))
                }
            }.distinctBy { it.id }
            if (items.isEmpty() && !empty) null else numberedFeedPage(
                items, request.page.coerceAtLeast(1), total, routes.feedTitle(request), page.fromCache,
            )
        }
    }

    fun parseFeedDocument(doc: Document, request: FeedRequest, fromCache: Boolean = false): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val items = parseCards(doc)
        if (items.isEmpty() && !looksEmpty(doc)) {
            RavenLog.w(LOG_TAG, "${descriptor.id.value} listing returned no cards url=${LogRedactor.redactUrl(doc.location())}")
            throw SiteException.ParseError(
                message = "${descriptor.displayName} 未返回可识别的写真列表，站点结构可能已变化",
                siteId = siteId,
            )
        }
        val parsedTotal = parseTotalPages(doc)
        return numberedFeedPage(
            items = items,
            page = page,
            lastPage = parsedTotal,
            title = routes.feedTitle(request),
            fromCache = fromCache,
        )
    }

    fun parseCards(doc: Document): List<MediaItem> {
        val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
        val spec = config.cardSpec
        val scopedRoot = spec.primaryContainerSelector
            ?.takeIf { it.isNotBlank() }
            ?.let { doc.selectFirst(it) }
        // A declared container is authoritative: header/footer slider cards outside it must never
        // be mistaken for results (e.g. Cosplaytele empty search returned fake slider items).
        if (scopedRoot != null) return collectCards(scopedRoot, baseUrl)
        return collectCards(doc, baseUrl)
    }

    private fun collectCards(root: Element, baseUrl: String): List<MediaItem> {
        val elements = LinkedHashSet<Element>()
        for (selector in config.cardSpec.itemSelectors) {
            elements.addAll(root.select(selector))
        }
        return elements.mapNotNull { card -> parseSingleCard(card, baseUrl) }.distinctBy { it.id }
    }

    private fun parseSingleCard(card: Element, baseUrl: String): MediaItem? {
        val spec = config.cardSpec
        val link = if (card.tagName().equals("a", ignoreCase = true) && spec.linkSelectors.isEmpty()) {
            card
        } else {
            spec.linkSelectors.firstNotNullOfOrNull { card.selectFirst(it) }
        } ?: return null

        val rawHref = link.absUrl("href").ifBlank { link.attr("href") }
        val resolvedHref = GalleryUrlUtils.resolveAbsoluteUrl(rawHref, baseUrl) ?: return null
        val canonical = routes.canonicalizePostUrl(resolvedHref) ?: return null
        val postId = routes.extractPostId(canonical) ?: return null

        val thumbEl: Element? = spec.thumbSelectors.firstNotNullOfOrNull { card.selectFirst(it) }
            ?: if (spec.requireThumbMatch) return null else card.selectFirst("img")
        if (spec.requireThumbMatch && thumbEl == null) return null

        val title = spec.titleExtractor?.invoke(card, link)
            ?: GalleryUrlUtils.cleanHtmlText(link.text()).ifBlank {
                GalleryUrlUtils.cleanHtmlText(link.attr("title")).ifBlank {
                    GalleryUrlUtils.cleanHtmlText(link.attr("aria-label")).ifBlank {
                        GalleryUrlUtils.cleanHtmlText(thumbEl?.attr("alt").orEmpty())
                    }
                }
            }
        if (title.isBlank()) return null

        val coverUrl = if (thumbEl != null) {
            GalleryUrlUtils.extractImgElementUrl(thumbEl, baseUrl)?.takeIf(config::allowsMedia).orEmpty()
        } else {
            ""
        }
        val aspectRatio = GalleryUrlUtils.extractAspectRatio(thumbEl) ?: spec.defaultAspectRatio
        val views = spec.viewsExtractor?.invoke(card)
        val metadata = listingMetadata(card, title, canonical)
        val dateLabel = spec.dateExtractor?.invoke(card)?.takeIf { it.isNotBlank() }
            ?: spec.dateSelector?.takeIf { it.isNotBlank() }
                ?.let { card.selectFirst(it)?.text() }
                ?.let { GalleryUrlUtils.cleanHtmlText(it) }
                ?.takeIf { it.isNotBlank() }
            ?: metadata.date
        val pageCount = spec.pageCountExtractor?.invoke(card, title)
            ?: metadata.photoCount
        val cardTags = metadata.tags
        val badge = spec.badgeExtractor?.invoke(card, title)?.takeIf { it.isNotBlank() }

        return listingItem(postId, canonical, title, coverUrl, aspectRatio, pageCount, views, dateLabel, cardTags, badge)
    }

    private fun listingItem(
        postId: String,
        canonical: String,
        title: String,
        coverUrl: String,
        aspectRatio: Float?,
        pageCount: Int?,
        views: Long?,
        dateLabel: String?,
        cardTags: List<TagRef>,
        badge: String?,
    ): MediaItem {
        return MediaItem(
            siteId = siteId,
            id = postId,
            url = canonical,
            kind = descriptor.primaryKind,
            title = title,
            coverUrl = coverUrl,
            coverAspectRatio = aspectRatio,
            pageCount = pageCount,
            views = views,
            dateLabel = dateLabel,
            tags = cardTags,
            extra = buildMap {
                badge?.let { put("badge", it) }
                cardTags.firstOrNull { it.namespace == "category" }?.let { put("filter.分类", it.label) }
            },
        )
    }

    private data class ListingMetadata(val photoCount: Int?, val date: String?, val tags: List<TagRef>)

    private fun listingMetadata(card: Element, title: String, canonical: String): ListingMetadata =
        RustParsers.request(213, {
            text(title)
            text(canonical)
            strings(card.classNames())
            val anchors = card.select("a[rel~=tag], a[href*=/tag/]")
            int(anchors.size)
            anchors.forEach {
                text(it.attr("href"))
                text(GalleryUrlUtils.cleanHtmlText(it.text()))
            }
        }) {
            val count = int().takeIf { it > 0 }
            val date = text().takeIf(String::isNotEmpty)
            val tags = buildList {
                while (hasRemaining()) {
                    val namespace = text()
                    val slug = text()
                    val label = GalleryUrlUtils.cleanHtmlText(text()).trim()
                    if (label.isNotEmpty()) add(TagRef(slug, label, namespace))
                }
            }
            ListingMetadata(count, date, tags)
        } ?: ListingMetadata(extractPhotoCountFromTitle(title), extractDatedUrlDate(canonical), extractCardListingTags(card))

    private fun extractCardListingTags(card: Element): List<TagRef> {
        val result = ArrayList<TagRef>()
        val seen = HashSet<String>()
        fun addTag(slug: String, label: String, namespace: String) {
            val cleanSlug = slug.trim().lowercase(Locale.ROOT)
            val cleanLabel = GalleryUrlUtils.cleanHtmlText(label).trim()
            if (cleanSlug.isEmpty() || cleanLabel.isEmpty()) return
            if (seen.add("$namespace:$cleanSlug")) {
                result.add(TagRef(slug = cleanSlug, label = cleanLabel, namespace = namespace))
            }
        }
        for (className in card.classNames()) {
            when {
                className.startsWith("tag-") -> {
                    val slug = className.removePrefix("tag-").trim()
                    if (slug.isNotEmpty() && slug !in IGNORED_WP_TAG_CLASSES) {
                        addTag(slug, slug.replace('-', ' '), "tag")
                    }
                }
                className.startsWith("category-") -> {
                    val slug = className.removePrefix("category-").trim()
                    if (slug.isNotEmpty() && !slug.equals("uncategorized", ignoreCase = true)) {
                        addTag(slug, slug.replace('-', ' '), "category")
                    }
                }
            }
        }
        for (anchor in card.select("a[rel~=tag], a[href*=/tag/]")) {
            val label = GalleryUrlUtils.cleanHtmlText(anchor.text()).removePrefix("#").trim()
            val hrefSlug = anchor.attr("href")
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
                .substringAfterLast('/')
                .takeIf { it.isNotBlank() && !it.equals("tag", ignoreCase = true) }
            val slug = hrefSlug ?: label
            if (label.isNotEmpty()) {
                addTag(slug, label, "tag")
            }
        }
        return result
    }

    fun parseTotalPages(doc: Document): Int? {
        config.cardSpec.totalPagesExtractor?.let { return it(doc) }
        val current = doc.location().takeIf { it.isNotBlank() }?.let(GalleryUrlUtils::parseUri)
        val links = doc.select(config.cardSpec.pagerLinkSelector).filter { anchor ->
            current == null || anchorTargetsCurrentListing(
                anchor.absUrl("href").ifBlank { anchor.attr("href") }, current, doc.location(),
            )
        }
        RustParsers.request(214, {
            links.forEach { anchor ->
                text(anchor.attr("data-paged"))
                text(anchor.attr("href"))
                text(anchor.text())
            }
        }) { int() }?.let { return it.takeIf { page -> page > 0 } }
        return links.mapNotNull { anchor ->
            anchor.attr("data-paged").trim().toIntOrNull()?.takeIf { it > 0 }
                ?: PAGE_NUMBER_ATTR_REGEX.find(anchor.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
                ?: anchor.text().trim().replace(",", "").toIntOrNull()
        }.filter { it > 0 }.maxOrNull()
    }

    /** Rejects stray `page/` links that belong to other lists, tags, or post content pages. */
    private fun anchorTargetsCurrentListing(rawHref: String, current: URI, baseUrl: String): Boolean {
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(rawHref, baseUrl) ?: return false
        val uri = GalleryUrlUtils.parseUri(resolved) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (!descriptor.matchesHost(host)) return false
        if (paginationBasePath(uri) != paginationBasePath(current)) return false
        return queryWithoutPaging(uri) == queryWithoutPaging(current)
    }

    private fun paginationBasePath(uri: URI): String {
        val segments = GalleryUrlUtils.pathSegments(uri)
        val pageIdx = segments.indexOfLast { it.equals("page", ignoreCase = true) }
        val base = if (pageIdx >= 0 && pageIdx + 1 < segments.size && segments[pageIdx + 1].toIntOrNull() != null) {
            segments.subList(0, pageIdx)
        } else {
            segments
        }
        return base.joinToString("/").lowercase(Locale.ROOT)
    }

    private fun queryWithoutPaging(uri: URI): Map<String, String> =
        GalleryUrlUtils.queryParameters(uri)
            .filterKeys { it.lowercase(Locale.ROOT) !in PAGINATION_QUERY_KEYS }
            .mapValues { it.value.lowercase(Locale.ROOT) }

    fun looksEmpty(doc: Document): Boolean {
        if (doc.selectFirst(EMPTY_BLOCK_SELECTOR) != null) return true
        val text = doc.text()
        return EMPTY_PHRASES.any { text.contains(it, ignoreCase = true) }
    }

    companion object {
        private const val LOG_TAG = "PhotoEngine"
        private val IGNORED_WP_TAG_CLASSES: Set<String> = setOf("cloud", "link", "list", "links", "item")
        private val PAGE_NUMBER_ATTR_REGEX = Regex("(?:page/|query-3-page=|paged=\"?)(\\d+)")
        private val PAGINATION_QUERY_KEYS = setOf("paged", "page", "query-3-page")
        private const val EMPTY_BLOCK_SELECTOR =
            ".wp-block-query-no-results, .no-results, .search-no-results, .nothing-found"
        private val EMPTY_PHRASES = listOf(
            "nothing found",
            "no posts were found",
            "no results",
            "no data",
            "sorry, but nothing matched",
            "没有找到",
            "沒有找到",
            "找不到",
        )
        private val TITLE_PHOTO_COUNT_REGEX = Regex(
            "(?:(\\d+)\\s*(?:photos?|pics?|images?|张|張)|(?:\\[|\\(|\\s)(\\d+)\\s*P(?:\\]|\\)|\\b))",
            RegexOption.IGNORE_CASE,
        )
        private val DATED_URL_REGEX = Regex("/(20\\d{2})/(\\d{2})/(\\d{2})/")

        fun extractPhotoCountFromTitle(title: String): Int? {
            val match = TITLE_PHOTO_COUNT_REGEX.find(title) ?: return null
            val raw = match.groupValues[1].ifBlank { match.groupValues[2] }
            return raw.toIntOrNull()?.takeIf { it > 0 }
        }

        fun extractDatedUrlDate(url: String): String? {
            val match = DATED_URL_REGEX.find(url) ?: return null
            return "${match.groupValues[1]}-${match.groupValues[2]}-${match.groupValues[3]}"
        }
    }
}
