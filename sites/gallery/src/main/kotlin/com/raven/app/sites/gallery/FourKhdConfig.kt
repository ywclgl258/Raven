package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val CONTENT_PATH_REGEX = Regex("^/content/(\\d+)/([^/]+)\\.html(?:/(\\d+))?/?$")
private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*4KHD\\s*$", RegexOption.IGNORE_CASE)
private val DIGITS_REGEX = Regex("(\\d[\\d,]*)")
private const val PHOTOS_PER_PAGE = 20
private const val PAGE_SELECTOR = "ul.page-links li.numpages"
private const val DEFAULT_COVER_ASPECT_RATIO = 850f / 1158f

private val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
    id = SiteId.FOURKHD,
    displayName = "4KHD",
    shortName = "4KHD",
    primaryKind = MediaKind.PHOTO,
    supportedKinds = setOf(MediaKind.PHOTO),
    defaultHost = "www.4khd.com",
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.EXPLORE,
        SiteCapability.SEARCH,
        SiteCapability.TAGS,
        SiteCapability.RELATED,
    ),
    feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
    sections = listOf(
        SiteSectionSpec(
            id = "latest",
            title = "最新更新",
            subtitle = "刚发布的写真",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "popular",
            title = "热门写真",
            defaultSort = FeedSort.POPULAR,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "cosplay",
            title = "Cosplay",
            category = "cosplay",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "album",
            title = "写真集",
            category = "album",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
    ),
    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
    featuredSectionIds = listOf("popular", "latest", "cosplay", "album"),
    networkProfile = SiteNetworkProfile(
        referer = "https://www.4khd.com/",
        mediaReferer = "https://www.4khd.com/",
        mediaDomains = setOf("i0.wp.com", "pic.4khd.com"),
    ),
)

private val postRule = PostUrlRule(
    pathRegex = CONTENT_PATH_REGEX,
    contentPageGroup = 3,
    canonicalBuilder = { baseUrl, match ->
        "$baseUrl/content/${match.groupValues[1]}/${match.groupValues[2]}.html"
    },
    postIdExtractor = { match -> match.groupValues[2] },
    contentPageUrlBuilder = { canonical, page ->
        if (page <= 1) canonical else "$canonical/$page"
    },
    reservedFirstSegments = emptySet(),
)

internal fun buildFourKhdConfig(): PhotoSiteConfig = PhotoSiteConfig(
    descriptor = DESCRIPTOR,
    indexedPageSizes = ::fourKhdPageSizes,
    detailLabels = { _, pages, _ ->
        val loaded = pages.count { it.imageUrl.isNotEmpty() }
        mapOf("galleryStatus" to if (loaded < pages.size) "共 ${pages.size} 张 · 按需加载" else "已加载 $loaded 张")
    },
    routeScheme = PhotoRouteScheme.QueryParamWithPathSearch(
        pageQueryParam = "query-3-page",
        popularPath = "/pages/popular",
        categoryPathPrefix = "/pages/",
        searchPathPrefix = "/search/",
    ),
    postUrlRule = postRule,
    cardSpec = CardSpec(
        itemSelectors = listOf("li.wp-block-post", "li.post"),
        linkSelectors = listOf("h2.wp-block-post-title a[href]", "a[href*=/content/]"),
        thumbSelectors = listOf("figure img", "img"),
        dateSelector = "time",
        viewsExtractor = ::extractEyeViews,
        defaultAspectRatio = DEFAULT_COVER_ASPECT_RATIO,
        pagerLinkSelector = "a.page-numbers[href]",
        totalPagesExtractor = { doc ->
            doc.select("a.page-numbers[href]")
                .mapNotNull { it.text().trim().replace(",", "").toIntOrNull() }
                .filter { it > 0 }
                .maxOrNull()
        },
    ),
    imageSpec = ImageExtractionSpec.DomImages(
        containerSelectors = listOf("div.entry-content"),
        imageSelector = "img",
        allowedUrlSubstrings = setOf("pic.4khd.com", "/4KHD-beautifulGirls"),
        preferAnchorHref = true,
        contentPageLinkSelector = PAGE_SELECTOR,
    ),
    metadataSpec = DetailMetadataSpec(
        titleSuffixRegex = TITLE_SUFFIX_REGEX,
        defaultAspectRatio = DEFAULT_COVER_ASPECT_RATIO,
        descriptionBuilder = { _, total, pages -> "共 $total 张 · $pages 个内容分页" },
        relatedExtractor = ::extractFourKhdRelatedGalleries,
    ),
    sortsForRequest = ::supportedSortsFor,
)

