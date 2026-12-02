package com.raven.app.feature.browse

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartRecommendationCard
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WeightedTagDisplay
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException

/** Local recommendation results and their editable tag weights. */
data class ExploreRecommendationsUiState(
    val isLoading: Boolean = false,
    val likedWorksCount: Int = 0,
    val likedTagWeights: List<WeightedTagDisplay> = emptyList(),
    val recommendations: List<SmartRecommendationCard> = emptyList(),
    val error: String? = null,
)

internal data class RecommendationState(
    val items: List<SmartRecommendationCard> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val lastLikesSignature: String? = null,
)

internal fun buildRecommendationUiState(
    likes: List<LikedMedia>,
    recState: RecommendationState,
    settings: AppSettings,
    adjustments: Map<String, LibraryTagPreference>,
    visibility: PrivateLibraryVisibility?,
    blockedBySite: Map<SiteId, List<String>>,
    cachedTags: Map<String, List<TagRef>>,
    tagDictionary: TagDictionary,
    nowMs: Long,
): ExploreRecommendationsUiState {
    val globalBlocked = blockedBySite[SiteId.GLOBAL].orEmpty()
    val filteredItems = recState.items.filter { (item) ->
        visibility?.allowsMedia(item.siteId, item.id) != false && ContentFilter.isAllowed(
            item = item,
            blockedTerms = (globalBlocked + blockedBySite[item.siteId].orEmpty()).distinct(),
            tagDictionary = tagDictionary,
            extraTags = cachedTags[item.compositeKey].orEmpty(),
            enabled = settings.blockedTermsEnabled,
        )
    }
    val rawWeights = LikeRecommendationEngine.computeTagWeights(
        likes = likes, nowMs = nowMs, limit = if (adjustments.isEmpty()) 16 else Int.MAX_VALUE,
    )
    val weights = adjustedLibraryTagWeights(rawWeights, adjustments)
    val displayWeights = (weights.take(16) + weights.drop(16).filter {
        LikeRecommendationEngine.canonicalTagKey(it.tag) in adjustments
    }).map { entry ->
        val tag = entry.tag
        val raw = tag.label.ifBlank { tag.slug }
        val translated = if (settings.translateTags) {
            tagDictionary.translate(tag.slug, tag.namespace) ?: tagDictionary.translate(raw, tag.namespace)
        } else null
        WeightedTagDisplay(
            tag = tag,
            displayLabel = translated ?: raw,
            normalizedWeight = entry.normalizedWeight,
            likeCount = entry.likeCount,
            preference = adjustments[LikeRecommendationEngine.canonicalTagKey(tag)] ?: LibraryTagPreference.DEFAULT,
        )
    }
    return ExploreRecommendationsUiState(recState.isLoading, likes.size, displayWeights, filteredItems, recState.error)
}

internal fun rankRecommendationCards(
    likes: List<LikedMedia>,
    weights: List<LikedTagWeight>,
    candidates: List<MediaItem>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    translateTags: Boolean,
    dictionary: TagDictionary,
    siteLabel: (SiteId) -> String,
): List<SmartRecommendationCard> = LikeRecommendationEngine.rankSmartRecommendations(
    likes = likes,
    tagWeights = weights,
    candidates = candidates,
    cachedTagsByKey = cachedTagsByKey,
    limit = 30,
).map { rec ->
    val matched = rec.matchedTags.map { raw ->
        if (translateTags) dictionary.translate(raw, "") ?: raw else raw
    }
    SmartRecommendationCard(
        item = rec.item,
        siteLabel = siteLabel(rec.item.siteId),
        reason = if (matched.isEmpty()) rec.reason.ifBlank { "基于你的点赞偏好推荐" }
        else "偏好匹配：${matched.joinToString(" · ")}",
        matchedTags = matched,
        score = rec.score,
    )
}

internal inline fun <T> readRecommendationInput(fallback: T, read: () -> T): T = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    RavenLog.w("ExploreRecommendations", "Optional recommendation data unavailable (${failure.javaClass.simpleName})")
    fallback
}
