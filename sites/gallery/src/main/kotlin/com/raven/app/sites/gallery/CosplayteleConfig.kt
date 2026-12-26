package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

/** Cosplaytele site descriptor, post URL rule, and declarative [PhotoSiteConfig] for the engine. */

internal val COSPLAYTELE_DESCRIPTOR: SiteDescriptor = SiteDescriptor(
    id = SiteId.COSPLAYTELE,
    displayName = "Cosplaytele",
    shortName = "Cosplaytele",
    primaryKind = MediaKind.PHOTO,
    supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
    defaultHost = "cosplaytele.com",
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.EXPLORE,
        SiteCapability.SEARCH,
        SiteCapability.DIRECTORY,
        SiteCapability.TAGS,
        SiteCapability.AUTHORS,
        SiteCapability.CHARACTERS,
        SiteCapability.RELATED,
        SiteCapability.DUAL_MEDIA,
        SiteCapability.STREAM_QUALITIES,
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
            id = "cosplay",
            title = "Cosplay",
            category = "cosplay",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "cosplay-ero",
            title = "Cosplay Ero",
            category = "cosplay-ero",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "cosplay-nudee",
            title = "Cosplay Nude",
            category = "cosplay-nudee",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec(
            id = "video-cosplayyy",
            title = "含视频写真",
            subtitle = "带内嵌 Cossora 视频的写真",
            category = "video-cosplayyy",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.PHOTO,
        ),
        SiteSectionSpec("best-cosplayer", "Coser 排行", isDirectory = true),
        SiteSectionSpec("explore-categories", "分类探索", isDirectory = true),
        SiteSectionSpec("top-search", "热门搜索", isDirectory = true),
    ),
    searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
    networkProfile = SiteNetworkProfile(
        referer = "https://cosplaytele.com/",
        mediaReferer = "https://cosplaytele.com/",
        apiHosts = setOf("cossora.stream", "www.cossora.stream"),
        mediaDomains = setOf("cossora.stream"),
    ),
)

private val POST_PATH_REGEX = Regex("^/([^/]+?)(?:/(\\d+))?/?$")
private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*Cosplaytele(?:\\.com)?\\s*$", RegexOption.IGNORE_CASE)
private val RESERVED_SEGMENTS: Set<String> = PostUrlRule.DEFAULT_RESERVED_SEGMENTS + setOf(
    "24-hours",
    "3-day",
    "7-day",
    "best-cosplayer",
    "explore-categories",
    "top-search",
)

internal val cosplaytelePostRule = PostUrlRule(
    pathRegex = POST_PATH_REGEX,
    contentPageGroup = 2,
    canonicalBuilder = { baseUrl, match -> "$baseUrl/${match.groupValues[1]}/" },
    postIdExtractor = { match -> match.groupValues[1] },
    contentPageUrlBuilder = { canonical, page ->
        if (page <= 1) canonical else "${canonical.trimEnd('/')}/$page/"
    },
    reservedFirstSegments = RESERVED_SEGMENTS,
)

internal val cosplayteleVideoExtractor = ::extractEmbeddedVideoItems

internal fun buildCosplayteleConfig(): PhotoSiteConfig = PhotoSiteConfig(
    descriptor = COSPLAYTELE_DESCRIPTOR,
    routeScheme = PhotoRouteScheme.WordPressPath(),
    postUrlRule = cosplaytelePostRule,
    cardSpec = CardSpec(
        itemSelectors = listOf("div.col.post-item"),
        linkSelectors = listOf("h5.post-title a[href]", "a.plain[href]"),
        thumbSelectors = listOf("img.wp-post-image", "img"),
        primaryContainerSelector = "main",
        dateSelector = "time",
        badgeExtractor = ::extractVideoBadge,
    ),
    imageSpec = ImageExtractionSpec.DomImages(
        // Strict #gallery-1 isolation: prevents trailing .crp_related thumbnails from mixing into the set.
        containerSelectors = listOf("div#gallery-1", "div.entry-content", "article"),
        imageSelector = "figure a[href], img",
        strictPrimaryContainer = true,
        allowedUrlSubstrings = setOf("cosplaytele.com/wp-content/uploads"),
        preferAnchorHref = true,
    ),
    metadataSpec = DetailMetadataSpec(
        titleSuffixRegex = TITLE_SUFFIX_REGEX,
        customMetadataExtractor = ::extractCosplayteleMetadata,
        relatedExtractor = ::extractRelatedGalleries,
    ),
    embeddedVideoExtractor = cosplayteleVideoExtractor,
)