// Index only contiguous, same-album links. Some exact multiples of 20 include an empty final page.
private fun fourKhdPageSizes(doc: Document, title: String, firstSize: Int): List<Int>? {
    if (firstSize != PHOTOS_PER_PAGE) return null
    val total = WordPressPhotoCardParser.extractPhotoCountFromTitle(title)?.takeIf { it in 1..10_000 } ?: return null
    val count = (total - 1) / PHOTOS_PER_PAGE + 1
    val canonical = postRule.canonicalUrl(doc.location(), DESCRIPTOR) ?: return null
    val links = doc.select(PAGE_SELECTOR)
    val possibleFooter = total % PHOTOS_PER_PAGE == 0 && links.size == count + 1
    if (links.size != count && !possibleFooter) return null
    if (!links[0].hasClass("current")) return null
    val valid = links.withIndex().all { (index, node) ->
        val page = index + 1
        val href = node.selectFirst("a[href]")?.absUrl("href").orEmpty()
        node.text().trim().toIntOrNull() == page &&
            (page == 1 || postRule.matchesContentPage(href, canonical, page, DESCRIPTOR))
    }
    return if (valid) List(count) { (total - it * PHOTOS_PER_PAGE).coerceAtMost(PHOTOS_PER_PAGE) } else null
}

private fun extractFourKhdRelatedGalleries(
    doc: Document,
    baseUrl: String,
    @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
): List<MediaItem> = doc.select("#basicE a[href*=/content/]").mapNotNull { anchor ->
    val (canonical, postId) = postRule.relatedPost(anchor, baseUrl, DESCRIPTOR) ?: return@mapNotNull null
    val img = anchor.selectFirst("img")
    val title = GalleryUrlUtils.cleanHtmlText(
        anchor.selectFirst("p")?.text().orEmpty()
            .ifBlank { anchor.text() }
            .ifBlank { img?.attr("alt").orEmpty() },
    )
    if (title.isBlank()) return@mapNotNull null
    val coverUrl = img?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }.orEmpty()
    MediaItem(
        siteId = SiteId.FOURKHD,
        id = postId,
        url = canonical,
        kind = MediaKind.PHOTO,
        title = title,
        coverUrl = coverUrl,
        coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img) ?: DEFAULT_COVER_ASPECT_RATIO,
        pageCount = WordPressPhotoCardParser.extractPhotoCountFromTitle(title),
    )
}

private fun supportedSortsFor(request: FeedRequest): List<FeedSort> = when {
    !request.query.isNullOrBlank() || !request.category.isNullOrBlank() -> listOf(FeedSort.NEWEST)
    request.section == "popular" -> listOf(FeedSort.POPULAR)
    !request.section.isNullOrBlank() && request.section != "latest" -> listOf(FeedSort.NEWEST)
    else -> listOf(FeedSort.NEWEST, FeedSort.POPULAR)
}

private fun extractEyeViews(card: Element): Long? {
    val icon = card.selectFirst(".eyeicon") ?: return null
    val siblingDigits = icon.nextSibling()?.toString()?.let { DIGITS_REGEX.find(it)?.groupValues?.get(1) }
    val ownParentDigits = icon.parent()?.ownText()?.let { DIGITS_REGEX.find(it)?.groupValues?.get(1) }
    val fallbackDigits = icon.parent()?.text()?.let { DIGITS_REGEX.find(it)?.groupValues?.get(1) }
    val raw = siblingDigits ?: ownParentDigits ?: fallbackDigits ?: return null
    return raw.replace(",", "").toLongOrNull()
}
