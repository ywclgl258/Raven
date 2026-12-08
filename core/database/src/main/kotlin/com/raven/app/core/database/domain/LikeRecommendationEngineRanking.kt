package com.raven.app.core.database.domain

import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import java.util.Locale

internal fun rankSimilarWorksInternal(
    sourceTitle: String,
    sourceAuthors: Collection<String>,
    sourceTags: List<TagRef>,
    sourceCompositeKey: String,
    sourceMediaId: String,
    candidates: List<MediaItem>,
    likedTagWeights: List<LikedTagWeight>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    tagHintKeysByItem: Map<String, Set<String>>,
    authorCandidateKeys: Set<String>,
    titleCandidateKeys: Set<String>,
    limit: Int,
): List<MediaItem> {
    if (candidates.isEmpty()) return emptyList()

    val normalizedAuthors = sourceAuthors
        .map(::normalizeToken)
        .filter { it.length >= 2 }
        .toSet()
    val normalizedSourceTitle = normalizeTitleForSimilarity(sourceTitle)
    val sourceTitleTokens = titleTokens(normalizedSourceTitle)

    val likedWeightMap = likedTagWeights.associate { (LikeRecommendationEngine.canonicalTagKey(it.tag) ?: "") to it.weight }
    val sourceTagKeys = sourceTags.mapNotNull(LikeRecommendationEngine::canonicalTagKey).toSet()

    val sourceSitePrefix = sourceCompositeKey.substringBefore(':', "")
    val ranked = candidates
        .asSequence()
        .filterNot {
            it.compositeKey == sourceCompositeKey ||
                (it.id == sourceMediaId && (sourceSitePrefix.isEmpty() || it.siteId.value == sourceSitePrefix))
        }
        .distinctBy { it.compositeKey }
        .map { item ->
            val itemAuthorNorm = normalizeToken(item.author?.name.orEmpty())
            val itemTitleNorm = normalizeTitleForSimilarity(item.title)
            val itemTitleTokens = titleTokens(itemTitleNorm)

            val isSameAuthor = item.compositeKey in authorCandidateKeys ||
                (itemAuthorNorm.length >= 2 && itemAuthorNorm in normalizedAuthors) ||
                (normalizedAuthors.any { author -> author.length >= 3 && item.title.lowercase(Locale.ROOT).contains(author) })

            val titleSim = computeTitleSimilarity(
                sourceNorm = normalizedSourceTitle,
                sourceTokens = sourceTitleTokens,
                targetNorm = itemTitleNorm,
                targetTokens = itemTitleTokens,
            )
            val isSameTitle = item.compositeKey in titleCandidateKeys && titleSim >= 0.35 || titleSim >= 0.55

            val combinedTags = buildList {
                addAll(item.tags)
                cachedTagsByKey[item.compositeKey]?.let(::addAll)
            }
            val itemTagKeys = combinedTags.mapNotNull(LikeRecommendationEngine::canonicalTagKey).toMutableSet()
            tagHintKeysByItem[item.compositeKey]?.let(itemTagKeys::addAll)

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
        .take(limit)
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

    val likedKeys = likes.mapTo(HashSet()) { it.compositeKey }
    val likedAuthors = likes
        .map { normalizeToken(it.authorName) }
        .filter { it.length >= 2 }
        .groupingBy { it }
        .eachCount()

    val weightByKey = tagWeights.associateBy { LikeRecommendationEngine.canonicalTagKey(it.tag) ?: "" }

    return candidates
        .asSequence()
        .filterNot { it.compositeKey in likedKeys }
        .distinctBy { it.compositeKey }
        .map { item ->
            val itemTags = buildList {
                addAll(item.tags)
                cachedTagsByKey[item.compositeKey]?.let(::addAll)
            }
            val keys = itemTags.mapNotNull(LikeRecommendationEngine::canonicalTagKey).toMutableSet()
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

            val reason = buildString {
                if (authorHits > 0 && !item.author?.name.isNullOrBlank()) {
                    append("偏好作者 ${item.author?.name}")
                }
                if (topMatched.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append("匹配 ${topMatched.joinToString(" / ")}")
                }
            }

            LikeRecommendationEngine.RankedRecommendation(
                item = item,
                tier = if (authorHits > 0) {
                    LikeRecommendationEngine.SimilarMatchTier.SAME_AUTHOR
                } else {
                    LikeRecommendationEngine.SimilarMatchTier.HIGH_WEIGHT_TAG
                },
                score = score,
                matchedTags = topMatched,
                reason = reason,
            )
        }
        .filter { it.score > 0.0 }
        .sortedByDescending { it.score }
        .take(limit)
        .toList()
}
