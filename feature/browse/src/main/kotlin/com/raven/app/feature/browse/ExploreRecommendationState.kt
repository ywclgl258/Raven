package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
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
    /** Works the user blocked outright; they never come back until the blocks are restored. */
    val blockedCount: Int = 0,
)

internal data class RecommendationState(
    val items: List<SmartRecommendationCard> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val lastLikesSignature: String? = null,
)

internal fun List<LikedMedia>.recommendationSignature(): String = joinToString("|") { "${it.compositeKey}:${it.likedAt}" }

internal fun buildRecommendationUiState(
    likes: List<LikedMedia>,
    recState: RecommendationState,
    settings: AppSettings,
    adjustments: Map<String, LibraryTagPreference>,
    visibility: PrivateLibraryVisibility?,
    tagDictionary: TagDictionary,
    nowMs: Long,
    blockedCount: Int = 0,
): ExploreRecommendationsUiState {
    val visibleLikes = likes.filter { visibility?.allowsMedia(it.siteId, it.mediaId) != false }
    val visibleItems = if (recState.lastLikesSignature != visibleLikes.recommendationSignature()) emptyList() else {
        recState.items.filter { (item) -> visibility?.allowsMedia(item.siteId, item.id) != false }
    }
    val rawWeights = LikeRecommendationEngine.computeTagWeights(
        likes = visibleLikes, nowMs = nowMs, limit = if (adjustments.isEmpty()) 16 else Int.MAX_VALUE,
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
            displayLabel = TagDisplayText.display(translated ?: raw, tag.namespace),
            normalizedWeight = entry.normalizedWeight,
            likeCount = entry.likeCount,
            preference = adjustments[LikeRecommendationEngine.canonicalTagKey(tag)] ?: LibraryTagPreference.DEFAULT,
        )
    }
    return ExploreRecommendationsUiState(
        recState.isLoading,
        visibleLikes.size,
        displayWeights,
        visibleItems,
        recState.error,
        blockedCount,
    )
}

private const val CARD_LIMIT = 30

private enum class FeedAffinity(val reason: String) {
    SAME_SITE("与你点赞的作品来自同一站点"),
    SAME_KIND("与你点赞的作品类型相同"),
    GENERAL("来自站点的公开作品列表"),
}

internal fun rankRecommendationCards(
    likes: List<LikedMedia>,
    weights: List<LikedTagWeight>,
    candidates: List<MediaItem>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    translateTags: Boolean,
    dictionary: TagDictionary,
    siteLabel: (SiteId) -> String,
): List<SmartRecommendationCard> {
    val ranked = LikeRecommendationEngine.rankSmartRecommendations(
        likes = likes, tagWeights = weights, candidates = candidates, cachedTagsByKey = cachedTagsByKey, limit = CARD_LIMIT,
    )
    val namespacesByLabel = if (ranked.isEmpty()) emptyMap() else {
        weights.associate { it.tag.label.ifBlank { it.tag.slug } to it.tag.namespace }
    }
    val matches = ranked.map { rec ->
        val tags = rec.matchedTags.map { raw ->
            val translated = if (translateTags) dictionary.translate(raw, "") ?: raw else raw
            TagDisplayText.display(translated, namespacesByLabel[raw])
        }
        SmartRecommendationCard(
            item = rec.item, siteLabel = siteLabel(rec.item.siteId), matchedTags = tags, score = rec.score,
            reason = if (tags.isEmpty()) rec.reason else "偏好匹配：${tags.joinToString(" · ")}",
        )
    }
    if (matches.size == CARD_LIMIT) return matches

    val remaining = CARD_LIMIT - matches.size
    val supplement = nativeSupplement(likes, candidates, matches, remaining)
        ?: supplementByAffinity(likes, candidates, matches, remaining)
    return matches + supplement.map { (item, reason) ->
        SmartRecommendationCard(item, siteLabel(item.siteId), reason, matchedTags = emptyList(), score = 0.0)
    }
}

internal fun nativeSupplement(
    likes: List<LikedMedia>,
    candidates: List<MediaItem>,
    matches: List<SmartRecommendationCard>,
    limit: Int,
): List<Pair<MediaItem, String>>? = RustParsers.request(29, {
    int(limit)
    int(likes.size)
    likes.forEach {
        text(it.compositeKey)
        text(it.siteId.value)
        text(it.kind.name)
    }
    int(matches.size)
    matches.forEach { text(it.item.browseKey) }
    int(candidates.size)
    candidates.forEach {
        text(it.compositeKey)
        text(it.browseKey)
        text(it.siteId.value)
        text(it.kind.name)
    }
}) {
    buildList {
        while (hasRemaining()) {
            require(size < limit)
            val item = candidates[int().also { require(it in candidates.indices) }]
            val affinity = FeedAffinity.entries[int().also { require(it in FeedAffinity.entries.indices) }]
            add(item to affinity.reason)
        }
    }
}

private fun supplementByAffinity(
    likes: List<LikedMedia>,
    candidates: List<MediaItem>,
    matches: List<SmartRecommendationCard>,
    limit: Int,
): List<Pair<MediaItem, String>> {
    val likedKeys = likes.mapTo(mutableSetOf()) { it.compositeKey }
    val shown = matches.mapTo(mutableSetOf()) { it.item.browseKey }
    val likedSites = likes.mapTo(mutableSetOf()) { it.siteId }
    val likedKinds = likes.mapTo(mutableSetOf()) { it.kind }
    return candidates.asSequence().filterNot { it.compositeKey in likedKeys || it.browseKey in shown }
        .distinctBy { it.browseKey }
        .map { item ->
            item to when {
                item.siteId in likedSites -> FeedAffinity.SAME_SITE
                item.kind in likedKinds -> FeedAffinity.SAME_KIND
                else -> FeedAffinity.GENERAL
            }
        }.sortedBy { it.second }.take(limit).map { (item, affinity) -> item to affinity.reason }.toList()
}

internal inline fun <T> readRecommendationInput(fallback: T, read: () -> T): T = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    RavenLog.w("ExploreRecommendations", "Optional recommendation data unavailable (${failure.javaClass.simpleName})")
    fallback
}
