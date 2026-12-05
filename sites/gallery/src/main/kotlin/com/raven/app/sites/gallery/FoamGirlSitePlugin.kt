package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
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
import com.raven.app.core.sitespi.SitePlugin

/** FoamGirl's photo archive and paginated WordPress galleries. */
class FoamGirlSitePlugin(httpClient: HttpClientAdapter) : SitePlugin, FeedSource, LinkResolver {
    private val engine = WordPressPhotoEngine(createConfig(), httpClient)

    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = engine
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = engine.loadHome(language)

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val section = request.section?.trim().orEmpty()
        if ((section.isNotEmpty() && section != LATEST_SECTION.id) ||
            !request.query.isNullOrBlank() || !request.category.isNullOrBlank() ||
            request.scope != SearchScope.ALL ||
            (request.sort != FeedSort.DEFAULT && request.sort !in descriptor.feedSorts)
        ) {
            throw SiteException.Unsupported("FoamGirl 仅支持最新写真列表", id)
        }
        val (doc, fromCache) = engine.fetchDocument(archiveUrl(request.page))
        return engine.parseFeedDocument(doc, request, fromCache)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> archiveUrl(link.request.page)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !descriptor.matchesHost(uri.host.orEmpty()) ||
            uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)
        ) return null

        val path = uri.rawPath.orEmpty()
        if (POST_PATH.matches(path)) return engine.resolve(url)
        if (!uri.rawQuery.isNullOrEmpty()) return null
        val page = if (path.isEmpty() || path == "/") {
            1
        } else {
            ARCHIVE_PAGE_PATH.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        }
        return ResolvedLink.Feed(FeedRequest(id, section = LATEST_SECTION.id, page = page))
    }

    companion object {
        private const val HOST = "foamgirl.net"
        private const val BASE_URL = "https://$HOST"
        private const val MEDIA_HOST = "cdn.foamgirl.net"
        private const val UPLOADS_URL = "https://$MEDIA_HOST/wp-content/uploads/"
        private const val ORIGIN_PATTERN = "https://foamgirl\\.net"
        private const val POSITIVE_NUMBER = "[1-9][0-9]*"
        private const val ARCHIVE_PAGE_PATTERN = "/page/($POSITIVE_NUMBER)"
        private val ARCHIVE_PAGE_PATH = Regex(ARCHIVE_PAGE_PATTERN)
        private val POST_PATH = Regex("""/($POSITIVE_NUMBER)(?:_($POSITIVE_NUMBER))?\.html""")
        private val LATEST_SECTION = SiteSectionSpec("latest", "最新写真", mediaKind = MediaKind.PHOTO)

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId.FOAMGIRL,
            displayName = "FoamGirl",
            primaryKind = MediaKind.PHOTO,
            defaultHost = HOST,
            capabilities = setOf(SiteCapability.FEED, SiteCapability.EXPLORE),
            sections = listOf(LATEST_SECTION),
            searchScopes = emptyList(),
            networkProfile = SiteNetworkProfile(
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                mediaDomains = setOf(MEDIA_HOST),
            ),
        )

        private fun archiveUrl(page: Int): String = if (page > 1) "$BASE_URL/page/$page" else "$BASE_URL/"

        private fun createConfig() = PhotoSiteConfig(
            descriptor = DESCRIPTOR,
            routeScheme = PhotoRouteScheme.WordPressPath(categoryQueryParam = null),
            postUrlRule = PostUrlRule(
                pathRegex = POST_PATH,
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
                pagerLinkSelector = "nav.navigation.pagination .nav-links " +
                    "a.page-numbers[href~=^(?:$ORIGIN_PATTERN)?$ARCHIVE_PAGE_PATTERN$]",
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
    }
}
