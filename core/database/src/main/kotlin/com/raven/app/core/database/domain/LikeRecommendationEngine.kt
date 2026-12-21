package com.raven.app.core.database.domain

import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import java.util.Locale

/**
 * Pure domain recommendation & ranking engine powered by local [LikedMedia] history.
 *
 * Responsibilities:
 * 1. Analyze tags from liked works with recency decay and namespace weighting to produce sorted [LikedTagWeight]s.
 * 2. Rank similar works strictly by priority:
 *    - Tier 3: Same author / circle
 *    - Tier 2: Same title / same series (after stripping translation/group/chapter noise)
 *    - Tier 1: High-weight shared tags (weighted by user's liked tag profile + source item overlap)
 * 3. Score smart recommendation candidates for the Library Hub from liked tags & authors.
 */
object LikeRecommendationEngine {

    enum class SimilarMatchTier(val priority: Int, val label: String) {
        SAME_AUTHOR(3, "同作者"),
        SAME_TITLE(2, "同名系列"),
        HIGH_WEIGHT_TAG(1, "高权重同标签"),
        FALLBACK(0, "相关推荐"),
    }

    data class RankedRecommendation(
        val item: MediaItem,
        val tier: SimilarMatchTier,
        val score: Double,
        val matchedTags: List<String> = emptyList(),
        val reason: String = "",
    )

    /**
     * Aggregates tags across all locally liked works into a sorted, normalized weight profile.
     */
    fun computeTagWeights(
        likes: List<LikedMedia>,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 40,
    ): List<LikedTagWeight> = computeTagWeightsInternal(likes, nowMs, limit)

    /**
     * Selects the highest-priority tags of a work (preferring user's liked tag weights first, then
     * informative namespaces over generic language/category metadata).
     */
    fun selectPrioritizedTags(
        sourceTags: List<TagRef>,
        likedTagWeights: List<LikedTagWeight>,
        limit: Int = 3,
    ): List<TagRef> {
        if (sourceTags.isEmpty()) return emptyList()
        nativePriority(sourceTags, likedTagWeights, limit)?.let { return it }
        val likedScoreByKey = likedTagWeights.associate { (scoringTagKey(it.tag) ?: "") to it.weight }
        return sourceTags
            .mapNotNull { tag ->
                val key = scoringTagKey(tag) ?: return@mapNotNull null
                val score = (likedScoreByKey[key] ?: 0.0) * 2.5 + tagSignalMultiplier(tag)
                key to (tag to score)
            }
            .distinctBy { it.first }
            .sortedByDescending { it.second.second }
            .take(limit)
            .map { it.second.first }
    }

    /**
     * Extracts a clean search query representing the core work/series title without group/language/chapter noise.
     */
    fun extractCoreTitleQuery(title: String): String {
        val stripped = BRACKET_NOISE_REGEX.replace(title, " ")
            .let { CHAPTER_NOISE_REGEX.replace(it, " ") }
            .let { TITLE_SEPARATORS_REGEX.replace(it, " ") }
            .trim()
            .let { WHITESPACE_RUN_REGEX.replace(it, " ") }
        val candidate = if (stripped.length >= 2) stripped else title.trim()
        val query = candidate.take(32)
        return (if (query.lastOrNull()?.isHighSurrogate() == true) query.dropLast(1) else query).trim()
    }

    /**
     * Ranks similar works with strict 3-tier priority:
     * 1. Same author / circle
     * 2. Same title / same series
     * 3. High-weight shared tags (guided by local likes + source tag overlap)
     */
    fun rankSimilarWorks(
        query: SimilarWorkQuery,
        signals: SimilarWorkSignals = SimilarWorkSignals(),
    ): List<MediaItem> = rankSimilarWorksInternal(
        query = query,
        signals = signals,
    )

    /**
     * Scores candidate works for the Library Hub "智能推荐" tab purely from local like history.
     */
    fun rankSmartRecommendations(
        likes: List<LikedMedia>,
        tagWeights: List<LikedTagWeight>,
        candidates: List<MediaItem>,
        sourceTagHintByKey: Map<String, Set<String>> = emptyMap(),
        cachedTagsByKey: Map<String, List<TagRef>> = emptyMap(),
        limit: Int = 36,
    ): List<RankedRecommendation> = rankSmartRecommendationsInternal(
        likes = likes,
        tagWeights = tagWeights,
        candidates = candidates,
        sourceTagHintByKey = sourceTagHintByKey,
        cachedTagsByKey = cachedTagsByKey,
        limit = limit,
    )

    /** Slug-based identity preserved for user preference keys and display lookups. */
    fun canonicalTagKey(tag: TagRef): String? {
        val raw = tag.slug.trim().ifEmpty { tag.label.trim() }.lowercase(Locale.ROOT)
        if (raw.isEmpty()) return null
        return WHITESPACE_RUN_REGEX.replace(raw.replace('_', ' '), " ")
    }

    /**
     * Namespace-aware identity used for weight accumulation and work matching.
     * Related content namespaces collapse into one bucket so cross-site tags still match, while
     * creators, characters, series and generic tags no longer collide on identical slugs.
     */
    fun scoringTagKey(tag: TagRef): String? {
        val bare = canonicalTagKey(tag) ?: return null
        return "${namespaceBucket(tag.namespace)}:$bare"
    }

    internal fun namespaceBucket(raw: String): String {
        val ns = raw.trim().lowercase(Locale.ROOT)
        return when (ns) {
            "", "tag", "female", "male", "mixed", "other" -> "tag"
            "artist", "author", "group", "circle" -> "creator"
            "character" -> "character"
            "parody", "series" -> "series"
            "language", "lang" -> "language"
            "category", "reclass", "rows" -> "meta"
            else -> ns
        }
    }
}
