package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ExploreRecommendationsViewModel(
    private val likeRepository: LikeRepository,
    private val preferencesRepository: PreferencesRepository,
    private val blockedTermsRepository: BlockedTermsRepository,
    private val mediaTagCacheRepository: MediaTagCacheRepository,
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
    private val candidateSource = ExploreRecommendationCandidates(siteRegistry, blockedTermsRepository, tagDictionary, privateLibrary)
    private val recommendationCandidates = MutableStateFlow<List<MediaItem>?>(null)

    private val likesFlow = likeRepository.observeAll()
    private val visibilityFlow = privateLibrary?.observe() ?: flowOf<PrivateLibraryVisibility?>(null)

    val uiState: StateFlow<ExploreRecommendationsUiState> = combine(
        likesFlow,
        recommendationState,
        preferencesRepository.settings,
        tastePreferences.adjustments,
        combine(visibilityFlow, blockedTermsRepository.observeAllGrouped(), mediaTagCacheRepository.observeAllTags(), ::Triple),
    ) { likes, recState, appSettings, adjustments, (visibility, blockedBySite, cachedTags) ->
        buildRecommendationUiState(
            likes, recState, appSettings, adjustments, visibility, blockedBySite, cachedTags, tagDictionary, clockMs(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ExploreRecommendationsUiState(),
    )

    init {
        viewModelScope.launch {
            var previouslyRevealed = false
            visibilityFlow.collect { policy ->
                val revealed = policy?.revealPrivate == true
                if (previouslyRevealed && !revealed) {
                    recommendationJob?.cancel()
                    recommendationCandidates.value = null
                    recommendationState.update { current ->
                        current.copy(
                            items = if (policy == null) emptyList() else current.items.filter {
                                policy.allowsMedia(it.item.siteId, it.item.id)
                            },
                            lastLikesSignature = null,
                        )
                    }
                }
                previouslyRevealed = revealed
            }
        }
        viewModelScope.launch {
            combine(recommendationVisible, likesFlow) { visible, likes -> visible to likes }
                .collectLatest { (visible, likes) ->
                    if (likes.isEmpty()) {
                        recommendationJob?.cancel()
                        recommendationState.value = RecommendationState()
                        return@collectLatest
                    }
                    if (visible) {
                        val signature = likes.joinToString("|") { "${it.compositeKey}:${it.likedAt}" }
                        if (recommendationState.value.lastLikesSignature != signature) {
                            refreshRecommendations(force = recommendationJob?.isActive == true)
                        }
                    }
                }
        }
    }

    fun setTabVisible(visible: Boolean) {
        recommendationVisible.value = visible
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

    private fun launchRecommendationRefresh(force: Boolean, localOnly: Boolean) {
        if (localOnly && recommendationCandidates.value == null) return
        if (!force && recommendationJob?.isActive == true) return
        recommendationJob?.cancel()
        recommendationJob = viewModelScope.launch(dispatchers.io) {
            val likes = runCatching { likeRepository.getAll() }.getOrDefault(emptyList())
            if (likes.isEmpty()) {
                recommendationState.value = RecommendationState()
                return@launch
            }
            val signature = likes.joinToString("|") { "${it.compositeKey}:${it.likedAt}" }
            val weights = LikeRecommendationEngine.computeTagWeights(likes = likes, nowMs = clockMs(), limit = 20)
            if (weights.isEmpty()) {
                recommendationState.value = RecommendationState(
                    error = "已点赞的作品缺少可用标签，多点赞几个带标签的作品即可生成推荐",
                    lastLikesSignature = signature,
                )
                return@launch
            }

            recommendationState.update { it.copy(isLoading = true, error = null) }

            try {
                val appSettings = runCatching { preferencesRepository.currentSettings() }.getOrNull()
                val translateTags = appSettings?.translateTags ?: true
                val blockedEnabled = appSettings?.blockedTermsEnabled ?: true
                val blockedGlobal = if (blockedEnabled) {
                    runCatching {
                        blockedTermsRepository.observeGlobalTerms().first().orEmpty()
                    }.getOrDefault(emptySet())
                } else {
                    emptySet()
                }
                val cachedTags = runCatching {
                    mediaTagCacheRepository.observeAllTags().first().orEmpty()
                }.getOrDefault(emptyMap())

                val candidates = if (localOnly) recommendationCandidates.value.orEmpty() else {
                    candidateSource.load(
                        activeSite = appSettings?.activeSiteId,
                        blockedEnabled = blockedEnabled,
                        blockedGlobal = blockedGlobal,
                    ).also { recommendationCandidates.value = it }
                }
                val adjustments = tastePreferences.adjustments.first()

                val blockedBySite = if (!blockedEnabled) {
                    emptyMap()
                } else {
                    candidates
                        .map { it.siteId }
                        .distinct()
                        .associateWith { siteId ->
                            try {
                                blockedTermsRepository.observeEffectiveTermsBySite(siteId).first().orEmpty()
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                blockedGlobal
                            }
                        }
                }

                val allowedCandidates = candidates.filter { item ->
                    val siteBlocked = blockedBySite[item.siteId] ?: blockedGlobal
                    val tags = cachedTags[item.compositeKey].orEmpty()
                    item.tags.none { isBlockedLibraryTag(it, adjustments) } &&
                        tags.none { isBlockedLibraryTag(it, adjustments) } &&
                        ContentFilter.isAllowed(
                            item = item,
                            blockedTerms = siteBlocked,
                            tagDictionary = tagDictionary,
                            extraTags = tags,
                            enabled = blockedEnabled,
                        )
                }

                val ranked = LikeRecommendationEngine.rankSmartRecommendations(
                    likes = likes,
                    tagWeights = adjustedLibraryTagWeights(weights, adjustments).filter { it.weight > 0 },
                    candidates = allowedCandidates,
                    cachedTagsByKey = cachedTags,
                    limit = 30,
                )

                val cards = ranked.map { rec ->
                    val translatedMatched = rec.matchedTags.map { raw ->
                        if (translateTags) tagDictionary.translate(raw, "") ?: raw else raw
                    }
                    val reason = if (translatedMatched.isNotEmpty()) {
                        "偏好匹配：${translatedMatched.joinToString(" · ")}"
                    } else {
                        rec.reason.ifBlank { "基于你的点赞偏好推荐" }
                    }
                    SmartRecommendationCard(
                        item = rec.item,
                        siteLabel = siteRegistry.get(rec.item.siteId)?.descriptor?.displayName ?: rec.item.siteId.value,
                        reason = reason,
                        matchedTags = translatedMatched,
                        score = rec.score,
                    )
                }

                recommendationState.value = RecommendationState(
                    isLoading = false,
                    items = cards,
                    error = if (cards.isEmpty()) "暂未拉取到可推荐作品，请检查网络或点击刷新重试" else null,
                    lastLikesSignature = signature,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                recommendationState.update {
                    it.copy(
                        isLoading = false,
                        error = error.message?.takeIf(String::isNotBlank) ?: "智能推荐拉取失败，请重试",
                    )
                }
            }
        }
    }
}
