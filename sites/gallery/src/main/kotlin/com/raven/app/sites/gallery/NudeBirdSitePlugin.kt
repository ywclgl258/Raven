package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin

class NudeBirdSitePlugin(httpClient: HttpClientAdapter) : SitePlugin, FeedSource, SearchSource, LinkResolver {
    private val engine = WordPressPhotoEngine(createConfig(), httpClient)

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = this
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = LATEST_SECTION.id, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id,
            heroItems = page.items.take(5),
            sections = listOf(FeedSection(LATEST_SECTION.id, LATEST_SECTION.title, items = page.items, seeAllRequest = request)),
            primaryFeedPage = page,
            fromCache = page.fromCache,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val archiveRequest = routeRequest(request)
            ?: throw SiteException.Unsupported("NudeBird 列表路由不可用", id)
        return engine.loadFeed(archiveRequest)
    }

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    // WordPressPath uses a mapped category to route to a custom latest archive.
    private fun routeRequest(request: FeedRequest): FeedRequest? {
        if (request.scope != SearchScope.ALL) return null
        if (!request.query.isNullOrBlank()) return request
        val category = request.category?.trim().orEmpty().ifBlank {
            request.section?.trim().orEmpty().ifBlank { LATEST_SECTION.id }
        }
        return request.copy(category = category).takeIf { CATEGORY_SLUG.matches(category) }
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> routeRequest(link.request)?.let(engine::resolveFeedUrl)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)) return null
        return when (val link = engine.resolve(url)) {
            is ResolvedLink.Gallery -> link
            is ResolvedLink.Feed -> {
                val path = if (link.request.query.isNullOrBlank()) ARCHIVE_PATH else SEARCH_PATH
                link.takeIf { path.matches(uri.rawPath.orEmpty()) }
            }
            else -> null
        }
    }

    companion object {
        private const val HOST = "nudebird.biz"
        private const val BASE_URL = "https://$HOST"
        private const val ORIGIN_PATTERN = """(?:(?:https:)?//nudebird\.biz)?"""
        private const val UPLOADS_PATH = "/wp-content/uploads/"
        private const val LATEST_PATH = "/latest-posts"
        private const val CATEGORY_SLUG_PATTERN = "[a-z0-9_-]+"
        private const val PAGE_PATH_PATTERN = "/page/[1-9][0-9]*"
        private const val ARCHIVE_PREFIX_PATTERN = "(?:$LATEST_PATH|/category/$CATEGORY_SLUG_PATTERN)"
        private val CATEGORY_SLUG = Regex(CATEGORY_SLUG_PATTERN)
        private val ARCHIVE_PATH = Regex("(?:$ARCHIVE_PREFIX_PATTERN(?:$PAGE_PATH_PATTERN)?)?/?")
        private val SEARCH_PATH = Regex("(?:$PAGE_PATH_PATTERN)?/?")
        // Accept percent-encoded non-ASCII bytes without allowing escaped route delimiters.
        private val POST_PATH = Regex("/((?:[a-z0-9_-]|%[89a-f][0-9a-f])+)/?", RegexOption.IGNORE_CASE)
        private val LATEST_SECTION = SiteSectionSpec("latest", "最新写真", mediaKind = MediaKind.PHOTO)
        private val CATEGORY_SECTIONS = listOf(
            "featured" to "精选",
            "cosplay" to "Cosplay",
            "sexy" to "Sexy",
            "lolita" to "Lolita",
            "hot-sister" to "Hot Sister",
        ).map { (slug, title) -> SiteSectionSpec(slug, title, category = slug, mediaKind = MediaKind.PHOTO) }

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.NUDEBIRD,
            displayName = "NudeBird",
            primaryKind = MediaKind.PHOTO,
            defaultHost = HOST,
            capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH),
            sections = listOf(LATEST_SECTION) + CATEGORY_SECTIONS,
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
            ),
        )

        private fun createConfig() = PhotoSiteConfig(
            descriptor = DESCRIPTOR,
            routeScheme = PhotoRouteScheme.WordPressPath(
                categoryQueryParam = null,
                sectionPaths = mapOf(LATEST_SECTION.id to LATEST_PATH),
            ),
            postUrlRule = PostUrlRule(
                pathRegex = POST_PATH,
                canonicalBuilder = { base, match -> "$base/${match.groupValues[1].lowercase()}/" },
                postIdExtractor = { it.groupValues[1] },
                contentPageUrlBuilder = { canonical, page ->
                    if (page != 1) throw SiteException.ParseError("NudeBird 图集页码超出范围", SiteId.NUDEBIRD)
                    canonical
                },
                reservedFirstSegments = PostUrlRule.DEFAULT_RESERVED_SEGMENTS + LATEST_PATH.removePrefix("/"),
            ),
            cardSpec = CardSpec(
                itemSelectors = listOf(".latestPost"),
                linkSelectors = listOf("h2.title.front-view-title a[href]"),
                thumbSelectors = listOf("img[data-lazy-src~=(?i)^$ORIGIN_PATTERN/(?!/)]"),
                requireThumbMatch = true,
                primaryContainerSelector = ".latest-posts.custom-page-temp",
                pagerLinkSelector = """a[href~=^$ORIGIN_PATTERN(?:$ARCHIVE_PREFIX_PATTERN)?$PAGE_PATH_PATTERN/?(?:\?s=[^#]+)?$]""",
            ),
            imageSpec = ImageExtractionSpec.DomImages(
                containerSelectors = listOf("article.article .entry-content .thecontent"),
                strictPrimaryContainer = true,
                // Two live shapes: `<p><a href=full><img></a>` (prefer the full-size href) and bare
                // `<p><img data-lazy-src|src>` photos. Match full-size anchors plus bare paragraph
                // images; anchor-wrapped thumbnails are already represented by their anchor match.
                imageSelector = """a[href~=(?i)^$ORIGIN_PATTERN$UPLOADS_PATH[^?#\s]+\.(?:jpe?g|png|webp|gif|avif|bmp)(?:\?[^#\s]*)?$]:not(.hide_img):not(.remove_img)""" +
                    """, p > img[data-lazy-src~=(?i)^$ORIGIN_PATTERN$UPLOADS_PATH], p > img[src~=(?i)^$ORIGIN_PATTERN$UPLOADS_PATH]""",
                excludedContainerSelectors = ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS +
                    listOf(".ads, .adsbygoogle, .advertisement"),
                allowedUrlSubstrings = setOf("$BASE_URL$UPLOADS_PATH"),
            ),
            metadataSpec = DetailMetadataSpec(
                preferH1Title = true,
                descriptionBuilder = { _, total, _ -> "可浏览 $total 张" },
            ),
        )
    }
}
