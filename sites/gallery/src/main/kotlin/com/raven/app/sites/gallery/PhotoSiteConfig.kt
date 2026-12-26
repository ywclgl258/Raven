package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Feed badge for works that embed playable video alongside photos. */
internal const val GALLERY_VIDEO_BADGE: String = "含视频"

/** Feed badge for works that contain video only. */
internal const val GALLERY_VIDEO_ONLY_BADGE: String = "视频"

/**
 * Declarative routing scheme for photo/gallery archives.
 */
sealed interface PhotoRouteScheme {
    /**
     * Standard WordPress `/page/N/` + `/?s=<query>` (Everia, 4KUp, Cosplaytele).
     *
     * [sectionPaths] maps section/category IDs to explicit non-`/category/` archive paths
     * (e.g., Everia's `"japan" to "/japan-gallery"`), which still paginate via `/page/N/`.
     */
    data class WordPressPath(
        val searchQueryParam: String = "s",
        val popularPath: String? = null,
        val categoryQueryParam: String? = "cat",
        val sectionPaths: Map<String, String> = emptyMap(),
    ) : PhotoRouteScheme

    /**
     * WordPress block query pagination (`?query-3-page=N`) with dedicated path-paged search
     * (`/search/<query>/page/N`) because query-string pagination on search returns page 1 (4KHD).
     */
    data class QueryParamWithPathSearch(
        val pageQueryParam: String = "query-3-page",
        val popularPath: String = "/pages/popular",
        val categoryPathPrefix: String = "/pages/",
        val searchPathPrefix: String = "/search/",
    ) : PhotoRouteScheme

    /**
     * Next.js path-segmented archive (`/en/cosplays/N`, `/en/coser/<id>/N`, `/en/character/<id>`,
     * `/en/parody/<id>`, `/en/cosers/N?coserName=<q>`) (GalleryEpic).
     */
    data object GalleryEpicRoutes : PhotoRouteScheme
}

/**
 * Declarative post URL canonicalization, stable ID extraction, and content-page routing.
 */
data class PostUrlRule(
    val pathRegex: Regex,
    val canonicalBuilder: (baseUrl: String, match: MatchResult) -> String,
    val postIdExtractor: (match: MatchResult) -> String,
    val contentPageUrlBuilder: (canonical: String, page: Int) -> String,
    val reservedFirstSegments: Set<String> = DEFAULT_RESERVED_SEGMENTS,
    val contentPageGroup: Int? = null,
) {
    internal fun canonicalUrl(url: String, descriptor: SiteDescriptor): String? =
        matchPost(url, descriptor)?.let { canonicalBuilder(descriptor.baseUrl, it) }

    internal fun extractPostId(canonicalUrl: String): String? {
        val uri = GalleryUrlUtils.parseUri(canonicalUrl) ?: return null
        val match = pathRegex.matchEntire(uri.rawPath.orEmpty()) ?: return null
        return postIdExtractor(match).takeIf { it.isNotBlank() }
    }

    internal fun decodePageIdentity(rawUrl: String, descriptor: SiteDescriptor): PhotoPageIdentity? =
        PhotoPageAddress.decode(descriptor, rawUrl) { canonicalUrl(it, descriptor) }?.takeIf {
            matchesContentPage(rawUrl, it.canonicalUrl, it.contentPage, descriptor)
        }

    internal fun matchesContentPage(url: String, canonical: String, page: Int, descriptor: SiteDescriptor): Boolean {
        val match = matchPost(url, descriptor) ?: return false
        val actualPage = contentPageGroup?.let { match.groups[it]?.value }?.let {
            it.toIntOrNull() ?: return false
        } ?: 1
        if (actualPage != page) return false
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        if (uri.port != -1 && uri.port != 443) return false
        val expectedPost = GalleryUrlUtils.parseUri(canonical) ?: return false
        val actualPost = GalleryUrlUtils.parseUri(canonicalBuilder(descriptor.baseUrl, match)) ?: return false
        if (postPath(actualPost.rawPath) != postPath(expectedPost.rawPath)) return false
        return HtmlUrlCleaner.parseQueryPairs(uri.rawQuery).none { (name, value) ->
            name in postQueryKeys || (name in pageQueryKeys && value.toIntOrNull() != page)
        }
    }

    private fun postPath(path: String): List<String> =
        path.trimEnd('/').split('/').map(HtmlUrlCleaner::decodePathSegment)

    internal fun matchPost(url: String, descriptor: SiteDescriptor): MatchResult? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || !uri.rawUserInfo.isNullOrEmpty()) return null
        if (!descriptor.matchesHost(uri.host?.lowercase() ?: return null)) return null
        val path = uri.rawPath.orEmpty()
        if (path.trim('/').substringBefore('/').lowercase() in reservedFirstSegments) return null
        return pathRegex.matchEntire(path)
    }

    internal fun relatedPost(link: Element, baseUrl: String, descriptor: SiteDescriptor): Pair<String, String>? {
        val href = link.absUrl("href").ifBlank { link.attr("href") }
        val url = GalleryUrlUtils.resolveAbsoluteUrl(href, baseUrl) ?: return null
        val match = matchPost(url, descriptor) ?: return null
        return canonicalBuilder(descriptor.baseUrl, match) to postIdExtractor(match)
    }

    companion object {
        private val postQueryKeys = setOf("p", "page_id", "attachment_id")
        private val pageQueryKeys = setOf("page", "paged")

        val DEFAULT_RESERVED_SEGMENTS: Set<String> = setOf(
            "page",
            "category",
            "tag",
            "search",
            "author",
            "feed",
            "comments",
            "wp-admin",
            "wp-json",
            "wp-content",
            "wp-login.php",
            "about",
            "contact",
            "privacy",
            "dmca",
            "faq",
        )
    }
}

