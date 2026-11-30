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
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import org.jsoup.nodes.Document

/**
 * Everia (`https://everia.club`) photo-set archive plugin built declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - Dated WordPress post paths `/YYYY/MM/DD/<slug>[/<page>]/` with multi-page `div.page-links`.
 * - Homepage and regional gallery pages (`/<region>-gallery/`) render `div.rt-holder` cards,
 *   while WordPress search (`/?s=...`), `/tag/...`, and `/category/...` render OceanWP
 *   `article.blog-entry` / `article.post` cards; both layouts are supported seamlessly.
 * - External image CDNs rotate per post (`fujibox.top`, `karubox.top`, `airibox.top`, etc.), so BOTH
 *   `SiteNetworkProfile.mediaDomains` and `allowedUrlSubstrings` stay intentionally empty;
 *   scoping images to `figure img` excludes site logos and author avatars cleanly.
 */
class EveriaSitePlugin(
    httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = createConfig(),
        httpClient = httpClient,
    )

    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = engine
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine
    override val linkResolver: LinkResolver = engine

    companion object {
        private val DATED_POST_PATH_REGEX = Regex("^/(\\d{4}/\\d{2}/\\d{2}/[^/]+?)(?:/\\d+)?/?$")
        private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*Everia(?:\\.club)?\\s*$", RegexOption.IGNORE_CASE)

        private val SECTION_PATHS: Map<String, String> = mapOf(
            "japan" to "/japan-gallery",
            "korea" to "/korea-gallery",
            "china" to "/china-gallery",
            "thailand" to "/thailand-gallery",
            "cosplay" to "/cosplay-gallery",
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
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

        internal fun createConfig(): PhotoSiteConfig = PhotoSiteConfig(
            descriptor = DESCRIPTOR,
            routeScheme = PhotoRouteScheme.WordPressPath(
                sectionPaths = SECTION_PATHS,
            ),
            postUrlRule = PostUrlRule(
                pathRegex = DATED_POST_PATH_REGEX,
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
            ),
            cardSpec = CardSpec(
                itemSelectors = listOf("div.rt-holder", "article.blog-entry", "article.post"),
                linkSelectors = listOf("h3.entry-title a[href]", "h2.entry-title a[href]", "a.thumbnail-link[href]"),
                thumbSelectors = listOf("img.rt-img-responsive", "div.thumbnail img", "img"),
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
                relatedExtractor = ::extractRelatedGalleries,
            ),
        )

        private fun extractRelatedGalleries(
            doc: Document,
            baseUrl: String,
            @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
        ): List<MediaItem> = doc.select("#related-posts article, .related-posts article").mapNotNull { card ->
            val link = listOf("h3 a[href]", "h2 a[href]", "a[href]").firstNotNullOfOrNull { card.selectFirst(it) }
                ?: return@mapNotNull null
            val rawHref = link.absUrl("href").ifBlank { link.attr("href") }
            val resolved = GalleryUrlUtils.resolveAbsoluteUrl(rawHref, baseUrl) ?: return@mapNotNull null
            val uri = GalleryUrlUtils.parseUri(resolved) ?: return@mapNotNull null
            if (!uri.scheme.equals("https", ignoreCase = true)) return@mapNotNull null
            if (!DESCRIPTOR.matchesHost(uri.host.orEmpty())) return@mapNotNull null
            val match = DATED_POST_PATH_REGEX.matchEntire(uri.rawPath.orEmpty()) ?: return@mapNotNull null
            val datedPath = match.groupValues[1]
            val canonical = "${DESCRIPTOR.baseUrl}/$datedPath/"
            val postId = datedPath.substringAfterLast('/')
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
    }
}
