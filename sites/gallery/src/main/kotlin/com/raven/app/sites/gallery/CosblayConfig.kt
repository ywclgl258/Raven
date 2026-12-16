package com.raven.app.sites.gallery

import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

private const val HOST = "cosblay.com"
private const val CDN_HOST = "c1.cosblay.com"
private const val BASE_URL = "https://$HOST"
private const val UPLOADS = "/wp-content/uploads/"
private const val POST_PATH_PATTERN = """^/(\d+)\.html(?:/(\d+))?/?$"""

private val POST_PATH = Regex(POST_PATH_PATTERN)
private val LATEST_SECTION = SiteSectionSpec("latest", "最新写真", mediaKind = MediaKind.PHOTO)
private val CATEGORY_SECTIONS = listOf(
    "cosplay" to "Cosplay",
    "european-photo-album" to "欧美写真",
    "pure-beauty" to "纯美写真",
).map { (slug, title) ->
    SiteSectionSpec(slug, title, category = slug, mediaKind = MediaKind.PHOTO)
}
private val SECTION_PATHS = CATEGORY_SECTIONS.associate { it.id to "/category/${it.id}" }

private val DESCRIPTOR = SiteDescriptor(
    id = SiteId.COSBLAY,
    displayName = "CosBlay",
    shortName = "CosBlay",
    primaryKind = MediaKind.PHOTO,
    supportedKinds = setOf(MediaKind.PHOTO),
    defaultHost = HOST,
    capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH),
    feedSorts = listOf(FeedSort.NEWEST),
    sections = listOf(LATEST_SECTION) + CATEGORY_SECTIONS,
    featuredSectionIds = listOf(LATEST_SECTION.id) + CATEGORY_SECTIONS.map { it.id },
    searchScopes = listOf(SearchScope.ALL),
    networkProfile = SiteNetworkProfile(
        userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
        referer = "$BASE_URL/",
        mediaReferer = "$BASE_URL/",
        mediaDomains = setOf(CDN_HOST),
    ),
)

internal fun buildCosblayConfig() = PhotoSiteConfig(
    descriptor = DESCRIPTOR,
    routeScheme = PhotoRouteScheme.WordPressPath(
        categoryQueryParam = null,
        sectionPaths = SECTION_PATHS,
    ),
    postUrlRule = PostUrlRule(
        pathRegex = POST_PATH,
        contentPageGroup = 2,
        canonicalBuilder = { base, match -> "$base/${match.groupValues[1]}.html" },
        postIdExtractor = { it.groupValues[1] },
        contentPageUrlBuilder = { canonical, page ->
            if (page <= 1) canonical else "$canonical/$page"
        },
    ),
    cardSpec = CardSpec(
        itemSelectors = listOf("div.inside-article"),
        linkSelectors = listOf("h2.entry-title a[href]"),
        thumbSelectors = listOf("div.post-image img.wp-post-image", "div.post-image img"),
        dateSelector = "time.entry-date",
    ),
    imageSpec = ImageExtractionSpec.DomImages(
        containerSelectors = listOf("div.entry-content"),
        imageSelector = """img[src*="cosblay.com$UPLOADS"]""",
        excludedContainerSelectors = ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS + listOf(
            ".code-block",
            ".ai-viewports",
            ".addtoany_share_save_container",
        ),
        allowedUrlSubstrings = setOf("cosblay.com$UPLOADS"),
        contentPageLinkSelector = ".post-page-numbers",
    ),
    metadataSpec = DetailMetadataSpec(
        preferH1Title = true,
    ),
)