/**
 * Declarative feed card scraping rules.
 */
data class CardSpec(
    val itemSelectors: List<String>,
    val linkSelectors: List<String>,
    val thumbSelectors: List<String> = listOf("img"),
    val requireThumbMatch: Boolean = false,
    val primaryContainerSelector: String? = null,
    val dateSelector: String? = "time",
    val dateExtractor: ((Element) -> String?)? = null,
    val viewsExtractor: ((Element) -> Long?)? = null,
    val titleExtractor: ((card: Element, link: Element) -> String)? = null,
    val pageCountExtractor: ((card: Element, title: String) -> Int?)? = null,
    val defaultAspectRatio: Float? = null,
    val pagerLinkSelector: String = "a[href*=page/], a[href*=query-3-page=], a.page-numbers, a.page-number, a[data-paged]",
    val totalPagesExtractor: ((Document) -> Int?)? = null,
    /** Optional per-card badge (e.g. video marker) surfaced as `MediaItem.extra["badge"]`. */
    val badgeExtractor: ((card: Element, title: String) -> String?)? = null,
)

/**
 * Declarative detail-page image extraction strategy.
 */
sealed interface ImageExtractionSpec {
    /**
     * DOM-based extraction inside the first matching container, with lazy-load attribute resolution,
     * `srcset` highest-res picking, optional parent `<a href>` high-res fallback, and ad/icon filtering.
     */
    data class DomImages(
        val containerSelectors: List<String>,
        val imageSelector: String = "img",
        val strictPrimaryContainer: Boolean = false,
        val excludedContainerSelectors: List<String> = DEFAULT_EXCLUDED_CONTAINERS,
        val allowedUrlSubstrings: Set<String> = emptySet(),
        val preferAnchorHref: Boolean = true,
        val originalAnchorSelector: String? = null,
        val contentPageLinkSelector: String = "",
    ) : ImageExtractionSpec

    /**
     * Next.js RSC Flight payload UUID extraction (GalleryEpic).
     * Reads full image UUID arrays from server payload rather than truncated HTML previews.
     */
    data class NextJsRscUuidPayload(
        val cdnPrefix: String,
    ) : ImageExtractionSpec

    companion object {
        val DEFAULT_EXCLUDED_CONTAINERS: List<String> = listOf(
            ".crp_related",
            ".related-posts",
            ".yarpp-related",
            ".jp-relatedposts",
            ".sharedaddy",
            ".download-box",
            ".infobox",
            "aside",
            "nav",
        )
    }
}

/**
 * Extracted structured metadata from a gallery detail document.
 */
data class ExtractedGalleryMetadata(
    val tags: List<TagRef> = emptyList(),
    val authors: List<AuthorRef> = emptyList(),
    val characters: List<TagRef> = emptyList(),
    val categories: List<TagRef> = emptyList(),
    val fileSizeLabel: String? = null,
)

/**
 * Declarative detail-page metadata extraction rules.
 */
data class DetailMetadataSpec(
    val titleSuffixRegex: Regex? = null,
    val preferH1Title: Boolean = false,
    val preferOgImageCover: Boolean = false,
    val defaultCategoryLabel: String = "写真",
    val defaultAspectRatio: Float? = null,
    val descriptionBuilder: ((doc: Document, totalImages: Int, contentPages: Int) -> String)? = null,
    val dateExtractor: ((doc: Document, canonicalUrl: String) -> String?)? = null,
    val customMetadataExtractor: ((doc: Document, baseUrl: String) -> ExtractedGalleryMetadata)? = null,
    val relatedExtractor: ((doc: Document, baseUrl: String, canonicalUrl: String) -> List<MediaItem>)? = null,
    val commentsExtractor: ((doc: Document) -> List<CommentItem>)? = null,
)

/**
 * Declarative directory support for sites exposing browsable indexes (e.g., GalleryEpic Coser/Series directories).
 */
data class DirectoryConfig(
    val sections: List<SiteSectionSpec>,
    val isDirectorySearch: Boolean = true,
    val urlBuilder: (baseUrl: String, section: String, page: Int, query: String?) -> String?,
    val parser: (doc: Document, descriptor: SiteDescriptor) -> List<DirectoryEntry>,
    val directoryTotalPages: ((doc: Document) -> Int?)? = null,
)

/**
 * Declarative specification folding any photo/gallery site into [WordPressPhotoEngine].
 */
data class PhotoSiteConfig(
    val descriptor: SiteDescriptor,
    val routeScheme: PhotoRouteScheme,
    val postUrlRule: PostUrlRule,
    val cardSpec: CardSpec,
    val imageSpec: ImageExtractionSpec,
    val metadataSpec: DetailMetadataSpec = DetailMetadataSpec(),
    val directoryConfig: DirectoryConfig? = null,
    val sortsForRequest: ((FeedRequest) -> List<FeedSort>)? = null,
    val restrictMediaHosts: Boolean = false,
    val allowCookies: Boolean = true,
    val indexedPageSizes: ((Document, String, Int) -> List<Int>?)? = null,
    val detailLabels: ((Document, List<GalleryPage>, Int) -> Map<String, String>)? = null,
    val embeddedVideoExtractor: ((doc: Document, canonicalUrl: String, articleTitle: String, coverUrl: String) -> List<MediaItem>)? = null,
) {
    internal fun allowsMedia(url: String): Boolean {
        if (!restrictMediaHosts) return true
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        val host = uri.host ?: return false
        val policy = if (descriptor.id == SiteId.EVERIA) EVERIA_RULE_MEDIA else descriptor
        return uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
            policy.matchesMediaHost(host)
    }
}
