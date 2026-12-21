package com.raven.app.core.database.domain

import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import java.util.Locale

internal fun rankSimilarWorksInternal(
    query: SimilarWorkQuery,
    signals: SimilarWorkSignals,
): List<MediaItem> {
    if (query.candidates.isEmpty()) return emptyList()
    nativeSimilar(query, signals)?.let { return it }

    val normalizedAuthors = query.sourceAuthors
        .map(::normalizeToken)
        .filter { it.length >= 2 }
        .toSet()
    val normalizedSourceTitle = normalizeTitleForSimilarity(query.sourceTitle)
    val sourceTitleTokens = titleTokens(normalizedSourceTitle)

    val likedWeightMap = signals.likedTagWeights.associate {
        (LikeRecommendationEngine.scoringTagKey(it.tag) ?: "") to it.weight
    }
    val sourceTagKeys = query.sourceTags.mapNotNull(LikeRecommendationEngine::scoringTagKey).toSet()

    val sourceSitePrefix = query.sourceCompositeKey.substringBefore(':', "")
    val ranked = query.candidates
        .asSequence()
        .filterNot {
            it.compositeKey == query.sourceCompositeKey ||
                (it.id == query.sourceMediaId && (sourceSitePrefix.isEmpty() || it.siteId.value == sourceSitePrefix))
        }
        .distinctBy { it.compositeKey }
        .map { item ->
            val itemAuthorNorm = normalizeToken(item.author?.name.orEmpty())
            val itemTitleNorm = normalizeTitleForSimilarity(item.title)
            val itemTitleTokens = titleTokens(itemTitleNorm)

            val isSameAuthor = item.compositeKey in signals.authorCandidateKeys ||
                (itemAuthorNorm.length >= 2 && itemAuthorNorm in normalizedAuthors) ||
                (normalizedAuthors.any { author -> author.length >= 3 && item.title.lowercase(Locale.ROOT).contains(author) })

            val titleSim = computeTitleSimilarity(
                sourceNorm = normalizedSourceTitle,
                sourceTokens = sourceTitleTokens,
                targetNorm = itemTitleNorm,
                targetTokens = itemTitleTokens,
            )
            val isSameTitle = item.compositeKey in signals.titleCandidateKeys && titleSim >= 0.35 || titleSim >= 0.55

            val combinedTags = buildList {
                addAll(item.tags)
                signals.cachedTagsByKey[item.compositeKey]?.let(::addAll)
            }
            val itemTagKeys = combinedTags.mapNotNull(LikeRecommendationEngine::scoringTagKey).toMutableSet()
            signals.tagHintKeysByItem[item.compositeKey]?.let(itemTagKeys::addAll)

            var tagScore = 0.0
            for (key in itemTagKeys) {
                val likedBoost = (likedWeightMap[key] ?: 0.0) * 1.8
                val sharedBoost = if (key in sourceTagKeys) 2.2 else 0.0
                val signal = if (key in LOW_SIGNAL_SLUGS) 0.25 else 1.0
                tagScore += (sharedBoost + likedBoost) * signal
            }

            val tier = when {
                isSameAuthor -> LikeRecommendationEngine.SimilarMatchTier.SAME_AUTHOR
                isSameTitle -> LikeRecommendationEngine.SimilarMatchTier.SAME_TITLE
                tagScore > 0.0 -> LikeRecommendationEngine.SimilarMatchTier.HIGH_WEIGHT_TAG
                else -> LikeRecommendationEngine.SimilarMatchTier.FALLBACK
            }
            val compositeScore = tagScore + titleSim * 4.0 + if (isSameAuthor) 10.0 else 0.0
            LikeRecommendationEngine.RankedRecommendation(
                item = item,
                tier = tier,
                score = compositeScore,
            )
        }
        .sortedWith(
            compareByDescending<LikeRecommendationEngine.RankedRecommendation> { it.tier.priority }
                .thenByDescending { it.score },
        )
        .take(query.limit)
        .map { it.item }
        .toList()

    return ranked
}

internal fun rankSmartRecommendationsInternal(
    likes: List<LikedMedia>,
    tagWeights: List<LikedTagWeight>,
    candidates: List<MediaItem>,
    sourceTagHintByKey: Map<String, Set<String>>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    limit: Int,
): List<LikeRecommendationEngine.RankedRecommendation> {
    if (likes.isEmpty() || candidates.isEmpty()) return emptyList()
    nativeSmart(likes, tagWeights, candidates, sourceTagHintByKey, cachedTagsByKey, limit)?.let { return it }

    val likedKeys = likes.mapTo(HashSet()) { it.compositeKey }
    val likedAuthors = likes
        .map { normalizeToken(it.authorName) }
        .filter { it.length >= 2 }
        .groupingBy { it }
        .eachCount()

    val weightByKey = tagWeights.associateBy { LikeRecommendationEngine.scoringTagKey(it.tag) ?: "" }

    return candidates
        .asSequence()
        .filterNot { it.compositeKey in likedKeys }
        .distinctBy { it.compositeKey }
        .map { item ->
            val itemTags = buildList {
                addAll(item.tags)
                cachedTagsByKey[item.compositeKey]?.let(::addAll)
            }
            val keys = itemTags.mapNotNull(LikeRecommendationEngine::scoringTagKey).toMutableSet()
            sourceTagHintByKey[item.compositeKey]?.let(keys::addAll)

            val matchedLabels = ArrayList<Pair<String, Double>>()
            var score = 0.0
            for (key in keys) {
                val weightEntry = weightByKey[key]
                if (weightEntry != null) {
                    score += weightEntry.weight * 2.0
                    matchedLabels += (weightEntry.tag.label.ifBlank { weightEntry.tag.slug }) to weightEntry.weight
                }
            }

            val authorNorm = normalizeToken(item.author?.name.orEmpty())
            val authorHits = likedAuthors[authorNorm] ?: 0
            if (authorHits > 0) {
                score += authorHits * 3.2
            }

            val topMatched = matchedLabels
                .sortedByDescending { it.second }
                .map { it.first }
                .distinct()
                .take(3)

            rankedRecommendation(item, score, authorHits > 0, topMatched)
        }
        .filter { it.score > 0.0 }
        .sortedByDescending { it.score }
        .take(limit)
        .toList()
}

internal fun rankedRecommendation(
    item: MediaItem,
    score: Double,
    author: Boolean,
    labels: List<String>,
): LikeRecommendationEngine.RankedRecommendation {
    val reason = buildString {
        if (author && !item.author?.name.isNullOrBlank()) append("偏好作者 ${item.author?.name}")
        if (labels.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append("匹配 ${labels.joinToString(" / ")}")
        }
    }
    val tier = if (author) LikeRecommendationEngine.SimilarMatchTier.SAME_AUTHOR
    else LikeRecommendationEngine.SimilarMatchTier.HIGH_WEIGHT_TAG
    return LikeRecommendationEngine.RankedRecommendation(item, tier, score, labels, reason)
}
