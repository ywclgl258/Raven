package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

/** GalleryEpic site descriptor, post URL rule, and declarative [PhotoSiteConfig] for the engine. */

private val GALLERY_EPIC_COSPLAY_PATH_REGEX = Regex("^/en/cosplay/(\\d+)/?$")
private val GALLERY_EPIC_TITLE_SUFFIX_REGEX = Regex("\\s*\\|\\s*Gallery\\s*Epic\\s*$", RegexOption.IGNORE_CASE)
private const val GALLERY_EPIC_CDN_IMAGE_PREFIX = "https://static.galleryepic.xyz/image/"

internal val GALLERY_EPIC_CARD_DATE_REGEX = Regex("\\b\\d{1,2}/\\d{1,2}/\\d{4}\\b")
internal val GALLERY_EPIC_COSER_LINK_REGEX = Regex("^/en/coser/(\\d+)/(\\d+)/?$")
internal val GALLERY_EPIC_CHARACTER_LINK_REGEX = Regex("^/en/character/(\\d+)/?$")
internal val GALLERY_EPIC_PARODY_LINK_REGEX = Regex("^/en/parody/(\\d+)/?$")
internal const val GALLERY_EPIC_DEFAULT_ASPECT_RATIO = 600f / 800f

private val COSERS_SECTION = SiteSectionSpec(
    id = "cosers",
    title = "Coser 索引",
    category = "cosers",
    defaultSort = FeedSort.NEWEST,
    mediaKind = MediaKind.PHOTO,
    isDirectory = true,
)

private val PARODIES_SECTION = SiteSectionSpec(
    id = "parodies",
    title = "作品系列",
    category = "parodies",
    defaultSort = FeedSort.NEWEST,
    mediaKind = MediaKind.PHOTO,
    isDirectory = true,
)

private val CHARACTERS_SECTION = SiteSectionSpec(
    id = "characters",
    title = "角色索引",
    category = "characters",
    defaultSort = FeedSort.NEWEST,
    mediaKind = MediaKind.PHOTO,
    isDirectory = true,
)

internal val GALLERY_EPIC_DESCRIPTOR: SiteDescriptor = SiteDescriptor(
    id = SiteId.GALLERYEPIC,
    displayName = "GalleryEpic",
    primaryKind = MediaKind.PHOTO,
    defaultHost = "galleryepic.com",
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.EXPLORE,
        SiteCapability.SEARCH,
        SiteCapability.DIRECTORY,
        SiteCapability.AUTHORS,
        SiteCapability.CHARACTERS,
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
        COSERS_SECTION,
        PARODIES_SECTION,
        CHARACTERS_SECTION,
    ),
    searchScopes = listOf(SearchScope.ALL, SearchScope.AUTHOR, SearchScope.CHARACTER),
    networkProfile = SiteNetworkProfile(
        referer = "https://galleryepic.com/",
        mediaReferer = "https://galleryepic.com/",
        mediaDomains = setOf("static.galleryepic.xyz"),
    ),
    featuredSectionIds = listOf(COSERS_SECTION.id, CHARACTERS_SECTION.id, PARODIES_SECTION.id, "latest"),
)

internal val galleryEpicPostRule = PostUrlRule(
    pathRegex = GALLERY_EPIC_COSPLAY_PATH_REGEX,
    canonicalBuilder = { baseUrl, match -> "$baseUrl/en/cosplay/${match.groupValues[1]}" },
    postIdExtractor = { match -> match.groupValues[1] },
    contentPageUrlBuilder = { canonical, _ -> canonical },
    reservedFirstSegments = emptySet(),
)

internal fun buildGalleryEpicConfig(): PhotoSiteConfig = PhotoSiteConfig(
    descriptor = GALLERY_EPIC_DESCRIPTOR,
    routeScheme = PhotoRouteScheme.GalleryEpicRoutes,
    postUrlRule = galleryEpicPostRule,
    cardSpec = CardSpec(
        itemSelectors = listOf("a[href^=/en/cosplay/]"),
        linkSelectors = emptyList(),
        thumbSelectors = listOf(
            "img[src*=static.galleryepic.xyz]",
            "img[data-src*=static.galleryepic.xyz]",
            "img[data-lazy-src*=static.galleryepic.xyz]",
        ),
        requireThumbMatch = true,
        dateSelector = null,
        dateExtractor = { card -> GALLERY_EPIC_CARD_DATE_REGEX.find(card.text())?.value },
        titleExtractor = ::extractCardTitle,
        pageCountExtractor = ::extractCardPageCount,
        defaultAspectRatio = GALLERY_EPIC_DEFAULT_ASPECT_RATIO,
        totalPagesExtractor = ::extractFeedTotalPages,
    ),
    imageSpec = ImageExtractionSpec.NextJsRscUuidPayload(
        cdnPrefix = GALLERY_EPIC_CDN_IMAGE_PREFIX,
    ),
    metadataSpec = DetailMetadataSpec(
        titleSuffixRegex = GALLERY_EPIC_TITLE_SUFFIX_REGEX,
        preferH1Title = true,
        preferOgImageCover = true,
        defaultCategoryLabel = "Cosplay",
        defaultAspectRatio = GALLERY_EPIC_DEFAULT_ASPECT_RATIO,
        descriptionBuilder = { doc, total, _ ->
            doc.selectFirst("meta[name=description]")?.attr("content")
                ?.let { GalleryUrlUtils.cleanHtmlText(it) }
                ?.takeIf { it.isNotBlank() }
                ?: "共 $total 张"
        },
        customMetadataExtractor = ::extractDlMetadata,
        relatedExtractor = ::extractRelatedCosplays,
    ),
    directoryConfig = DirectoryConfig(
        sections = listOf(COSERS_SECTION, PARODIES_SECTION, CHARACTERS_SECTION),
        isDirectorySearch = true,
        urlBuilder = ::buildDirectoryUrl,
        parser = ::parseDirectoryDocument,
        directoryTotalPages = ::extractDirectoryTotalPages,
    ),
)
