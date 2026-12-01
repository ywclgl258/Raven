package com.raven.app.feature.browse

import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first

internal class ExploreRecommendationCandidates(
    private val siteRegistry: SiteRegistry,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val tagDictionary: TagDictionary,
    private val privateLibrary: PrivateLibraryAccess?,
) {
    suspend fun load(activeSite: SiteId?, blockedEnabled: Boolean, blockedGlobal: Collection<String>): List<MediaItem> =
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
                            val filters = if (blockedEnabled) {
                                BlockedTermExcludeInjection.apply(
                                    AdvancedSearchFilters(), effectiveTerms(plugin.id, blockedGlobal), tagDictionary,
                                )
                            } else {
                                AdvancedSearchFilters()
                            }
                            plugin.feedSource?.loadFeed(FeedRequest(siteId = plugin.id, advancedFilters = filters))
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

    private suspend fun effectiveTerms(siteId: SiteId, fallback: Collection<String>): Collection<String> =
        try {
            blockedTermsRepository.observeEffectiveTermsBySite(siteId).first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fallback
        }
}
