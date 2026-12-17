package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal class CrossSiteSearchRequests(
    private val dispatchers: AppDispatchers,
    private val sessionStore: SiteSessionStore?,
) {
    private val semaphore = Semaphore(permits = SearchViewModel.MAX_CONCURRENT_CROSS_SITE_SEARCHES)

    suspend fun page(
        plugin: SitePlugin,
        input: SearchInputState,
        epoch: Long,
        defaultLanguage: ComicLanguage = ComicLanguage.ALL,
        page: Int = 1,
        cursor: String? = null,
        checkAuthentication: Boolean = false,
    ): FeedPage? {
        val source = plugin.searchSource ?: return null
        return semaphore.withPermit {
            if (sessionStore.browseEpoch(plugin) != epoch) return@withPermit null
            if (checkAuthentication && plugin.authProvider.requiresAuthGate) {
                val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
                if (sessionStore.browseEpoch(plugin) != epoch) return@withPermit null
                if (!auth.isAuthenticated) throw SiteException.AuthRequired("需要登录", plugin.id)
            }
            val request = buildSearchRequest(
                plugin, source, parseSearchTagExclusions(input.query), input, defaultLanguage,
            ).copy(page = page, cursor = cursor)
            if (!request.hasSearchCriteria(input)) return@withPermit FeedPage(emptyList())
            withContext(dispatchers.io) { sessionStore.searchAtEpoch(plugin, epoch, source, request) }
        }
    }

    /**
     * Issues one already-built request under the same semaphore and IO dispatcher as [page], so the
     * layer-1 fallback cannot widen the cross-site concurrency budget.
     */
    suspend fun execute(
        plugin: SitePlugin,
        source: SearchSource,
        request: FeedRequest,
        epoch: Long,
    ): FeedPage? = semaphore.withPermit {
        if (sessionStore.browseEpoch(plugin) != epoch) return@withPermit null
        withContext(dispatchers.io) { sessionStore.searchAtEpoch(plugin, epoch, source, request) }
    }
}
