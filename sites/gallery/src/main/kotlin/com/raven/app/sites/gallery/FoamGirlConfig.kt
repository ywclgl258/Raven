package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import java.util.Optional

private const val HOST = "foamgirl.net"
private const val BASE_URL = "https://$HOST"
private const val MEDIA_HOST = "cdn.foamgirl.net"
private const val UPLOADS_URL = "https://$MEDIA_HOST/wp-content/uploads/"
private const val ORIGIN_PATTERN = "https://foamgirl\\.net"
private const val POSITIVE_NUMBER = "[1-9][0-9]*"
internal val FOAMGIRL_POST_PATH = Regex("""/($POSITIVE_NUMBER)(?:_($POSITIVE_NUMBER))?\.html""")
internal val FOAMGIRL_LATEST_SECTION = SiteSectionSpec("latest", "最新写真", mediaKind = MediaKind.PHOTO)

private val archives = listOf(
    SiteSectionSpec("chinese", "中国写真"),
    SiteSectionSpec("japan", "日本写真"),
    SiteSectionSpec("korea", "韩国写真"),
    SiteSectionSpec("thailand", "泰国写真"),
    SiteSectionSpec("cosplay", "Cosplay"),
)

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
    sections = listOf(FOAMGIRL_LATEST_SECTION) + archives,
    searchScopes = listOf(SearchScope.ALL),
    networkProfile = SiteNetworkProfile(
        referer = "$BASE_URL/",
        mediaReferer = "$BASE_URL/",
        mediaDomains = setOf(MEDIA_HOST),
        // Cloudflare answers OkHttp with its hard block page; the verified browser session does not.
        useBrowserChallengeHtml = true,
    ),
)

internal fun foamGirlArchiveUrl(page: Int, query: String? = null, section: String? = null): String {
    val archive = section?.takeUnless { it.isBlank() || it == FOAMGIRL_LATEST_SECTION.id }
    if (archive != null && (archives.none { it.id == archive } || !query.isNullOrBlank())) {
        throw com.raven.app.core.model.SiteException.Unsupported("不支持的写真分类或搜索条件", DESCRIPTOR.id)
    }
    return checkNotNull(RustParsers.request(212, {
        int(page)
        text(query?.trim().orEmpty())
    }) {
        val path = text()
        require(path.startsWith('/') && !path.startsWith("//"))
        if (archive == null) BASE_URL + path else "$BASE_URL/$archive" + path.removeSuffix("/")
    }) { "Rust op 212 unavailable" }
}

internal fun foamArchive(url: String): FeedRequest? {
    val uri = DESCRIPTOR.pageUriOrNull(url) ?: return null
    val rawPath = uri.rawPath.orEmpty()
    val archive = archives.find { rawPath == "/${it.id}" || rawPath.startsWith("/${it.id}/") }
    if (archive != null && !uri.rawQuery.isNullOrBlank()) return null
    val path = if (archive == null) rawPath else rawPath.removePrefix("/${archive.id}")
    val params = GalleryUrlUtils.queryParameters(uri)
    return checkNotNull(RustParsers.request(239, {
        text(path)
        flag(!uri.rawQuery.isNullOrBlank())
        text(params["post_type"].orEmpty())
        text(params["s"].orEmpty())
    }) {
        val page = int().also { require(it >= 0) }
        if (page == 0) return@request Optional.empty<FeedRequest>()
        Optional.of(FeedRequest(
            DESCRIPTOR.id, section = archive?.id ?: FOAMGIRL_LATEST_SECTION.id,
            page = page, query = text().ifBlank { null },
        ))
    }) { "Rust op 239 unavailable" }.orElse(null)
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
                .filter { it.query == current?.query && it.section == current?.section }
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
