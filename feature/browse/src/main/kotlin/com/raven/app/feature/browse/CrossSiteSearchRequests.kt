package com.raven.app.feature.browse

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal class CrossSiteSearchRequests(
    private val dispatchers: AppDispatchers,
    private val preferences: PreferencesRepository,
    private val inputState: () -> SearchInputState,
    private val sessionStore: SiteSessionStore?,
) {
    private val semaphore = Semaphore(permits = SearchViewModel.MAX_CONCURRENT_CROSS_SITE_SEARCHES)

    suspend fun page(
        plugin: SitePlugin,
        query: String,
        requestedSort: FeedSort,
        epoch: Long,
        page: Int = 1,
        cursor: String? = null,
        checkAuthentication: Boolean = false,
    ): FeedPage? {
        val source = plugin.searchSource ?: return null
        val siteSort = SearchViewModel.resolveCompatibleServerSort(
            nativeSorts = SearchViewModel.resolveNativeSearchSorts(plugin, SearchScope.ALL),
            requested = requestedSort,
        )
        return semaphore.withPermit {
            if (sessionStore.browseEpoch(plugin) != epoch) return@withPermit null
            if (checkAuthentication && plugin.authProvider.requiresAuthGate) {
                val auth = withContext(dispatchers.io) { plugin.authProvider.currentAuthState() }
                if (sessionStore.browseEpoch(plugin) != epoch) return@withPermit null
                if (!auth.isAuthenticated) throw SiteException.AuthRequired("需要登录", plugin.id)
            }
            val settings = preferences.currentSettings()
            val request = FeedRequest(
                siteId = plugin.id,
                query = query,
                scope = SearchScope.ALL,
                sort = siteSort,
                language = requestLanguage(plugin, inputState(), settings.languageFor(plugin.id)),
                page = page,
                cursor = cursor,
            )
            withContext(dispatchers.io) { sessionStore.searchAtEpoch(plugin, epoch, source, request) }
        }
    }
}
