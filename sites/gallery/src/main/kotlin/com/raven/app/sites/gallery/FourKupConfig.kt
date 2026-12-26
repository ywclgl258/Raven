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

private val POST_PATH_REGEX = Regex("^/([^/]+?)(?:/(\\d+))?/?$")
private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*4kUp(?:\\.net)?\\s*$", RegexOption.IGNORE_CASE)
private val RESERVED_SEGMENTS: Set<String> = PostUrlRule.DEFAULT_RESERVED_SEGMENTS + setOf(
    "models",
    "hot-of-week",
    "hot-of-month",
)

private val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
    id = SiteId.FOURKUP,
    displayName = "4KUp",
    shortName = "4KUp",
    primaryKind = MediaKind.PHOTO,
    supportedKinds = setOf(MediaKind.PHOTO),
    defaultHost = "4kup.net",
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.EXPLORE,
        SiteCapability.SEARCH,
        SiteCapability.DIRECTORY,
        SiteCapability.TAGS,
        SiteCapability.RELATED,
        SiteCapability.COMMENTS,
        SiteCapability.LISTING_TAGS,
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
            id = "coser",
            title = "Cosplay",
            category = "coser",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "chinese",
            title = "国风写真",
            category = "chinese",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "japanese",
            title = "日系写真",
            category = "japanese",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "korean",
            title = "韩系写真",
            category = "korean",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "ai-enhanced",
            title = "AI 增强",
            category = "ai-enhanced",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "asian",
            title = "亚洲",
            category = "asian",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "european",
            title = "欧美",
            category = "european",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "vietnamese",
            title = "越南",
            category = "vietnamese",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
    ).map { section ->
        if (section.id == "latest") section else section.copy(
            groupTitle = if (section.id in setOf("asian", "european", "vietnamese")) "地区" else "风格",
        )
    } + SiteSectionSpec("models", "模特目录", isDirectory = true),
    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
    networkProfile = SiteNetworkProfile(
        referer = "https://4kup.net/",
        mediaReferer = "https://4kup.net/",
        mediaDomains = setOf("blogger.googleusercontent.com", "googleusercontent.com", "ggpht.com"),
    ),
)

private val postRule = PostUrlRule(
    pathRegex = POST_PATH_REGEX,
    contentPageGroup = 2,
    canonicalBuilder = { baseUrl, match -> "$baseUrl/${match.groupValues[1]}/" },
    postIdExtractor = { match -> match.groupValues[1] },
    contentPageUrlBuilder = { canonical, page ->
        if (page <= 1) canonical else "${canonical.trimEnd('/')}/$page/"
    },
    reservedFirstSegments = RESERVED_SEGMENTS,
)

internal fun fourKupLabels(ai: Boolean, total: Int, full: Int): Map<String, String> {
    val source = if (ai) "AI 增强 · " else ""
    return mapOf("galleryStatus" to "${source}$full 张灯箱原图 · ${total - full} 张仅预览")
}

internal fun buildFourKupConfig(): PhotoSiteConfig = PhotoSiteConfig(
    descriptor = DESCRIPTOR,
    restrictMediaHosts = true,
    detailLabels = { doc, pages, _ ->
        val ai = doc.selectFirst("a[href*=/category/ai-enhanced/], article.category-ai-enhanced") != null
        fourKupLabels(ai, pages.size, pages.count { it.originalImageUrl != null })
    },
    routeScheme = PhotoRouteScheme.WordPressPath(),
    postUrlRule = postRule,
    cardSpec = CardSpec(
        itemSelectors = listOf("div.generate-columns-container article", "main article"),
        linkSelectors = listOf("h2.entry-title a[href]"),
        thumbSelectors = listOf("div.post-thumbnail img", "img"),
        dateSelector = "time.entry-date",
    ),
    imageSpec = ImageExtractionSpec.DomImages(
        containerSelectors = listOf("div#gallery", "div.entry-content", "article"),
        imageSelector = "a.thumb-photo[href], img",
        originalAnchorSelector = "a.thumb-photo[href]",
        allowedUrlSubstrings = setOf("googleusercontent.com", "ggpht.com"),
        preferAnchorHref = true,
    ),
    metadataSpec = DetailMetadataSpec(
        titleSuffixRegex = TITLE_SUFFIX_REGEX,
        relatedExtractor = ::extractFourKupRelatedGalleries,
    ),
)

private fun extractFourKupRelatedGalleries(
    doc: Document,
    baseUrl: String,
    @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
): List<MediaItem> = doc.select(".related-articles .related-article").mapNotNull { card ->
    val link = card.selectFirst("a.post-image[href], a[href]") ?: return@mapNotNull null
    val (canonical, slug) = postRule.relatedPost(link, baseUrl, DESCRIPTOR) ?: return@mapNotNull null
    val img = card.selectFirst("img")
    val textLink = card.select("a[href]").firstOrNull { it.text().isNotBlank() }
    val title = GalleryUrlUtils.cleanHtmlText(
        textLink?.text().orEmpty()
            .ifBlank { link.attr("title") }
            .ifBlank { img?.attr("alt").orEmpty() },
    )
    if (title.isBlank()) return@mapNotNull null
    val coverUrl = img?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }.orEmpty()
    MediaItem(
        siteId = SiteId.FOURKUP,
        id = slug,
        url = canonical,
        kind = MediaKind.PHOTO,
        title = title,
        coverUrl = coverUrl,
        coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img),
        pageCount = WordPressPhotoCardParser.extractPhotoCountFromTitle(title),
    )
}
