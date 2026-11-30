package com.raven.app.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.repository.BlockedTermsRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WeightedTagDisplay
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 「发现 → 猜你喜欢」的端侧推荐状态：口味画像调权 + 智能推荐瀑布流，全部本地计算，零上传。 */
data class ExploreRecommendationsUiState(
    val isLoading: Boolean = false,
    val likedWorksCount: Int = 0,
    val likedTagWeights: List<WeightedTagDisplay> = emptyList(),
    val recommendations: List<SmartRecommendationCard> = emptyList(),
    val error: String? = null,
)

private data class RecommendationState(
    val items: List<SmartRecommendationCard> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val lastLikesSignature: String? = null,
)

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
    private val recommendationCandidates = MutableStateFlow<List<MediaItem>?>(null)

    private val likesFlow = likeRepository.observeAll()
    private val settingsFlow = preferencesRepository.settings
    private val tasteAdjustments = tastePreferences.adjustments
    private val visibilityFlow = privateLibrary?.observe() ?: kotlinx.coroutines.flow.flowOf<PrivateLibraryVisibility?>(null)

    private val blockedGroupedFlow = blockedTermsRepository.observeAllGrouped()
    private val cachedTagsFlow = mediaTagCacheRepository.observeAllTags()

    private val recommendationInputsFlow = combine(
        likesFlow,
        recommendationState,
        settingsFlow,
        tasteAdjustments,
        combine(visibilityFlow, blockedGroupedFlow, cachedTagsFlow) { vis, blocked, cached ->
            Triple(vis, blocked, cached)
        },
    ) { likes, recState, appSettings, adjustments, (visibility, blockedBySite, cachedTags) ->
        val blockedEnabled = appSettings.blockedTermsEnabled
        val globalBlocked = blockedBySite[SiteId.GLOBAL].orEmpty()
        val filteredItems = recState.items.filter { rec ->
            val allowedByVisibility = visibility == null || visibility.allowsMedia(rec.item.siteId, rec.item.id)
            if (!allowedByVisibility) return@filter false
            val siteBlocked = (globalBlocked + blockedBySite[rec.item.siteId].orEmpty()).distinct()
            ContentFilter.isAllowed(
                item = rec.item,
                blockedTerms = siteBlocked,
                tagDictionary = tagDictionary,
                extraTags = cachedTags[rec.item.compositeKey].orEmpty(),
                enabled = blockedEnabled,
            )
        }
        RecommendationInputs(
            likes = likes,
            recState = if (filteredItems.size == recState.items.size) recState else recState.copy(items = filteredItems),
            appSettings = appSettings,
            adjustments = adjustments,
        )
    }

    val uiState: StateFlow<ExploreRecommendationsUiState> = recommendationInputsFlow.map { inputs ->
        val (likes, recState, appSettings, adjustments) = inputs
        val now = clockMs()
        val translateTags = appSettings.translateTags
        val rawWeights = LikeRecommendationEngine.computeTagWeights(
            likes = likes, nowMs = now, limit = if (adjustments.isEmpty()) 16 else Int.MAX_VALUE,
        )
        val adjustedWeights = adjustedLibraryTagWeights(rawWeights, adjustments)
        val displayWeights = adjustedWeights.take(16).plus(adjustedWeights.drop(16).filter { entry ->
            LikeRecommendationEngine.canonicalTagKey(entry.tag) in adjustments
        }).map { entry ->
            WeightedTagDisplay(
                tag = entry.tag,
                displayLabel = formatTagDisplay(entry.tag, translateTags),
                normalizedWeight = entry.normalizedWeight,
                likeCount = entry.likeCount,
                preference = adjustments[LikeRecommendationEngine.canonicalTagKey(entry.tag)]
                    ?: LibraryTagPreference.DEFAULT,
            )
        }
        ExploreRecommendationsUiState(
            isLoading = recState.isLoading,
            likedWorksCount = likes.size,
            likedTagWeights = displayWeights,
            recommendations = recState.items,
            error = recState.error,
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
                    isLoading = false,
                    items = emptyList(),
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
                    fetchRecommendationCandidates(
                        activeSite = appSettings?.activeSiteId,
                        blockedEnabled = blockedEnabled,
                        blockedGlobal = blockedGlobal,
                    ).also { recommendationCandidates.value = it }
                }
                val adjustments = tasteAdjustments.first()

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

    private suspend fun fetchRecommendationCandidates(
        activeSite: SiteId?,
        blockedEnabled: Boolean,
        blockedGlobal: Collection<String>,
    ): List<MediaItem> = coroutineScope {
        val policy = privateLibrary?.current(includeUnlocked = true)
        // Public browse requests never contain liked tags, local history, or adjustments.
        siteRegistry.allPlugins()
            .filter { plugin ->
                !plugin.id.isLocal &&
                    plugin.feedSource != null &&
                    !plugin.authProvider.requiresAuthGate &&
                    policy?.allowsSite(plugin.id) != false
            }
            .sortedByDescending { it.id == activeSite }
            .take(3)
            .map { plugin ->
                async {
                    try {
                        val effectiveBlocked = if (blockedEnabled) {
                            runCatching {
                                blockedTermsRepository.observeEffectiveTermsBySite(plugin.id).first()
                            }.getOrDefault(blockedGlobal)
                        } else {
                            emptyList()
                        }
                        val filters = if (blockedEnabled) {
                            BlockedTermExcludeInjection.apply(
                                AdvancedSearchFilters(),
                                effectiveBlocked,
                                tagDictionary,
                            )
                        } else {
                            AdvancedSearchFilters()
                        }
                        plugin.feedSource?.loadFeed(
                            FeedRequest(siteId = plugin.id, advancedFilters = filters),
                        )?.items.orEmpty()
                            .filter { item -> policy?.allowsMedia(item.siteId, item.id) != false }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten().distinctBy { it.compositeKey }
    }

    private fun formatTagDisplay(tag: TagRef, translateTags: Boolean): String {
        val raw = tag.label.ifBlank { tag.slug }
        if (!translateTags) return raw
        return tagDictionary.translate(tag.slug, tag.namespace)
            ?: tagDictionary.translate(raw, tag.namespace)
            ?: raw
    }

    private data class RecommendationInputs(
        val likes: List<LikedMedia>,
        val recState: RecommendationState,
        val appSettings: AppSettings,
        val adjustments: Map<String, LibraryTagPreference>,
    )
}
