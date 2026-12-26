package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.FeedExposureFilter
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.repository.FeedEventRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.FeedBatchFeedback
import com.raven.app.core.model.FeedEvent
import com.raven.app.core.model.FeedEventKind
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ExploreRecommendationsViewModel(
    private val likeRepository: LikeRepository,
    private val preferencesRepository: PreferencesRepository,
    private val mediaTagCacheRepository: MediaTagCacheRepository,
    private val feedEventRepository: FeedEventRepository,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val tagDictionary: TagDictionary,
    private val tastePreferences: ExploreTastePreferences,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val recommendationState = MutableStateFlow(RecommendationState())
    private val recommendationVisible = MutableStateFlow(false)
    private var recommendationJob: Job? = null
    private var recommendationGeneration = 0L
    private val candidateSource = ExploreRecommendationCandidates(siteRegistry, privateLibrary)
    private val recommendationCandidates = MutableStateFlow<List<MediaItem>?>(null)
    private val batchFeedback = FeedBatchFeedback()
    private val blockedCount = MutableStateFlow(0)

    private val likesFlow = likeRepository.observeAll()
        .stateIn<List<LikedMedia>?>(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)
        .filterNotNull()
    private val visibilityFlow = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)

    val uiState: StateFlow<ExploreRecommendationsUiState> = combine(
        combine(
            likesFlow,
            recommendationState,
            preferencesRepository.settings,
        ) { likes, recState, appSettings -> Triple(likes, recState, appSettings) },
        combine(tastePreferences.adjustments, visibilityFlow, blockedCount) { adjustments, visibility, blocked ->
            Triple(adjustments, visibility, blocked)
        },
    ) { base, extra ->
        buildRecommendationUiState(
            likes = base.first,
            recState = base.second,
            settings = base.third,
            adjustments = extra.first,
            visibility = extra.second,
            tagDictionary = tagDictionary,
            nowMs = clockMs(),
            blockedCount = extra.third,
        )
    }.flowOn(dispatchers.default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ExploreRecommendationsUiState(),
    )

    init {
        viewModelScope.launch {
            blockedCount.value = feedEventRepository.blockedKeys().size
        }
        viewModelScope.launch {
            var previouslyRevealed = false
            visibilityFlow.collect { policy ->
                val revealed = policy?.revealPrivate == true
                if (previouslyRevealed && !revealed) {
                    cancelRecommendationRefresh()
                    recommendationCandidates.value = null
                    // Even a public card's reason may have been derived from a now-private like.
                    recommendationState.value = RecommendationState()
                    if (recommendationVisible.value) refreshRecommendations()
                }
                previouslyRevealed = revealed
            }
        }
        viewModelScope.launch {
            combine(recommendationVisible, likesFlow) { visible, likes -> visible to likes }
                .collectLatest { (visible, likes) ->
                    if (visible && recommendationState.value.lastLikesSignature != likes.recommendationSignature()) {
                        recommendationState.value = RecommendationState()
                        launchRecommendationRefresh(force = true, localOnly = recommendationCandidates.value != null)
                    }
                }
        }
    }

    fun setTabVisible(visible: Boolean) {
        recommendationVisible.value = visible
        if (!visible) {
            cancelRecommendationRefresh()
            recommendationState.update { it.copy(isLoading = false) }
        }
    }

    fun adjustRecommendationTag(tag: TagRef, preference: LibraryTagPreference) {
        viewModelScope.launch {
            try {
                tastePreferences.set(tag, preference)
                launchRecommendationRefresh(force = true, localOnly = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                recommendationState.update { it.copy(error = "无法保存标签偏好") }
            }
        }
    }

    fun refreshRecommendations(force: Boolean = true) = launchRecommendationRefresh(force, localOnly = false)

    /** Records that a recommendation card was shown, so the next batch can avoid repeating it. */
    fun recordExposure(item: MediaItem) {
        batchFeedback.onExposed(item)
        viewModelScope.launch {
            feedEventRepository.record(
                FeedEvent(
                    siteId = item.siteId,
                    mediaId = item.id,
                    kind = FeedEventKind.IMPRESSION,
                    occurredAt = clockMs(),
                ),
            )
        }
    }

    /** Records that a recommendation card was opened, so it is not counted as skipped. */
    fun recordOpen(item: MediaItem) {
        batchFeedback.onOpened(item)
    }

    /**
     * Records an explicit skip: the user asked to see less of this work.
     *
     * The work leaves the current batch, and it is excluded from the implicit passes of the batch
     * because the explicit rejection is already recorded.
     */
    fun recordSkipped(items: List<MediaItem>) {
        if (items.isEmpty()) return
        items.forEach { item ->
            batchFeedback.onDismissed(item)
            dropFromBatch(item.compositeKey)
        }
        viewModelScope.launch { reportFeedback(items, FeedEventKind.SKIP) }
    }

    /** Blocks a work so it never comes back, and removes it from the current batch. */
    fun blockRecommendation(item: MediaItem) {
        batchFeedback.onDismissed(item)
        dropFromBatch(item.compositeKey)
        viewModelScope.launch {
            feedEventRepository.record(
                FeedEvent(
                    siteId = item.siteId,
                    mediaId = item.id,
                    kind = FeedEventKind.BLOCK,
                    occurredAt = clockMs(),
                ),
            )
            feedEventRepository.flush()
            blockedCount.value = feedEventRepository.blockedKeys().size
        }
    }

    /** Clears every block so previously suppressed works can be recommended again. */
    fun restoreBlockedWorks() {
        viewModelScope.launch {
            feedEventRepository.unblockAll()
            blockedCount.value = 0
            refreshRecommendations(force = true)
        }
    }


    /**
     * Writes one feedback kind for the given works.
     *
     * A failed write must not break the recommendation feed, so the error is only logged.
     */
    private suspend fun reportFeedback(items: List<MediaItem>, kind: String) {
        if (items.isEmpty()) return
        try {
            feedEventRepository.recordAll(
                items.map { item ->
                    FeedEvent(
                        siteId = item.siteId,
                        mediaId = item.id,
                        kind = kind,
                        occurredAt = clockMs(),
                    )
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w(TAG, "Unable to record feed feedback ($kind)", error)
        }
    }

    private fun dropFromBatch(compositeKey: String) {
        recommendationState.update { state ->
            state.copy(items = state.items.filterNot { it.item.compositeKey == compositeKey })
        }
    }

    private fun launchRecommendationRefresh(force: Boolean, localOnly: Boolean) {
        if (!recommendationVisible.value) return
        val cached = if (localOnly) recommendationCandidates.value ?: return else null
        if (!force && recommendationJob?.isActive == true) return
        cancelRecommendationRefresh()
        val generation = recommendationGeneration
        recommendationJob = viewModelScope.launch {
            recommendationState.update { it.copy(isLoading = true, error = null) }
            try {
                val (state, candidates, passed) = withContext(dispatchers.io) { loadRecommendation(cached) }
                ensureActive()
                if (generation != recommendationGeneration) return@launch
                recommendationCandidates.value = candidates
                recommendationState.value = state
                reportFeedback(passed, FeedEventKind.PASS)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                if (generation == recommendationGeneration) {
                    recommendationState.update {
                        it.copy(error = error.message?.takeIf(String::isNotBlank) ?: "智能推荐拉取失败，请重试")
                    }
                }
            } finally {
                if (generation == recommendationGeneration) recommendationState.update { it.copy(isLoading = false) }
            }
        }
    }

    private fun cancelRecommendationRefresh() {
        recommendationGeneration++
        recommendationJob?.cancel()
    }

    private suspend fun loadRecommendation(
        cachedCandidates: List<MediaItem>?,
    ): Triple<RecommendationState, List<MediaItem>?, List<MediaItem>> {
        val likes = likeRepository.getAll()
        val signature = likes.recommendationSignature()
        val appSettings = readRecommendationInput(null) { preferencesRepository.currentSettings() }
        val feed = cachedCandidates?.let { RecommendationFeed(it) } ?: candidateSource.load(appSettings?.activeSiteId)
        if (feed.items.isEmpty()) {
            return Triple(RecommendationState(error = feed.error, lastLikesSignature = signature), null, emptyList())
        }

        // Works the user already saw, scrolled past or skipped are dropped so a refresh surfaces
        // new content; blocked works never come back. The works of the previous batch that were
        // never opened count as a pass, so they are excluded right away and reported afterwards.
        val passed = batchFeedback.drainSkipped()
        val excluded = feedEventRepository.exposedKeys(clockMs() - FeedExposureFilter.DEFAULT_WINDOW_MS) +
            feedEventRepository.skippedKeys(clockMs() - FeedExposureFilter.SKIP_WINDOW_MS) +
            feedEventRepository.passedKeys(clockMs() - FeedExposureFilter.PASS_WINDOW_MS) +
            passed.map { it.compositeKey }.toSet()
        val blocked = feedEventRepository.blockedKeys()
        val candidates = FeedExposureFilter.filter(feed.items, excluded, blocked)

        val weights = LikeRecommendationEngine.computeTagWeights(likes = likes, nowMs = clockMs(), limit = 20)
        val adjusted = if (weights.isEmpty()) weights else adjustedLibraryTagWeights(weights, tastePreferences.adjustments.first())
        val cachedTags: Map<String, List<TagRef>> = if (weights.isEmpty()) emptyMap() else readRecommendationInput(emptyMap()) {
            mediaTagCacheRepository.observeAllTags().first()
        }
        val ranked = rankRecommendationCards(
            likes = likes,
            weights = adjusted.filter { it.weight > 0 },
            candidates = candidates,
            cachedTagsByKey = cachedTags,
            translateTags = appSettings?.translateTags ?: true,
            dictionary = tagDictionary,
            siteLabel = { siteRegistry.get(it)?.descriptor?.displayName ?: it.value },
        )

        return Triple(RecommendationState(items = ranked, lastLikesSignature = signature), feed.items, passed)
    }

    private companion object {
        const val TAG = "ExploreRecommendations"
    }
}
