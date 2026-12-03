package com.raven.app.feature.browse

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal class ExploreRecommendationCandidates(
    private val siteRegistry: SiteRegistry,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    suspend fun load(activeSite: SiteId?): List<MediaItem> =
        coroutineScope {
            val policy = privateLibrary?.current(includeUnlocked = true)
            // Public requests carry no liked tags, local history, or taste adjustments.
            siteRegistry.allPlugins()
                .filter { plugin ->
                    !plugin.id.isLocal && plugin.feedSource != null &&
                        !plugin.authProvider.requiresAuthGate && policy?.allowsSite(plugin.id) != false
                }
                .sortedByDescending { it.id == activeSite }
                .take(3)
                .map { plugin ->
                    async {
                        try {
                            plugin.feedSource?.loadFeed(FeedRequest(siteId = plugin.id))
                                ?.items.orEmpty()
                                .filter { policy?.allowsMedia(it.siteId, it.id) != false }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }.awaitAll().flatten().distinctBy { it.compositeKey }
        }
}
