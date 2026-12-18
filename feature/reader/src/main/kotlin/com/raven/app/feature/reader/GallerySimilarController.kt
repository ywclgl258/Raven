package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Similar-work discovery for the gallery detail page: fetches same-author, same-title/series, and
 * high-weight shared-tag candidates, merges them with plugin-provided `related`, and keeps the
 * ranking inputs needed to re-rank when likes or cached tags change.
 *
 * Extracted from [GalleryDetailViewModel]; the ViewModel keeps thin delegates so its public API
 * and call sites stay unchanged.
 */
internal class GallerySimilarController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val plugin: () -> SitePlugin?,
    private val state: () -> GalleryDetailUiState,
    private val update: ((GalleryDetailUiState) -> GalleryDetailUiState) -> Unit,
) {
    private var job: Job? = null

    @Volatile
    private var likedTagWeights: List<LikedTagWeight> = emptyList()

    @Volatile
    private var cachedTagsByKey: Map<String, List<TagRef>> = emptyMap()

    @Volatile
    private var rawCandidates: List<MediaItem> = emptyList()

    @Volatile
    private var authorCandidateKeys: Set<String> = emptySet()

    @Volatile
    private var titleCandidateKeys: Set<String> = emptySet()

    @Volatile
    private var tagHintKeysByItem: Map<String, Set<String>> = emptyMap()

    fun updateLikedTagWeights(weights: List<LikedTagWeight>) {
        likedTagWeights = weights
    }

    fun updateCachedTags(tagsByKey: Map<String, List<TagRef>>) {
        cachedTagsByKey = tagsByKey
    }

    fun cancel() { job?.cancel() }

    /** Resets the candidate pool to the plugin-provided related list (empty for a frozen site). */
    fun resetFor(detail: GalleryDetail) {
        rawCandidates = relatedOf(detail)
        authorCandidateKeys = emptySet()
        titleCandidateKeys = emptySet()
        tagHintKeysByItem = emptyMap()
    }

    /** Ranking pool, falling back to the plugin-provided `related` list (empty for a frozen site). */
    fun candidates(detail: GalleryDetail): List<MediaItem> = rawCandidates.ifEmpty { relatedOf(detail) }

    /**
     * A frozen site may only show the work the user already saved: neither fresh discovery nor the
     * cached related list may point at works the user never collected.
     */
    private fun relatedOf(detail: GalleryDetail): List<MediaItem> = if (siteId.isFrozen) emptyList() else detail.related

    /** Ranks the candidate pool using liked tags, authors, and titles. */
    fun rank(
        detail: GalleryDetail,
        candidates: List<MediaItem>,
    ): List<MediaItem> = rankSimilarRelated(
        detail = detail,
        candidates = candidates,
        cachedTagsByKey = cachedTagsByKey,
        inputs = SimilarRankingInputs(
            likedTagWeights = likedTagWeights,
            tagHintKeysByItem = tagHintKeysByItem,
            authorCandidateKeys = authorCandidateKeys,
            titleCandidateKeys = titleCandidateKeys,
        ),
    )

    /**
     * Fetches same-author, same-title/series, and high-weight shared-tag candidates on the same site,
     * merges them with plugin-provided `related`, and ranks strictly by:
     * 1. Same author -> 2. Same title / series -> 3. High-weight shared tags.
     */
    fun refresh(detail: GalleryDetail, expectedMediaId: String) {
        job?.cancel()
        job = scope.launch(dispatchers.io) {
            val plugin = plugin() ?: return@launch
            // A frozen (retired) site must not surface new works at all, not even its cached related list.
            if (siteId.isFrozen) return@launch
            val feed = plugin.feedSource ?: return@launch
            val supportedScopes = plugin.descriptor.searchScopes.orEmpty()
            val merged = LinkedHashMap<String, MediaItem>()
            detail.related.forEach { merged.putIfAbsent(it.compositeKey, it) }

            val authorKeys = LinkedHashSet<String>()
            val titleKeys = LinkedHashSet<String>()
            val tagHints = LinkedHashMap<String, MutableSet<String>>()

            val authorName = (detail.authors.firstOrNull() ?: detail.item.author)
                ?.name
                ?.trim()
                .orEmpty()
            if (authorName.length >= 2) {
                val authorScope = if (SearchScope.AUTHOR in supportedScopes) SearchScope.AUTHOR else SearchScope.ALL
                val authorItems = runCatchingCancellable(emptyList()) {
                    feed.loadFeed(
                        FeedRequest(siteId = siteId, query = authorName, scope = authorScope, page = 1),
                    ).items
                }
                for (item in authorItems.take(12)) {
                    if (item.compositeKey != detail.item.compositeKey && item.id != expectedMediaId) {
                        merged.putIfAbsent(item.compositeKey, item)
                        authorKeys.add(item.compositeKey)
                    }
                }
            }

            val coreTitle = LikeRecommendationEngine.extractCoreTitleQuery(detail.item.title)
            if (coreTitle.length >= 2 && !coreTitle.equals(authorName, ignoreCase = true)) {
                val titleItems = runCatchingCancellable(emptyList()) {
                    feed.loadFeed(
                        FeedRequest(siteId = siteId, query = coreTitle, scope = SearchScope.ALL, page = 1),
                    ).items
                }
                for (item in titleItems.take(10)) {
                    if (item.compositeKey != detail.item.compositeKey && item.id != expectedMediaId) {
                        merged.putIfAbsent(item.compositeKey, item)
                        titleKeys.add(item.compositeKey)
                    }
                }
            }

            val sourceTags = detail.allWorkTags()
                .distinctBy { LikeRecommendationEngine.scoringTagKey(it) }
            val topTags = LikeRecommendationEngine.selectPrioritizedTags(
                sourceTags = sourceTags,
                likedTagWeights = likedTagWeights,
                limit = 2,
            )
            val tagScope = if (SearchScope.TAG in supportedScopes) SearchScope.TAG else SearchScope.ALL
            for (tag in topTags) {
                val query = tag.slug.trim().ifEmpty { tag.label.trim() }
                if (query.isEmpty()) continue
                val hintKey = LikeRecommendationEngine.scoringTagKey(tag)
                val tagItems = runCatchingCancellable(emptyList()) {
                    feed.loadFeed(
                        FeedRequest(siteId = siteId, query = query, scope = tagScope, page = 1),
                    ).items
                }
                for (item in tagItems.take(10)) {
                    if (item.compositeKey != detail.item.compositeKey && item.id != expectedMediaId) {
                        merged.putIfAbsent(item.compositeKey, item)
                        if (hintKey != null) {
                            tagHints.getOrPut(item.compositeKey) { LinkedHashSet() }.add(hintKey)
                        }
                    }
                }
            }

            withContext(dispatchers.main) {
                if (state().detail !== detail) return@withContext
                val allCandidates = merged.values.toList()
                rawCandidates = allCandidates
                authorCandidateKeys = authorKeys
                titleCandidateKeys = titleKeys
                tagHintKeysByItem = tagHints.mapValues { it.value.toSet() }
                update { it.copy(relatedItems = rank(detail, allCandidates)) }
            }
        }
    }

    private suspend inline fun <T> runCatchingCancellable(
        defaultValue: T,
        block: () -> T,
    ): T = try {
        block()
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        defaultValue
    }
}
