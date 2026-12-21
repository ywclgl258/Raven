package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

private const val HOST = "foamgirl.net"
private const val BASE_URL = "https://$HOST"
private const val MEDIA_HOST = "cdn.foamgirl.net"
private const val UPLOADS_URL = "https://$MEDIA_HOST/wp-content/uploads/"
private const val ORIGIN_PATTERN = "https://foamgirl\\.net"
private const val POSITIVE_NUMBER = "[1-9][0-9]*"
private const val ARCHIVE_PAGE_PATTERN = "/page/($POSITIVE_NUMBER)/?"
internal val FOAMGIRL_ARCHIVE_PAGE_PATH = Regex(ARCHIVE_PAGE_PATTERN)
internal val FOAMGIRL_POST_PATH = Regex("""/($POSITIVE_NUMBER)(?:_($POSITIVE_NUMBER))?\.html""")
internal val FOAMGIRL_LATEST_SECTION = SiteSectionSpec("latest", "最新写真", mediaKind = MediaKind.PHOTO)

private val DESCRIPTOR = SiteDescriptor(
    id = SiteId.FOAMGIRL,
    displayName = "FoamGirl",
    primaryKind = MediaKind.PHOTO,
    defaultHost = HOST,
    capabilities = setOf(
        SiteCapability.FEED,
        SiteCapability.EXPLORE,
        SiteCapability.SEARCH,
        SiteCapability.CHALLENGE_VERIFICATION,
    ),
    sections = listOf(FOAMGIRL_LATEST_SECTION),
    searchScopes = listOf(SearchScope.ALL),
    networkProfile = SiteNetworkProfile(
        referer = "$BASE_URL/",
        mediaReferer = "$BASE_URL/",
        mediaDomains = setOf(MEDIA_HOST),
        // Cloudflare answers OkHttp with its hard block page; the verified browser session does not.
        useBrowserChallengeHtml = true,
    ),
)

internal fun foamGirlArchiveUrl(page: Int, query: String? = null): String {
    RustParsers.request(212, {
        int(page)
        text(query?.trim().orEmpty())
    }) {
        val path = text()
        require(path.startsWith('/') && !path.startsWith("//"))
        BASE_URL + path
    }?.let { return it }
    val archive = if (page > 1) "$BASE_URL/page/$page" else "$BASE_URL/"
    return if (query.isNullOrBlank()) archive else "$archive?post_type=post&s=${HtmlUrlCleaner.encodeQueryParam(query.trim())}"
}

internal fun foamArchive(url: String): FeedRequest? {
    val uri = DESCRIPTOR.pageUriOrNull(url) ?: return null
    val path = uri.rawPath.orEmpty()
    val params = GalleryUrlUtils.queryParameters(uri)
    RustParsers.request(239, {
        text(path)
        flag(!uri.rawQuery.isNullOrBlank())
        text(params["post_type"].orEmpty())
        text(params["s"].orEmpty())
    }) {
        FeedRequest(
            DESCRIPTOR.id, section = FOAMGIRL_LATEST_SECTION.id,
            page = int().also { require(it > 0) }, query = text().ifBlank { null },
        )
    }?.let { return it }
    val page = if (path.isEmpty() || path == "/") 1
    else FOAMGIRL_ARCHIVE_PAGE_PATH.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val query = params["s"]?.trim()?.takeIf(String::isNotBlank)
    // Extra query params (utm, tracking) do not change the archive listing.
    if (!uri.rawQuery.isNullOrBlank() && (query == null || params["post_type"] != "post")) return null
    return FeedRequest(DESCRIPTOR.id, section = FOAMGIRL_LATEST_SECTION.id, page = page, query = query)
}

internal fun buildFoamGirlConfig() = PhotoSiteConfig(
    descriptor = DESCRIPTOR,
    detailLabels = { _, pages, blocks ->
        val label = if (blocks == 1) "仅预览 · 已加载 ${pages.size} 张" else "已加载 ${pages.size} 张 · $blocks 页正文"
        mapOf("galleryStatus" to label)
    },
    routeScheme = PhotoRouteScheme.WordPressPath(categoryQueryParam = null),
    postUrlRule = PostUrlRule(
        pathRegex = FOAMGIRL_POST_PATH,
        contentPageGroup = 2,
        canonicalBuilder = { base, match -> "$base/${match.groupValues[1]}.html" },
        postIdExtractor = { it.groupValues[1] },
        contentPageUrlBuilder = { canonical, page ->
            if (page <= 1) canonical else "${canonical.removeSuffix(".html")}_$page.html"
        },
    ),
    cardSpec = CardSpec(
        itemSelectors = listOf("#index_ajax_list > li.i_list"),
        linkSelectors = listOf(".case_info a.meta-title[href]"),
        thumbSelectors = listOf("a.thumb-srcbox > figure > img[data-original^=$UPLOADS_URL]"),
        requireThumbMatch = true,
        dateSelector = null,
        pageCountExtractor = { card, _ ->
            card.selectFirst(".postlist-imagenum > span")?.text()?.toIntOrNull()?.takeIf { it > 0 }
        },
        totalPagesExtractor = { doc ->
            val current = foamArchive(doc.location())
            doc.select("nav.navigation.pagination .nav-links a.page-numbers[href]").asSequence()
                .mapNotNull { foamArchive(it.absUrl("href")) }
                .filter { it.query == current?.query }
                .maxOfOrNull { it.page }
        },
    ),
    imageSpec = ImageExtractionSpec.DomImages(
        // Two live detail layouts: an old `#image_div` wrapper and a newer unwrapped
        // `div.content_left#content` container.
        containerSelectors = listOf("#image_div", "div.content_left#content", "div.content_left", "div.content"),
        imageSelector = """a.imageclick-imgbox[href~=(?i)^https://cdn\.foamgirl\.net/wp-content/uploads/[^?#\s]+\.(?:jpe?g|png|webp)$]""",
        // The image links carry the full-size URL. Keep the reader scoped to their hrefs.
        excludedContainerSelectors = ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS + "img",
        allowedUrlSubstrings = setOf(UPLOADS_URL),
        contentPageLinkSelector = ".nav-links.page_imges " +
            """a.page-numbers[href~=^(?:$ORIGIN_PATTERN)?/${POSITIVE_NUMBER}_$POSITIVE_NUMBER\.html$]""",
    ),
    metadataSpec = DetailMetadataSpec(
        preferH1Title = true,
        customMetadataExtractor = { _, _ -> ExtractedGalleryMetadata() },
        commentsExtractor = { emptyList() },
    ),
)
