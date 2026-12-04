package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal data class RecommendationFeed(val items: List<MediaItem> = emptyList(), val error: String? = null)

private const val SITES_PER_BATCH = 3
private const val FEED_TIMEOUT_MS = 15_000L

internal class ExploreRecommendationCandidates(
    private val siteRegistry: SiteRegistry,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    suspend fun load(activeSite: SiteId?): RecommendationFeed = coroutineScope {
        val policy = privateLibrary?.current(includeUnlocked = true)
        val sources = siteRegistry.allPlugins().filter { plugin ->
            !plugin.id.isLocal && plugin.feedSource != null &&
                !plugin.authProvider.requiresAuthGate && policy?.allowsSite(plugin.id) != false
        }.sortedByDescending { it.id == activeSite }
        if (sources.isEmpty()) return@coroutineScope RecommendationFeed(error = "没有可用的公开推荐来源。")

        var receivedPage = false
        for (batch in sources.take(2 * SITES_PER_BATCH).chunked(SITES_PER_BATCH)) {
            val pages = batch.map { async { loadPage(it, policy) } }.awaitAll().filterNotNull()
            if (pages.isNotEmpty()) receivedPage = true
            val items = pages.flatten().distinctBy { it.compositeKey }
            if (items.isNotEmpty()) return@coroutineScope RecommendationFeed(items)
        }
        RecommendationFeed(error = if (receivedPage) null else "公开推荐来源加载失败，请点击「换一批」重试。")
    }

    // Null is a failed request; an empty page is a successful response without visible works.
    private suspend fun loadPage(plugin: SitePlugin, policy: PrivateLibraryVisibility?): List<MediaItem>? =
        readRecommendationInput(null) {
            withTimeoutOrNull(FEED_TIMEOUT_MS) {
                plugin.feedSource?.loadFeed(FeedRequest(siteId = plugin.id))?.items?.filter {
                    it.siteId == plugin.id && policy?.allowsMedia(it.siteId, it.id) != false
                }
            }
        }
}
