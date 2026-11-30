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
 * 4KUp (`https://4kup.net`) photo-set archive plugin built declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - GeneratePress single-page WordPress posts (`/<slug>/`) with images hosted on Blogger / Google
 *   CDNs (`blogger.googleusercontent.com`, `googleusercontent.com`, `lh*.ggpht.com`).
 * - Article `img[src]` uses `data:image/gif` placeholders while full-size images live on
 *   `a.thumb-photo[href]` (with thumbnails on `img[data-src]`), so anchor high-res fallback wins
 *   and gallery cover derives from the first extracted full-size image.
 * - Detail pages include related galleries under `.related-articles .related-article` ("YOU MAY LIKE")
 *   and standard WordPress `#comments` comment lists.
 */
class FourKupSitePlugin(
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
        private val POST_PATH_REGEX = Regex("^/([^/]+?)(?:/\\d+)?/?$")
        private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*4kUp(?:\\.net)?\\s*$", RegexOption.IGNORE_CASE)
        private val RESERVED_SEGMENTS: Set<String> = PostUrlRule.DEFAULT_RESERVED_SEGMENTS + setOf(
            "hot-of-week",
            "hot-of-month",
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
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
            ),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            networkProfile = SiteNetworkProfile(
                referer = "https://4kup.net/",
                mediaReferer = "https://4kup.net/",
                mediaDomains = setOf("blogger.googleusercontent.com", "googleusercontent.com", "ggpht.com"),
            ),
        )

        internal fun createConfig(): PhotoSiteConfig = PhotoSiteConfig(
            descriptor = DESCRIPTOR,
            routeScheme = PhotoRouteScheme.WordPressPath(),
            postUrlRule = PostUrlRule(
                pathRegex = POST_PATH_REGEX,
                canonicalBuilder = { baseUrl, match -> "$baseUrl/${match.groupValues[1]}/" },
                postIdExtractor = { match -> match.groupValues[1] },
                contentPageUrlBuilder = { canonical, page ->
                    if (page <= 1) canonical else "${canonical.trimEnd('/')}/$page/"
                },
                reservedFirstSegments = RESERVED_SEGMENTS,
            ),
            cardSpec = CardSpec(
                itemSelectors = listOf("div.generate-columns-container article"),
                linkSelectors = listOf("h2.entry-title a[href]"),
                thumbSelectors = listOf("div.post-thumbnail img", "img"),
                dateSelector = "time.entry-date",
            ),
            imageSpec = ImageExtractionSpec.DomImages(
                containerSelectors = listOf("div#gallery", "div.entry-content", "article"),
                imageSelector = "a.thumb-photo[href], img",
                allowedUrlSubstrings = setOf("googleusercontent.com", "ggpht.com"),
                preferAnchorHref = true,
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
        ): List<MediaItem> = doc.select(".related-articles .related-article").mapNotNull { card ->
            val link = card.selectFirst("a.post-image[href], a[href]") ?: return@mapNotNull null
            val rawHref = link.absUrl("href").ifBlank { link.attr("href") }
            val resolved = GalleryUrlUtils.resolveAbsoluteUrl(rawHref, baseUrl) ?: return@mapNotNull null
            val uri = GalleryUrlUtils.parseUri(resolved) ?: return@mapNotNull null
            if (!uri.scheme.equals("https", ignoreCase = true)) return@mapNotNull null
            if (!DESCRIPTOR.matchesHost(uri.host.orEmpty())) return@mapNotNull null
            val match = POST_PATH_REGEX.matchEntire(uri.rawPath.orEmpty()) ?: return@mapNotNull null
            val slug = match.groupValues[1]
            if (slug.lowercase() in RESERVED_SEGMENTS) return@mapNotNull null
            val canonical = "${DESCRIPTOR.baseUrl}/$slug/"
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
    }
}
