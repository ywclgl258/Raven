package com.raven.app.sites.gallery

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

private val DATED_POST_PATH_REGEX = Regex("^/(\\d{4}/\\d{2}/\\d{2}/[^/]+?)(?:/(\\d+))?/?$")
private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*Everia(?:\\.club)?\\s*$", RegexOption.IGNORE_CASE)

private val SECTION_PATHS: Map<String, String> = mapOf(
    "japan" to "/japan-gallery",
    "korea" to "/korea-gallery",
    "china" to "/china-gallery",
    "thailand" to "/thailand-gallery",
    "cosplay" to "/cosplay-gallery",
)

private val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
    id = SiteId.EVERIA,
    displayName = "Everia",
    shortName = "Everia",
    primaryKind = MediaKind.PHOTO,
    supportedKinds = setOf(MediaKind.PHOTO),
    defaultHost = "everia.club",
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.EXPLORE,
        SiteCapability.SEARCH,
        SiteCapability.TAGS,
        SiteCapability.RELATED,
    ),
    feedSorts = listOf(FeedSort.NEWEST),
    sections = listOf(
        SiteSectionSpec(
            id = "latest",
            title = "最新更新",
            subtitle = "刚发布的写真",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "japan",
            title = "日本写真",
            category = "japan",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "korea",
            title = "韩国写真",
            category = "korea",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "china",
            title = "中国写真",
            category = "china",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "thailand",
            title = "泰国写真",
            category = "thailand",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "cosplay",
            title = "Cosplay",
            category = "cosplay",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
    ),
    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
    networkProfile = SiteNetworkProfile(
        referer = "https://everia.club/",
        mediaReferer = "https://everia.club/",
        // External image CDN hosts rotate per post (fujibox.top, karubox.top, ...).
        mediaDomains = emptySet(),
    ),
)

// Signed selectors can move to a different node. They cannot grant that node a
// new image origin. Keep this policy separate from the built-in CDN discovery.
internal val EVERIA_RULE_MEDIA = DESCRIPTOR.copy(
    networkProfile = DESCRIPTOR.networkProfile.copy(mediaDomains = setOf("fujibox.top", "karubox.top", "airibox.top")),
)

private val postRule = PostUrlRule(
    pathRegex = DATED_POST_PATH_REGEX,
    contentPageGroup = 2,
    canonicalBuilder = { baseUrl, match -> "$baseUrl/${match.groupValues[1]}/" },
    postIdExtractor = { match -> match.groupValues[1].substringAfterLast('/') },
    contentPageUrlBuilder = { canonical, page ->
        if (page <= 1) canonical else "${canonical.trimEnd('/')}/$page/"
    },
    reservedFirstSegments = PostUrlRule.DEFAULT_RESERVED_SEGMENTS + setOf(
        "japan-gallery",
        "korea-gallery",
        "china-gallery",
        "thailand-gallery",
        "cosplay-gallery",
    ),
)

internal fun buildEveriaConfig(): PhotoSiteConfig = PhotoSiteConfig(
    descriptor = DESCRIPTOR,
    allowCookies = false,
    detailLabels = { _, _, _ -> mapOf("tagScope" to "全站标签") },
    routeScheme = PhotoRouteScheme.WordPressPath(
        sectionPaths = SECTION_PATHS,
    ),
    postUrlRule = postRule,
    cardSpec = CardSpec(
        itemSelectors = listOf("div.rt-holder", "article.blog-entry", "article.post"),
        linkSelectors = listOf("h3.entry-title a[href]", "h2.entry-title a[href]", "a.thumbnail-link[href]"),
        thumbSelectors = listOf("img.rt-img-responsive", "div.thumbnail img", "img"),
        // Sidebar "recent/featured" widgets repeat the card markup outside the archive column;
        // scoping to the main column keeps empty searches from returning those fake items.
        primaryContainerSelector = "#main, main",
        dateSelector = "time",
    ),
    imageSpec = ImageExtractionSpec.DomImages(
        containerSelectors = listOf("div.entry-content", "article"),
        imageSelector = "figure img",
        allowedUrlSubstrings = emptySet(),
        preferAnchorHref = true,
        contentPageLinkSelector = "div.page-links span.post-page-numbers, div.page-links a.post-page-numbers",
    ),
    metadataSpec = DetailMetadataSpec(
        titleSuffixRegex = TITLE_SUFFIX_REGEX,
        relatedExtractor = ::extractEveriaRelatedGalleries,
    ),
)

private fun extractEveriaRelatedGalleries(
    doc: Document,
    baseUrl: String,
    @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
): List<MediaItem> = doc.select("#related-posts article, .related-posts article").mapNotNull { card ->
    val link = listOf("h3 a[href]", "h2 a[href]", "a[href]").firstNotNullOfOrNull { card.selectFirst(it) }
        ?: return@mapNotNull null
    val (canonical, postId) = postRule.relatedPost(link, baseUrl, DESCRIPTOR) ?: return@mapNotNull null
    val img = card.selectFirst("img")
    val title = GalleryUrlUtils.cleanHtmlText(
        link.text().ifBlank { link.attr("title") }.ifBlank { img?.attr("alt").orEmpty() },
    )
    if (title.isBlank()) return@mapNotNull null
    val coverUrl = img?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }.orEmpty()
    MediaItem(
        siteId = SiteId.EVERIA,
        id = postId,
        url = canonical,
        kind = MediaKind.PHOTO,
        title = title,
        coverUrl = coverUrl,
        coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img),
        dateLabel = WordPressPhotoCardParser.extractDatedUrlDate(canonical),
        pageCount = WordPressPhotoCardParser.extractPhotoCountFromTitle(title),
    )
}
