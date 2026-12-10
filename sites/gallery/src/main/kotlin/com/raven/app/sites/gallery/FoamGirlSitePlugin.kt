package com.raven.app.sites.gallery

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin

/** FoamGirl's photo archive and paginated WordPress galleries. */
class FoamGirlSitePlugin(httpClient: HttpClientAdapter) : SitePlugin, FeedSource, LinkResolver {
    private val engine = WordPressPhotoEngine(buildFoamGirlConfig(), httpClient)

    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = this
    override val gallerySource: GallerySource = engine
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = engine.loadHome(language)

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val section = request.section?.trim().orEmpty()
        if ((section.isNotEmpty() && section != FOAMGIRL_LATEST_SECTION.id) ||
            !request.query.isNullOrBlank() || !request.category.isNullOrBlank() ||
            request.scope != SearchScope.ALL ||
            (request.sort != FeedSort.DEFAULT && request.sort !in descriptor.feedSorts)
        ) {
            throw SiteException.Unsupported("FoamGirl 仅支持最新写真列表", id)
        }
        val (doc, fromCache) = engine.fetchDocument(foamGirlArchiveUrl(request.page))
        return engine.parseFeedDocument(doc, request, fromCache)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> foamGirlArchiveUrl(link.request.page)
        else -> null
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !descriptor.matchesHost(uri.host.orEmpty()) ||
            uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)
        ) return null

        val path = uri.rawPath.orEmpty()
        if (FOAMGIRL_POST_PATH.matches(path)) return engine.resolve(url)
        if (!uri.rawQuery.isNullOrEmpty()) return null
        val page = if (path.isEmpty() || path == "/") {
            1
        } else {
            FOAMGIRL_ARCHIVE_PAGE_PATH.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        }
        return ResolvedLink.Feed(FeedRequest(id, section = FOAMGIRL_LATEST_SECTION.id, page = page))
    }

}
