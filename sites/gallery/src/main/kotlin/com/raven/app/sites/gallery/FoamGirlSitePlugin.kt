package com.raven.app.sites.gallery

import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.sitespi.pageUriOrNull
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
import org.jsoup.nodes.Document

/** FoamGirl's photo archive and paginated WordPress galleries. */
class FoamGirlSitePlugin(httpClient: HttpClientAdapter) : SitePlugin, FeedSource, SearchSource, LinkResolver {
    private val engine = WordPressPhotoEngine(buildFoamGirlConfig(), httpClient)

    override val descriptor: SiteDescriptor = engine.descriptor
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val feedSource: FeedSource = this
    override val searchSource: SearchSource = this

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(emptyList()) else loadFeed(request)

    override fun supportedSearchSorts(scope: SearchScope) = descriptor.feedSorts
    override suspend fun workFeatures() = slideshowFeatures
    override val gallerySource: GallerySource = engine
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = engine.loadHome(language)

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val section = request.section?.trim().orEmpty()
        if ((section.isNotEmpty() && section != FOAMGIRL_LATEST_SECTION.id) ||
            !request.category.isNullOrBlank() ||
            request.scope != SearchScope.ALL ||
            (request.sort != FeedSort.DEFAULT && request.sort !in descriptor.feedSorts)
        ) {
            throw SiteException.Unsupported("FoamGirl 仅支持最新写真和关键词搜索", id)
        }
        val url = foamGirlArchiveUrl(request.page, request.query)
        val source = engine.fetchPage(url)
        if (foamArchive(source.location) != foamArchive(url)) {
            throw SiteException.ParseError("FoamGirl 返回了其他搜索条件或页码", id)
        }
        engine.cardParser.rustFeed(source, request)?.let { return it }
        val doc = source.document()
        if (!request.query.isNullOrBlank() && foamGirlEmptyResult(doc)) {
            return FeedPage(emptyList(), title = request.query, fromCache = source.fromCache)
        }
        return engine.parseFeedDocument(doc, request, source.fromCache)
    }

    override fun canHandle(url: String): Boolean = resolve(url) != null

    override fun canonicalize(url: String): String? = when (val link = resolve(url)) {
        is ResolvedLink.Gallery -> link.canonicalUrl
        is ResolvedLink.Feed -> foamGirlArchiveUrl(link.request.page, link.request.query)
        else -> null
    }

    private fun foamGirlEmptyResult(doc: Document): Boolean {
        val count = doc.selectFirst(".filter-tag .fl_list span")?.text().orEmpty()
        return EMPTY_COUNT.containsMatchIn(count) || engine.looksEmpty(doc)
    }

    override fun resolve(url: String): ResolvedLink? {
        val uri = descriptor.pageUriOrNull(url) ?: return null
        if (FOAMGIRL_POST_PATH.matches(uri.rawPath.orEmpty())) return engine.resolve(url)
        return foamArchive(url)?.let { ResolvedLink.Feed(it) }
    }
}

private val EMPTY_COUNT = Regex("""(?:a total of 0\b|\b0 articles\b)""", RegexOption.IGNORE_CASE)
