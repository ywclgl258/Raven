package com.raven.app.sites.video

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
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
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.progressiveHomeFeed
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.suspendRunCatching
import com.raven.app.sites.video.IwaraPayloadParser.obj
import com.raven.app.sites.video.IwaraPayloadParser.str
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE
import com.raven.app.sites.video.IwaraSitePlugin.Companion.DESCRIPTOR
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import java.util.Locale
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class IwaraFeedSource(
    private val api: IwaraApi,
    private val session: IwaraSession,
) : FeedSource, SearchSource {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
    override val supportedHomeKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
    override val supportedMediaKinds = setOf(MediaKind.VIDEO, MediaKind.PHOTO)
    override val supportedScopes: Set<SearchScope> = DESCRIPTOR.searchScopes.toSet()
    override val supportedFilters: Set<AdvancedFilterField> = DESCRIPTOR.supportedFilters
    override val supportsExcludeTags: Boolean = false
    private val authorIdCache = LruCache<String, String>(maxEntries = 128, ttlMs = 30 * 60_000L)

    override suspend fun loadHome(language: ComicLanguage): HomeFeed = loadHome(language, DESCRIPTOR.primaryKind)

    override suspend fun loadHome(language: ComicLanguage, mediaKind: MediaKind): HomeFeed =
        homeUpdates(language, mediaKind).last()

    override fun homeUpdates(language: ComicLanguage, mediaKind: MediaKind?): Flow<HomeFeed> {
        val effectiveKind = mediaKind ?: DESCRIPTOR.primaryKind
        val (latest, ranked) = IwaraFeed.homeSections(effectiveKind)
        val primary = FeedRequest(SiteId.IWARA, section = latest.id, sort = latest.defaultSort, mediaKind = effectiveKind)
        val ranking = primary.copy(section = ranked.id, sort = ranked.defaultSort)
        return progressiveHomeFeed(
            concurrent = true,
            loadPrimary = { loadFeed(primary) },
            loadSecondary = {
                suspendRunCatching { loadFeed(ranking) }
                    .onFailure { RavenLog.w("Iwara", "Optional ranking unavailable: ${it.javaClass.simpleName}") }
                    .getOrNull()
            },
            assemble = { latestPage, rankedPage ->
                VideoSiteSupport.buildHomeFeed(
                    siteId = SiteId.IWARA,
                    primaryTitle = latest.title,
                    primaryPage = latestPage,
                    primarySeeAll = primary,
                    rankedTitle = ranked.title,
                    rankedPage = rankedPage,
                    rankedSeeAll = ranking,
                ).copy(primaryFeedRequest = primary)
            },
        )
    }

    override suspend fun search(request: FeedRequest): FeedPage {
        val exact = loadFeed(request)
        if (exact.items.isNotEmpty()) return exact
        return resolveTagFallback(request) ?: exact
    }

    /**
     * Layer-2 fallback: the site tag index is authoritative, so a mistyped keyword is resolved to a
     * real tag id first. At most one extra request (autocomplete) plus one tag listing request.
     */
    private suspend fun resolveTagFallback(request: FeedRequest): FeedPage? {
        val query = request.query?.trim().orEmpty()
        if (query.isEmpty() || query.contains(' ')) return null
        if (request.scope == SearchScope.AUTHOR) return null
        val tagId = suspendRunCatching {
            api.fetchObject(
                "$API_BASE/autocomplete/tags?query=" + HtmlUrlCleaner.encodeQueryParam(query),
            )
                .safeArray("results")
                ?.firstOrNull()
                ?.let { it as? JsonObject }
                ?.safeString("id")
                ?.trim()
                .orEmpty()
        }.getOrNull().orEmpty()
        if (tagId.isEmpty()) return null
        val page = loadFeed(request.copy(scope = SearchScope.TAG, query = tagId))
        return page.takeIf { it.items.isNotEmpty() }?.copy(fallbackHint = "标签「$tagId」")
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        VideoSiteSupport.validateFilters(request.advancedFilters, SiteId.IWARA)
        if (request.page <= 0) {
            throw SiteException.Unsupported("页码必须大于零", siteId = SiteId.IWARA)
        }
        val isGallery = IwaraFeed.isGalleryRequest(request)
        val resolvedRequest = if (IwaraFeed.isAccountFeed(request)) request else resolveAuthor(request)
        val url = IwaraFeed.resolveFeedUrl(resolvedRequest)
        val page = if (IwaraFeed.isAccountFeed(request)) {
            val (fromCache, data) = fetchAccountPage(url)
            if (isGallery) IwaraFeed.parseImageFeed(data, resolvedRequest, fromCache)
            else IwaraFeed.parseVideoFeed(data, resolvedRequest, fromCache)
        } else {
            api.fetchPublicPage(url, resolvedRequest, isGallery)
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
        val cacheKey = query.lowercase(Locale.ROOT)
        val userId = authorIdCache.getOrPutSuspend(cacheKey) {
            val url = "$API_BASE/profile/${HtmlUrlCleaner.encodePathSegment(query)}"
            api.fetchObject(url).obj("user")?.str("id")?.takeIf(String::isNotBlank)
                ?: throw SiteException.NotFound("没有找到该作者，请输入准确的用户名", siteId = SiteId.IWARA)
        }
        return request.copy(query = userId)
    }

    suspend fun playlists(page: Int, epoch: Long): AccountFolderPage {
        fun invalid(): Nothing = throw SiteException.ParseError("未能读取我的播放列表", SiteId.IWARA)
        val profile = fetchAccountPage("$API_BASE/user", epoch).second as? JsonObject ?: invalid()
        val user = profile.obj("user")?.str("id")?.takeIf(String::isNotBlank) ?: invalid()
        val url = "$API_BASE/playlists?user=${HtmlUrlCleaner.encodePathSegment(user)}&page=${page - 1}&limit=20"
        val root = fetchAccountPage(url, epoch).second as? JsonObject ?: invalid()
        val count = root.safeInt("count")?.takeIf { it >= 0 } ?: invalid()
        val limit = root.safeInt("limit")?.takeIf { it > 0 } ?: invalid()
        if (root.safeInt("page") != page - 1) invalid()
        val folders = root.safeArray("results")?.map { row ->
            val entry = row as? JsonObject ?: invalid()
            if (entry.obj("user")?.str("id")?.let { it != user } == true) invalid()
            AccountFolder(entry.str("id"), entry.str("title"))
        } ?: invalid()
        return AccountFolderPage(folders, page, page.toLong() * limit < count)
    }

    suspend fun playlistVideos(id: String, request: FeedRequest, epoch: Long): FeedPage {
        val url = "$API_BASE/playlist/${HtmlUrlCleaner.encodePathSegment(id)}?page=${request.page - 1}&limit=20"
        val data = fetchAccountPage(url, epoch).second
        return IwaraFeed.parseVideoFeed(data, request, fromCache = false)
    }

    private suspend fun fetchAccountPage(url: String, epoch: Long = session.epoch()): Pair<Boolean, JsonElement> {
        session.ensureEpoch(epoch)
        if (!session.hasToken()) {
            throw SiteException.AuthRequired(ACCOUNT_REQUIRED, siteId = SiteId.IWARA)
        }
        val result = try {
            api.fetchFeed(url, authEpoch = epoch)
        } catch (error: SiteException) {
            session.ensureEpoch(epoch)
            if (error is SiteException.AuthRequired) session.reject(epoch)
            throw error
        }
        session.ensureEpoch(epoch)
        if (result.first) throw SiteException.ParseError("无法使用缓存的账号列表", SiteId.IWARA)
        return result
    }

    private companion object {
        const val ACCOUNT_REQUIRED = "请先在设置中登录 Iwara 账号"
    }
}
