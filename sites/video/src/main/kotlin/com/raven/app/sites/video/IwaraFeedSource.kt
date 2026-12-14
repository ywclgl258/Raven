package com.raven.app.sites.video

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.sites.video.IwaraPayloadParser.obj
import com.raven.app.sites.video.IwaraPayloadParser.str
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE
import com.raven.app.sites.video.IwaraSitePlugin.Companion.DESCRIPTOR
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement

internal class IwaraFeedSource(
    private val api: IwaraApi,
    private val session: IwaraSession,
) : FeedSource, SearchSource {
    override val supportedHomeKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
    override val supportedMediaKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
    override val supportedScopes: Set<SearchScope> = DESCRIPTOR.searchScopes.toSet()
    override val supportedFilters: Set<AdvancedFilterField> = DESCRIPTOR.supportedFilters
    override val supportsExcludeTags: Boolean = false

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = loadHome(language, DESCRIPTOR.primaryKind)

    override suspend fun loadHome(language: ComicLanguage, mediaKind: MediaKind): HomeFeed = coroutineScope {
        val (latest, ranked) = IwaraFeed.homeSections(mediaKind)
        val primary = FeedRequest(SiteId.IWARA, section = latest.id, sort = latest.defaultSort, mediaKind = mediaKind)
        val ranking = primary.copy(section = ranked.id, sort = ranked.defaultSort)
        val latestPage = async { loadFeed(primary) }
        val rankedPage = async {
            suspendRunCatching { loadFeed(ranking) }
                .onFailure { RavenLog.w("Iwara", "Optional ranking unavailable: ${it.javaClass.simpleName}") }
                .getOrNull()
        }
        VideoSiteSupport.buildHomeFeed(
            siteId = SiteId.IWARA,
            primaryTitle = latest.title,
            primaryPage = latestPage.await(),
            primarySeeAll = primary,
            rankedTitle = ranked.title,
            rankedPage = rankedPage.await(),
            rankedSeeAll = ranking,
        ).copy(primaryFeedRequest = primary)
    }

    override suspend fun search(request: FeedRequest): FeedPage = loadFeed(request)

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.IWARA)
        if (request.page <= 0) {
            throw SiteException.Unsupported("页码必须大于零", siteId = SiteId.IWARA)
        }
        val isGallery = IwaraFeed.isGalleryRequest(request)
        val resolvedRequest = resolveAuthor(request)
        val url = IwaraFeed.resolveFeedUrl(resolvedRequest)
        val (fromCache, data) = if (IwaraFeed.isSubscription(request)) fetchSubscription(url) else api.fetchFeed(url)
        val page = if (isGallery) {
            IwaraFeed.parseImageFeed(data, resolvedRequest, fromCache)
        } else {
            IwaraFeed.parseVideoFeed(data, resolvedRequest, fromCache)
        }
        val filtered = VideoSiteSupport.applyLocalFilters(
            items = page.items,
            filters = request.advancedFilters,
            filterDuration = !isGallery,
            filterRating = false,
            filterDateRange = true,
        )
        return if (filtered === page.items) page else page.copy(items = filtered)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> = IwaraFeed.supportedSorts(request)

    override fun supportedSearchSorts(scope: SearchScope): List<FeedSort> =
        if (scope == SearchScope.ALL) DESCRIPTOR.feedSorts else DESCRIPTOR.feedSorts.filterNot { it == FeedSort.RELEVANCE }

    private suspend fun resolveAuthor(request: FeedRequest): FeedRequest {
        val query = request.query?.trim().orEmpty()
        if (request.scope != SearchScope.AUTHOR || query.isEmpty() || IwaraPayloadParser.isUserId(query)) return request
        val url = "$API_BASE/profile/${HtmlUrlCleaner.encodePathSegment(query)}"
        val userId = api.fetchObject(url).obj("user")?.str("id").orEmpty()
        if (userId.isBlank()) {
            throw SiteException.NotFound("没有找到该作者，请输入准确的用户名", siteId = SiteId.IWARA)
        }
        return request.copy(query = userId)
    }

    private suspend fun fetchSubscription(url: String): Pair<Boolean, JsonElement> {
        val epoch = session.epoch()
        if (!session.hasToken()) {
            throw SiteException.AuthRequired(SUBSCRIPTION_AUTH_REQUIRED, siteId = SiteId.IWARA)
        }
        val result = try {
            api.fetchFeed(url, authEpoch = epoch)
        } catch (e: SiteException.AuthRequired) {
            throw SiteException.AuthRequired(SUBSCRIPTION_AUTH_REQUIRED, siteId = SiteId.IWARA, cause = e)
        }
        session.ensureEpoch(epoch)
        return result
    }

    private companion object {
        const val SUBSCRIPTION_AUTH_REQUIRED = "请先在设置中登录 Iwara 账号，关注动态需要登录"
    }
}
